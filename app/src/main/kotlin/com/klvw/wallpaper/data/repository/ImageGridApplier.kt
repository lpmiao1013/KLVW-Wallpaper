package com.klvw.wallpaper.data.repository

import android.net.Uri
import com.klvw.wallpaper.data.model.FolderType
import com.klvw.wallpaper.data.model.ImageGrid
import com.klvw.wallpaper.data.model.WallpaperItem
import com.klvw.wallpaper.data.model.WallpaperTarget
import com.klvw.wallpaper.data.prefs.MediaDisplayOverrideStore
import com.klvw.wallpaper.data.prefs.SettingsPreferences
import com.klvw.wallpaper.data.prefs.ShuffleHistoryManager
import com.klvw.wallpaper.schedule.ScheduleManager
import com.klvw.wallpaper.service.renderer.GridCollageComposer
import com.klvw.wallpaper.util.DisplayUtils
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Applies image-grid collage for a screen when that screen's grid mode is not off.
 * Leaves [WallpaperScheme] alone — resolves folder via existing scheme, then composes.
 */
@Singleton
class ImageGridApplier @Inject constructor(
    private val prefs: SettingsPreferences,
    private val folderRepository: FolderRepository,
    private val wallpaperRepository: WallpaperRepository,
    private val shuffleHistoryManager: ShuffleHistoryManager,
    private val scheduleManager: ScheduleManager,
    private val composer: GridCollageComposer,
    private val displayUtils: DisplayUtils,
    private val mediaDisplayOverrides: MediaDisplayOverrideStore
) {
    /** True when [target] (HOME/LOCK) has image grid enabled. */
    suspend fun isEnabled(target: WallpaperTarget): Boolean {
        val screen = screenOf(target) ?: return false
        return ImageGrid.isEnabled(prefs.imageGridMode(screen).first())
    }

    /**
     * Advance / timer / unlock path: always pick a fresh auto group when grid is on.
     * @return true if grid was applied (caller should skip single pickNext).
     */
    suspend fun tryAdvance(target: WallpaperTarget): Boolean {
        val screen = screenOf(target) ?: return false
        if (!isEnabled(screen)) return false
        return apply(screen, preferManual = false)
    }

    /**
     * Picker apply path.
     * [preferManual] uses stored/manual cell URIs when mode is manual; otherwise auto-picks.
     * [manualUris] optional explicit selection from UI (written to prefs when used).
     */
    suspend fun tryApplyFromPicker(
        target: WallpaperTarget,
        preferManual: Boolean,
        manualUris: List<String>? = null,
        folderUriHint: String? = null
    ): Boolean {
        when (target) {
            WallpaperTarget.BOTH -> {
                val homeOk = if (isEnabled(WallpaperTarget.HOME)) {
                    apply(
                        WallpaperTarget.HOME,
                        preferManual = preferManual,
                        manualUris = manualUris,
                        folderUriHint = folderUriHint
                    )
                } else false
                val lockOk = if (isEnabled(WallpaperTarget.LOCK)) {
                    apply(
                        WallpaperTarget.LOCK,
                        preferManual = preferManual,
                        manualUris = manualUris,
                        folderUriHint = folderUriHint
                    )
                } else false
                return homeOk || lockOk
            }
            WallpaperTarget.HOME, WallpaperTarget.LOCK -> {
                if (!isEnabled(target)) return false
                return apply(
                    target,
                    preferManual = preferManual,
                    manualUris = manualUris,
                    folderUriHint = folderUriHint
                )
            }
        }
    }

    private suspend fun apply(
        target: WallpaperTarget,
        preferManual: Boolean,
        manualUris: List<String>? = null,
        folderUriHint: String? = null
    ): Boolean {
        val mode = ImageGrid.normalizeMode(prefs.imageGridMode(target).first())
        if (mode == ImageGrid.MODE_OFF) return false

        val folderUri = folderUriHint?.takeIf { it.isNotBlank() }
            ?: scheduleManager.resolveFolderUri(target, FolderType.IMAGE)
            ?: return false
        val items = folderRepository.getItemsFromFolder(folderUri, FolderType.IMAGE)
        if (items.isEmpty()) return false

        val size = prefs.imageGridSize(target).first()
        val need = ImageGrid.cellCount(size)

        val cellItems: List<WallpaperItem> = if (
            preferManual && mode == ImageGrid.MODE_MANUAL
        ) {
            val uris = (manualUris ?: prefs.imageGridCellUris(target).first())
                .filter { it.isNotBlank() }
            buildCellsFromManual(uris, items, folderUri, need)
        } else {
            shuffleHistoryManager.pickNextMany(items, folderUri, FolderType.IMAGE, need)
        }
        if (cellItems.isEmpty()) return false

        val cellUriStrs = cellItems.map { it.uri.toString() }
        prefs.setImageGridCellUris(target, cellUriStrs)

        val metrics = displayUtils.getScreenMetrics()
        val overrides = mediaDisplayOverrides.overrides.first()
        val collageUri = composer.composeToCache(
            cellUris = cellUriStrs,
            gridSize = size,
            screenW = metrics.widthPx,
            screenH = metrics.heightPx,
            globalScale = prefs.wallpaperScaleMode.first(),
            rotateMismatchEnabled = prefs.rotateMismatchEnabled.first(),
            rotateMismatchCw = prefs.rotateMismatchCw.first(),
            overrides = overrides,
            cacheTag = if (target == WallpaperTarget.LOCK) "lock" else "home"
        ) ?: return false

        // Composite is already screen-fitted; force stretch + no rotate on the collage URI.
        val collageKey = collageUri.toString()
        mediaDisplayOverrides.setScaleMode(collageKey, "stretch")
        mediaDisplayOverrides.setRotateMode(collageKey, MediaDisplayOverrideStore.ROTATE_OFF)

        val item = WallpaperItem(
            uri = collageUri,
            type = FolderType.IMAGE,
            displayName = "图片宫格(${need}格)",
            folderUri = folderUri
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
                        type = FolderType.IMAGE,
                        displayName = it.substringAfterLast('/'),
                        folderUri = folderUri
                    )
                }
            if (fromManual != null) {
                cells += fromManual
            } else {
                // Fill missing slots from folder (duplicates allowed).
                val fill = shuffleHistoryManager.pickNext(folderItems, folderUri, FolderType.IMAGE)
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
