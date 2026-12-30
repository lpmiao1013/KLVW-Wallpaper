package com.klvw.wallpaper.data.repository

import android.net.Uri
import com.klvw.wallpaper.data.model.FolderType
import com.klvw.wallpaper.data.model.ImageGrid
import com.klvw.wallpaper.data.model.VideoMinPlayHold
import com.klvw.wallpaper.data.model.WallpaperItem
import com.klvw.wallpaper.data.model.WallpaperTarget
import com.klvw.wallpaper.data.prefs.SettingsPreferences
import com.klvw.wallpaper.data.prefs.ShuffleHistoryManager
import com.klvw.wallpaper.schedule.ScheduleManager
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Selects and records video-grid cell groups for a screen when video-grid mode is not off.
 * Does not bake a collage file — persists cell URIs and sets wallpaper with [WallpaperItem.gridCellUris]
 * so the engine can multi-play (step 4). Until then the lead cell URI plays as a normal video.
 * Leaves [WallpaperScheme] alone — resolves folder via existing scheme, then picks cells.
 */
@Singleton
class VideoGridApplier @Inject constructor(
    private val prefs: SettingsPreferences,
    private val folderRepository: FolderRepository,
    private val wallpaperRepository: WallpaperRepository,
    private val shuffleHistoryManager: ShuffleHistoryManager,
    private val scheduleManager: ScheduleManager
) {
    /** True when [target] (HOME/LOCK) has video grid enabled (preset override > global). */
    suspend fun isEnabled(target: WallpaperTarget): Boolean {
        val screen = screenOf(target) ?: return false
        return ImageGrid.isEnabled(prefs.effectiveVideoGridMode(screen))
    }

    /**
     * Advance path when video grid is on.
     * - [fromDoubleTap]=false (timer/unlock/立即更换): **manual = fixed group → suppress**
     * - [fromDoubleTap]=true: manual flips to auto then picks a new group; auto picks new group
     *   (also used by play-once end so manual groups can rotate after hold).
     * - [bypassMinHold]: only user double-tap; play-once/unlock/timer must wait [VideoMinPlayHold].
     * @return true if caller should skip single-item advance (applied or suppressed).
     */
    suspend fun tryAdvance(
        target: WallpaperTarget,
        fromDoubleTap: Boolean = false,
        bypassMinHold: Boolean = fromDoubleTap
    ): Boolean {
        val screen = screenOf(target) ?: return false
        val mode = ImageGrid.normalizeMode(prefs.effectiveVideoGridMode(screen))
        if (mode == ImageGrid.MODE_OFF) return false
        if (!VideoMinPlayHold.allowsAdvance(screen, bypass = bypassMinHold)) {
            return true
        }
        if (mode == ImageGrid.MODE_MANUAL && !fromDoubleTap) {
            return true
        }
        if (mode == ImageGrid.MODE_MANUAL && fromDoubleTap) {
            prefs.setVideoGridMode(screen, ImageGrid.MODE_AUTO)
        }
        return apply(screen, preferManual = false)
    }

    /**
     * After turning video grid off: apply one video from the scheme-resolved VIDEO folder.
     * Does not change grid prefs.
     */
    suspend fun applySingleVideo(target: WallpaperTarget): Boolean {
        val screen = screenOf(target) ?: return false
        val folderUri = scheduleManager.resolveFolderUri(screen, FolderType.VIDEO) ?: return false
        val items = folderRepository.getItemsFromFolder(folderUri, FolderType.VIDEO)
        if (items.isEmpty()) return false
        val item = shuffleHistoryManager.pickNext(items, folderUri, FolderType.VIDEO)
            ?: items.random()
        wallpaperRepository.setWallpaper(item, screen)
        return true
    }

    /** Re-apply a history video-grid group; missing cells are random-filled from [folderUri]. */
    suspend fun applyHistoryGroup(
        target: WallpaperTarget,
        folderUri: String,
        cellUris: List<String>,
        gridSize: Int
    ): Boolean {
        val screen = screenOf(target) ?: return false
        val size = ImageGrid.normalizeSize(gridSize)
        val need = ImageGrid.cellCount(size)
        if (need <= 0 || folderUri.isBlank()) return false
        val items = folderRepository.getItemsFromFolder(folderUri, FolderType.VIDEO)
        if (items.isEmpty()) return false
        val cells = buildCellsFromManual(
            cellUris.filter { it.isNotBlank() },
            items,
            folderUri,
            need
        )
        if (cells.isEmpty()) return false
        return applyAndSet(screen, folderUri, cells, size)
    }

    /**
     * Settings / picker apply path.
     * [preferManual] uses stored cell URIs when mode is manual; otherwise auto-picks.
     */
    suspend fun tryApplyFromPicker(
        target: WallpaperTarget,
        preferManual: Boolean,
        manualUris: List<String>? = null,
        folderUriHint: String? = null
    ): Boolean {
        val screens = when (target) {
            WallpaperTarget.BOTH -> listOf(WallpaperTarget.HOME, WallpaperTarget.LOCK)
            WallpaperTarget.HOME, WallpaperTarget.LOCK -> listOf(target)
        }
        var any = false
        for (screen in screens) {
            if (!isEnabled(screen)) continue
            if (apply(screen, preferManual, manualUris, folderUriHint)) any = true
        }
        return any
    }

    private suspend fun apply(
        target: WallpaperTarget,
        preferManual: Boolean,
        manualUris: List<String>? = null,
        folderUriHint: String? = null
    ): Boolean {
        val mode = ImageGrid.normalizeMode(prefs.effectiveVideoGridMode(target))
        if (mode == ImageGrid.MODE_OFF) return false

        val folderUri = folderUriHint?.takeIf { it.isNotBlank() }
            ?: scheduleManager.resolveFolderUri(target, FolderType.VIDEO)
            ?: return false
        val items = folderRepository.getItemsFromFolder(folderUri, FolderType.VIDEO)
        if (items.isEmpty()) return false

        val size = prefs.videoGridSize(target).first()
        val need = ImageGrid.cellCount(size)

        val cellItems: List<WallpaperItem> = if (
            preferManual && mode == ImageGrid.MODE_MANUAL
        ) {
            val uris = (manualUris ?: prefs.videoGridCellUris(target).first())
                .filter { it.isNotBlank() }
            buildCellsFromManual(uris, items, folderUri, need)
        } else {
            // Prefer a group that differs from the current cells so unlock/timer
            // always produces a visible change (image collage always gets a new URI;
            // video grid can otherwise rewrite the same list and the engine no-ops).
            val current = prefs.videoGridCellUris(target).first()
                .map { it.trim() }.filter { it.isNotEmpty() }
            var picked = shuffleHistoryManager.pickNextMany(
                items, folderUri, FolderType.VIDEO, need
            )
            var attempt = 0
            while (
                attempt < 3 &&
                picked.isNotEmpty() &&
                current.isNotEmpty() &&
                sameCellList(picked.map { it.uri.toString() }, current)
            ) {
                picked = shuffleHistoryManager.pickNextMany(
                    items, folderUri, FolderType.VIDEO, need
                )
                attempt++
            }
            picked
        }
        if (cellItems.isEmpty()) return false

        return applyAndSet(target, folderUri, cellItems, size)
    }

    private fun sameCellList(a: List<String>, b: List<String>): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) {
            if (a[i].trim() != b[i].trim()) return false
        }
        return true
    }

    private suspend fun applyAndSet(
        target: WallpaperTarget,
        folderUri: String,
        cellItems: List<WallpaperItem>,
        size: Int
    ): Boolean {
        val cellUriStrs = cellItems.map { it.uri.toString() }
        // Cells + lead URI written atomically inside setWallpaper (avoids double engine rebuild).
        val lead = cellItems.first()
        val need = cellUriStrs.size
        val item = WallpaperItem(
            uri = lead.uri,
            type = FolderType.VIDEO,
            displayName = "视频宫格(${need}格)",
            folderUri = folderUri,
            gridCellUris = cellUriStrs,
            gridSize = size
        )
        wallpaperRepository.setWallpaper(item, target)
        return true
    }

    private suspend fun buildCellsFromManual(
        manualUris: List<String>,
        folderItems: List<WallpaperItem>,
        folderUri: String,
        need: Int
    ): List<WallpaperItem> {
        val byUri = folderItems.associateBy { it.uri.toString() }
        val cells = ArrayList<WallpaperItem>(need)
        for (i in 0 until need) {
            val uri = manualUris.getOrNull(i)
            val fromManual = uri?.let { byUri[it] }
                ?: uri?.let {
                    WallpaperItem(
                        uri = Uri.parse(it),
                        type = FolderType.VIDEO,
                        displayName = ImageGrid.decodeFileLabel(it),
                        folderUri = folderUri
                    )
                }
            if (fromManual != null) {
                cells += fromManual
            } else {
                val fill = shuffleHistoryManager.pickNext(folderItems, folderUri, FolderType.VIDEO)
                    ?: folderItems.random()
                cells += fill
            }
        }
        return cells
    }

    private fun screenOf(target: WallpaperTarget): WallpaperTarget? = when (target) {
        WallpaperTarget.HOME, WallpaperTarget.LOCK -> target
        WallpaperTarget.BOTH -> null
    }
}
