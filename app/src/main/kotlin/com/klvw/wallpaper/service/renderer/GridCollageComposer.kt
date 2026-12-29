package com.klvw.wallpaper.service.renderer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import androidx.core.content.FileProvider
import com.klvw.wallpaper.data.model.ImageGrid
import com.klvw.wallpaper.data.model.WallpaperScaleMode
import com.klvw.wallpaper.data.prefs.MediaDisplayOverride
import com.klvw.wallpaper.data.prefs.MediaDisplayOverrideStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max

/**
 * Composes N images into one screen-sized collage bitmap and writes it to cache.
 * Per-cell scale/rotate come from [MediaDisplayOverrideStore] (source file URIs).
 */
@Singleton
class GridCollageComposer @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    /**
     * @return File URI of the written collage (JPEG), or null on failure.
     */
    suspend fun composeToCache(
        cellUris: List<String>,
        gridSize: Int,
        screenW: Int,
        screenH: Int,
        globalScale: String,
        rotateMismatchEnabled: Boolean,
        rotateMismatchCw: Boolean,
        overrides: Map<String, MediaDisplayOverride>,
        cacheTag: String
    ): Uri? = withContext(Dispatchers.IO) {
        val size = ImageGrid.normalizeSize(gridSize)
        val (cols, rows) = ImageGrid.colsRows(size)
        val need = cols * rows
        if (cellUris.isEmpty() || need <= 0) return@withContext null
        val w = max(64, screenW)
        val h = max(64, screenH)
        val cellW = w / cols
        val cellH = h / rows
        if (cellW < 8 || cellH < 8) return@withContext null

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)

        try {
            var drawn = 0
            for (i in 0 until need) {
                val uriStr = cellUris.getOrNull(i) ?: cellUris[i % cellUris.size]
                val col = i % cols
                val row = i / cols
                val left = col * cellW
                val top = row * cellH
                // Last col/row absorb remainder pixels.
                val right = if (col == cols - 1) w else left + cellW
                val bottom = if (row == rows - 1) h else top + cellH
                val cw = right - left
                val ch = bottom - top
                val cellBmp = decodeCell(Uri.parse(uriStr), cw, ch) ?: continue
                val scale = WallpaperScaleMode.fromPref(
                    MediaDisplayOverrideStore.resolveScalePref(uriStr, globalScale, overrides)
                )
                val degrees = MediaDisplayOverrideStore.resolveRotateDegreesCw(
                    MediaDisplayOverrideStore.rotateOverrideOf(uriStr, overrides),
                    cellBmp.width,
                    cellBmp.height,
                    cw,
                    ch,
                    rotateMismatchEnabled,
                    rotateMismatchCw
                )
                val laid = WallpaperLayout.layoutToScreen(cellBmp, cw, ch, scale, degrees)
                if (laid !== cellBmp) cellBmp.recycle()
                canvas.drawBitmap(laid, null, RectF(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat()), paint)
                laid.recycle()
                drawn++
            }
            if (drawn == 0) return@withContext null

            val dir = File(context.cacheDir, "grid_collage").also { it.mkdirs() }
            // Unique name so homeWallpaperState always re-emits.
            val file = File(dir, "grid_${cacheTag}_${System.currentTimeMillis()}.jpg")
            FileOutputStream(file).use { fos ->
                out.compress(Bitmap.CompressFormat.JPEG, 92, fos)
            }
            // Drop older files for this tag (keep last few).
            pruneOld(dir, cacheTag, keep = 2)
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
        } catch (_: Exception) {
            null
        } finally {
            out.recycle()
        }
    }

    private fun decodeCell(uri: Uri, cellW: Int, cellH: Int): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
            val decodeTarget = max(cellW, cellH)
            opts.inSampleSize = calcSampleSize(opts.outWidth, opts.outHeight, decodeTarget, decodeTarget)
            opts.inJustDecodeBounds = false
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        } catch (_: Exception) {
            // file:// fallback when content resolver cannot open
            try {
                if (uri.scheme == "file") {
                    val path = uri.path ?: return null
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(path, opts)
                    val decodeTarget = max(cellW, cellH)
                    opts.inSampleSize = calcSampleSize(opts.outWidth, opts.outHeight, decodeTarget, decodeTarget)
                    opts.inJustDecodeBounds = false
                    opts.inPreferredConfig = Bitmap.Config.ARGB_8888
                    BitmapFactory.decodeFile(path, opts)
                } else null
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun calcSampleSize(sw: Int, sh: Int, dw: Int, dh: Int): Int {
        if (sw <= 0 || sh <= 0) return 1
        var s = 1
        var w = sw / 2
        var h = sh / 2
        while (w >= dw && h >= dh) {
            s *= 2
            w /= 2
            h /= 2
        }
        return s
    }

    private fun pruneOld(dir: File, tag: String, keep: Int) {
        val prefix = "grid_${tag}_"
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith(prefix) } ?: return
        files.sortedByDescending { it.lastModified() }
            .drop(keep)
            .forEach { runCatching { it.delete() } }
    }
}
