package com.klvw.wallpaper.data.prefs

import com.klvw.wallpaper.data.model.WallpaperTarget
import kotlinx.coroutines.flow.first

/**
 * Whether automatic wallpaper advances (unlock rotate / timers) should be skipped
 * because the current wallpaper on [target] is a video with play-once enabled.
 */
suspend fun shouldSuppressAutoAdvanceForPlayOnce(
    prefs: SettingsPreferences,
    overrides: Map<String, MediaDisplayOverride>,
    target: WallpaperTarget
): Boolean {
    val isVideo = when (target) {
        WallpaperTarget.LOCK -> prefs.lockIsVideo.first()
        WallpaperTarget.HOME -> prefs.homeIsVideo.first()
        else -> return false
    }
    if (!isVideo) return false
    val uri = when (target) {
        WallpaperTarget.LOCK -> prefs.lockWallpaperUri.first()
        WallpaperTarget.HOME -> prefs.homeWallpaperUri.first()
        else -> null
    }
    val global = prefs.videoPlayOnceEnabled.first()
    return MediaDisplayOverrideStore.resolvePlayOnce(uri, global, overrides)
}
