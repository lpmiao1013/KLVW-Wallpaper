package com.klvw.wallpaper.data.repository

import android.app.WallpaperManager
import android.content.Context
import com.klvw.wallpaper.data.model.FolderType
import com.klvw.wallpaper.data.model.VideoMinPlayHold
import com.klvw.wallpaper.data.model.VideoSharpnessMode
import com.klvw.wallpaper.data.model.WallpaperItem
import com.klvw.wallpaper.data.model.WallpaperTarget
import com.klvw.wallpaper.data.prefs.SettingsPreferences
import com.klvw.wallpaper.data.prefs.WallpaperHistoryStore
import com.klvw.wallpaper.util.DisplayUtils
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WallpaperRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: SettingsPreferences,
    private val displayUtils: DisplayUtils,
    private val historyStore: WallpaperHistoryStore
) {
    private val wallpaperManager = WallpaperManager.getInstance(context)

    suspend fun setWallpaper(item: WallpaperItem, target: WallpaperTarget) = withContext(Dispatchers.IO) {
        if (!prefs.appEnabled.first()) return@withContext
        val sharpness = VideoSharpnessMode.fromPref(prefs.videoSharpnessMode.first())
        if (sharpness != VideoSharpnessMode.POWER) {
            displayUtils.suggestDesiredWallpaperSize()
        }
        val isVideo = item.type == FolderType.VIDEO
        val gridCells = item.gridCellUris.filter { it.isNotBlank() }
        val useVideoGridApply = isVideo && gridCells.isNotEmpty()
        val newUri = item.uri.toString()
        // Only reset the 10s hold when the video *source* actually changes. Re-applying the
        // same URI/cells must not desync the global clock from the already-playing renderer
        // (that race left play-once stuck on STATE_ENDED after a blocked advance).
        val markHome = isVideo && videoSourceChanged(
            WallpaperTarget.HOME, newUri, gridCells, useVideoGridApply
        )
        val markLock = isVideo && videoSourceChanged(
            WallpaperTarget.LOCK, newUri, gridCells, useVideoGridApply
        )
        when (target) {
            WallpaperTarget.HOME -> {
                prefs.homeWallpaperUri.first()?.let { prefs.savePreviousHome(it, prefs.homeIsVideo.first()) }
                if (useVideoGridApply) {
                    prefs.setVideoGridCellsAndWallpaper(target, gridCells, newUri)
                } else {
                    prefs.setHomeWallpaper(newUri, isVideo)
                }
            }
            WallpaperTarget.LOCK -> {
                prefs.lockWallpaperUri.first()?.let { prefs.savePreviousLock(it, prefs.lockIsVideo.first()) }
                if (useVideoGridApply) {
                    prefs.setVideoGridCellsAndWallpaper(target, gridCells, newUri)
                } else {
                    prefs.setLockWallpaper(newUri, isVideo)
                }
            }
            WallpaperTarget.BOTH -> {
                prefs.homeWallpaperUri.first()?.let { prefs.savePreviousHome(it, prefs.homeIsVideo.first()) }
                prefs.lockWallpaperUri.first()?.let { prefs.savePreviousLock(it, prefs.lockIsVideo.first()) }
                if (useVideoGridApply) {
                    prefs.setVideoGridCellsAndWallpaper(target, gridCells, newUri)
                } else {
                    prefs.setHomeWallpaper(newUri, isVideo)
                    prefs.setLockWallpaper(newUri, isVideo)
                }
            }
        }
        // All apply paths (picker / timer / unlock / QS / Tasker) share this entry point.
        runCatching { historyStore.record(item, target) }
        when (target) {
            WallpaperTarget.HOME -> if (markHome) VideoMinPlayHold.markStarted(WallpaperTarget.HOME)
            WallpaperTarget.LOCK -> if (markLock) VideoMinPlayHold.markStarted(WallpaperTarget.LOCK)
            WallpaperTarget.BOTH -> {
                if (markHome) VideoMinPlayHold.markStarted(WallpaperTarget.HOME)
                if (markLock) VideoMinPlayHold.markStarted(WallpaperTarget.LOCK)
            }
        }
    }

    private suspend fun videoSourceChanged(
        screen: WallpaperTarget,
        newUri: String,
        newCells: List<String>,
        useVideoGrid: Boolean
    ): Boolean {
        val (curUri, curIsVideo) = when (screen) {
            WallpaperTarget.HOME -> prefs.homeWallpaperUri.first() to prefs.homeIsVideo.first()
            WallpaperTarget.LOCK -> prefs.lockWallpaperUri.first() to prefs.lockIsVideo.first()
            WallpaperTarget.BOTH -> return true
        }
        if (!curIsVideo) return true
        if (useVideoGrid) {
            val curCells = prefs.videoGridCellUris(screen).first()
                .map { it.trim() }.filter { it.isNotEmpty() }
            val nextCells = newCells.map { it.trim() }.filter { it.isNotEmpty() }
            if (curCells.size != nextCells.size) return true
            for (i in curCells.indices) {
                if (curCells[i] != nextCells[i]) return true
            }
            return (curUri ?: "") != newUri
        }
        return (curUri ?: "") != newUri
    }

    fun isHomeServiceActive(): Boolean =
        wallpaperManager.wallpaperInfo?.serviceName == "com.klvw.wallpaper.service.KLVWallpaperService"

    @Suppress("DEPRECATION")
    suspend fun isLockServiceActive(): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            wallpaperManager.getWallpaperInfo(WallpaperManager.FLAG_LOCK)?.serviceName ==
                "com.klvw.wallpaper.service.KLVWallpaperServiceLock"
        } else {
            prefs.lockServiceActivated.first()
        }
}
