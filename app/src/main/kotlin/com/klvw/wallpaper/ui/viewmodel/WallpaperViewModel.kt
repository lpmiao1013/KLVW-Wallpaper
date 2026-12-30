package com.klvw.wallpaper.ui.viewmodel

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.klvw.wallpaper.util.PermissionUtils
import com.klvw.wallpaper.aer.AerFolder
import com.klvw.wallpaper.data.db.FolderEntity
import com.klvw.wallpaper.data.model.FolderType
import com.klvw.wallpaper.data.model.ImageGrid
import com.klvw.wallpaper.data.model.VideoGridStagger
import com.klvw.wallpaper.data.model.WallpaperItem
import com.klvw.wallpaper.data.model.WallpaperTarget
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import com.klvw.wallpaper.data.prefs.MediaDisplayOverride
import com.klvw.wallpaper.data.prefs.MediaDisplayOverrideStore
import com.klvw.wallpaper.data.prefs.SettingsPreferences
import com.klvw.wallpaper.data.prefs.ShuffleHistoryManager
import com.klvw.wallpaper.data.prefs.WallpaperHistoryEntry
import com.klvw.wallpaper.data.prefs.WallpaperHistoryStore
import com.klvw.wallpaper.data.repository.FolderRepository
import com.klvw.wallpaper.data.repository.ImageGridApplier
import com.klvw.wallpaper.data.repository.SourceDeleteResult
import com.klvw.wallpaper.data.repository.StaticImageRepository
import com.klvw.wallpaper.data.repository.VideoGridApplier
import com.klvw.wallpaper.data.repository.WallpaperRepository
import com.klvw.wallpaper.preset.PresetManager
import com.klvw.wallpaper.preset.PresetSlotConfig
import com.klvw.wallpaper.schedule.ScheduleManager
import com.klvw.wallpaper.scheme.WallpaperScheme
import com.klvw.wallpaper.scheme.WallpaperSchemeResolver
import com.klvw.wallpaper.service.renderer.VideoPlaybackPositions
import com.klvw.wallpaper.tile.FolderHideTileService
import com.klvw.wallpaper.tile.Preset2TileService
import com.klvw.wallpaper.tile.Preset3TileService
import com.klvw.wallpaper.tile.PresetTileService
import com.klvw.wallpaper.tile.ScheduleTileService
import com.klvw.wallpaper.tile.requestTileListening
import com.klvw.wallpaper.util.SharpnessLogStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

enum class MediaTab { IMAGE, STATIC, VIDEO }

/** Result of checking whether a source file may be deleted from the preview dialog. */
sealed class DeleteSourcePrep {
    data class Blocked(val message: String) : DeleteSourcePrep()
    /** SAF only has read; UI should launch OpenDocumentTree to re-grant write (presets/schedules stay). */
    data class NeedWritePermission(val item: WallpaperItem) : DeleteSourcePrep()
    data class NeedSwitchFirst(val item: WallpaperItem) : DeleteSourcePrep()
    data class ReadyToConfirm(val item: WallpaperItem) : DeleteSourcePrep()
}

data class WallpaperUiState(
    val isLoading: Boolean = false,
    val isLoadingPreview: Boolean = false,
    val successMessage: String? = null,
    val errorMessage: String? = null,
    val selectedItem: WallpaperItem? = null,
    val mediaTab: MediaTab = MediaTab.IMAGE,
    val target: WallpaperTarget = WallpaperTarget.HOME,
    val previewItems: List<WallpaperItem> = emptyList(),
    val staticImages: List<WallpaperItem> = emptyList(),
    val imageFolders: List<FolderEntity> = emptyList(),
    val videoFolders: List<FolderEntity> = emptyList(),
    val useVulkan: Boolean = true,
    val wallpaperScaleMode: String = "fill",
    val rotateMismatchEnabled: Boolean = false,
    val rotateMismatchCw: Boolean = true,
    val videoSharpnessMode: String = "standard",
    /** Global video-grid decoder stagger ms (1s…3s discrete). */
    val videoGridStaggerMs: Long = VideoGridStagger.DEFAULT_MS,
    val doubleTapEnabled: Boolean = false,
    /** Global: videos play once then advance (per-file override can force). */
    val videoPlayOnceEnabled: Boolean = false,
    val forceIconColor: String = "auto",
    val tileRandomImageTarget: String = "both",
    val tileRandomVideoTarget: String = "both",
    val tileRestoreTarget: String = "both",
    val tileStaticImageUri: String? = null,
    val tileStaticImageName: String = "",
    val tileStaticImageTarget: String = "both",
    val promptActivateServiceClass: String? = null,
    val pendingPromptLock: Boolean = false,
    val selectedFolderUri: String? = null,
    val defaultHomeImageFolderUri: String? = null,
    val defaultLockImageFolderUri: String? = null,
    val defaultHomeVideoFolderUri: String? = null,
    val defaultLockVideoFolderUri: String? = null,
    /** Wallpaper tabbar “指定” — home/lock × image/video, independent stores. */
    val activeHomeImageFolderUri: String? = null,
    val activeHomeVideoFolderUri: String? = null,
    val activeLockImageFolderUri: String? = null,
    val activeLockVideoFolderUri: String? = null,
    val scheduleEnabled: Boolean = false,
    /** Currently applied home / lock wallpaper content URIs (from prefs). */
    val homeAppliedUri: String? = null,
    val lockAppliedUri: String? = null,
    val homeIsVideo: Boolean = false,
    val lockIsVideo: Boolean = false,
    val presetEnabled: Boolean = false,
    /** Active slot 1..3 while [presetEnabled]; otherwise last selected / default 1. */
    val presetActiveSlot: Int = 1,
    val presetSlots: Map<Int, PresetSlotConfig> = PresetSlotConfig.emptyMap(),
    val presetHomeUri: String? = null,
    val presetHomeIsVideo: Boolean = false,
    val presetHomeSource: String = "file",
    val presetLockUri: String? = null,
    val presetLockIsVideo: Boolean = false,
    val presetLockSource: String = "file",
    /** QS tile: hide privacy-marked folders from UI. */
    val folderHideMode: Boolean = false,
    /** After About 8-tap switch: show marked folders even in hide mode. */
    val showHiddenFolders: Boolean = false,
    val markedFolders: List<FolderEntity> = emptyList(),
    /** Image grid: off | auto | manual (per screen). */
    val homeImageGridMode: String = ImageGrid.MODE_OFF,
    val lockImageGridMode: String = ImageGrid.MODE_OFF,
    val homeImageGridSize: Int = 4,
    val lockImageGridSize: Int = 4,
    val homeImageGridCellUris: List<String> = emptyList(),
    val lockImageGridCellUris: List<String> = emptyList(),
    /**
     * Picker-only draft: user tapped 手动选择 but has not confirmed yet.
     * Not persisted — process restart resets UI to prefs (usually 自动随机).
     * While drafting, rotation still follows persisted mode (auto).
     */
    val homeImageGridDraftManual: Boolean = false,
    val lockImageGridDraftManual: Boolean = false,
    /** Video grid: off | auto | manual (per screen). */
    val homeVideoGridMode: String = ImageGrid.MODE_OFF,
    val lockVideoGridMode: String = ImageGrid.MODE_OFF,
    val homeVideoGridSize: Int = 4,
    val lockVideoGridSize: Int = 4,
    val homeVideoGridCellUris: List<String> = emptyList(),
    val lockVideoGridCellUris: List<String> = emptyList(),
    /** Picker-only draft for video grid manual (not persisted). */
    val homeVideoGridDraftManual: Boolean = false,
    val lockVideoGridDraftManual: Boolean = false,
    /**
     * When non-null, UI should confirm: setting this single media will disable
     * the matching grid (image or video) on the affected screen(s).
     */
    val pendingDisableGridForSingle: WallpaperItem? = null,
)

@HiltViewModel
class WallpaperViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val folderRepository: FolderRepository,
    private val wallpaperRepository: WallpaperRepository,
    private val staticImageRepository: StaticImageRepository,
    private val prefs: SettingsPreferences,
    private val scheduleManager: ScheduleManager,
    private val sharpnessLogStore: SharpnessLogStore,
    private val presetManager: PresetManager,
    private val schemeResolver: WallpaperSchemeResolver,
    private val shuffleHistoryManager: ShuffleHistoryManager,
    private val wallpaperHistoryStore: WallpaperHistoryStore,
    private val mediaDisplayOverrideStore: MediaDisplayOverrideStore,
    private val imageGridApplier: ImageGridApplier,
    private val videoGridApplier: VideoGridApplier
) : ViewModel() {

    val sharpnessLogs = sharpnessLogStore.entries

    /** Per-file display overrides (scale now; rotation later). */
    val mediaDisplayOverrides: StateFlow<Map<String, MediaDisplayOverride>> =
        mediaDisplayOverrideStore.overrides
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /**
     * History list for UI. When folder-hide mode is on, entries from privacy-marked folders
     * are omitted (same visibility rule as picker / folder manager). Store itself is unchanged.
     */
    val wallpaperHistory: StateFlow<List<WallpaperHistoryEntry>> =
        combine(
            wallpaperHistoryStore.entries,
            prefs.folderHideMode,
            folderRepository.getMarkedFolders()
        ) { entries, hideMode, marked ->
            if (!hideMode) entries
            else {
                val hiddenUris = marked.mapTo(HashSet()) { it.uri }
                entries.filter { e ->
                    e.folderUri.isBlank() || e.folderUri !in hiddenUris
                }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _state = MutableStateFlow(WallpaperUiState())
    val state: StateFlow<WallpaperUiState> = _state.asStateFlow()

    /** In-memory tabbar picks: home/lock × image/video — never shared with schedule/preset. */
    private var savedHomeImage: String? = null
    private var savedHomeVideo: String? = null
    private var savedLockImage: String? = null
    private var savedLockVideo: String? = null
    /** Drops stale folder scans when the user switches tabs/folders quickly. */
    private val previewLoadGeneration = AtomicInteger(0)

    init {
        viewModelScope.launch {
            savedHomeImage = prefs.activeFolderUri(WallpaperTarget.HOME, FolderType.IMAGE).first()
            savedHomeVideo = prefs.activeFolderUri(WallpaperTarget.HOME, FolderType.VIDEO).first()
            savedLockImage = prefs.activeFolderUri(WallpaperTarget.LOCK, FolderType.IMAGE).first()
            savedLockVideo = prefs.activeFolderUri(WallpaperTarget.LOCK, FolderType.VIDEO).first()
            val homeVid = prefs.homeIsVideo.first()
            val lockVid = prefs.lockIsVideo.first()
            val img = folderRepository.getFoldersByType(FolderType.IMAGE).first()
            val vid = folderRepository.getFoldersByType(FolderType.VIDEO).first()
            _state.update {
                it.copy(
                    imageFolders = img,
                    videoFolders = vid,
                    homeIsVideo = homeVid,
                    lockIsVideo = lockVid,
                    isLoadingPreview = true,
                    previewItems = emptyList()
                )
            }
            applyPickerDefaultSelection()

            combine(
                folderRepository.getFoldersByType(FolderType.IMAGE),
                folderRepository.getFoldersByType(FolderType.VIDEO),
                prefs.useVulkan
            ) { imgFolders, vidFolders, useVulkan ->
                Triple(imgFolders, vidFolders, useVulkan)
            }.collect { (imgFolders, vidFolders, vulkan) ->
                _state.update { s ->
                    val sel = s.selectedFolderUri
                    val list = if (s.mediaTab == MediaTab.VIDEO) vidFolders else imgFolders
                    val schemeLocked = s.presetEnabled || (s.scheduleEnabled && !s.presetEnabled)
                    val dropHidden = sel != null &&
                        !schemeLocked &&
                        s.mediaTab != MediaTab.STATIC &&
                        list.none { it.uri == sel }
                    s.copy(
                        imageFolders = imgFolders,
                        videoFolders = vidFolders,
                        useVulkan = vulkan,
                        selectedFolderUri = if (dropHidden) null else sel,
                        previewItems = if (dropHidden) emptyList() else s.previewItems,
                        isLoadingPreview = if (dropHidden) true else s.isLoadingPreview
                    )
                }
                loadPreviewItems(clearFirst = false)
            }
        }

        viewModelScope.launch {
            combine(prefs.homeIsVideo, prefs.lockIsVideo) { home, lock -> home to lock }
                .collect { (home, lock) ->
                    _state.update { it.copy(homeIsVideo = home, lockIsVideo = lock) }
                }
        }

        viewModelScope.launch {
            prefs.forceIconColor.collect { color ->
                _state.update { it.copy(forceIconColor = color) }
            }
        }

        viewModelScope.launch {
            prefs.doubleTapEnabled.collect { enabled ->
                _state.update { it.copy(doubleTapEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            prefs.videoPlayOnceEnabled.collect { enabled ->
                _state.update { it.copy(videoPlayOnceEnabled = enabled) }
            }
        }

        viewModelScope.launch {
            combine(
                prefs.homeImageGridMode,
                prefs.lockImageGridMode,
                prefs.homeImageGridSize,
                prefs.lockImageGridSize
            ) { homeMode, lockMode, homeSize, lockSize ->
                arrayOf(homeMode, lockMode, homeSize, lockSize)
            }.collect { packed ->
                _state.update {
                    it.copy(
                        homeImageGridMode = packed[0] as String,
                        lockImageGridMode = packed[1] as String,
                        homeImageGridSize = packed[2] as Int,
                        lockImageGridSize = packed[3] as Int
                    )
                }
            }
        }
        viewModelScope.launch {
            combine(prefs.homeImageGridCellUris, prefs.lockImageGridCellUris) { home, lock ->
                home to lock
            }.collect { (home, lock) ->
                _state.update {
                    it.copy(homeImageGridCellUris = home, lockImageGridCellUris = lock)
                }
            }
        }
        viewModelScope.launch {
            combine(
                prefs.homeVideoGridMode,
                prefs.lockVideoGridMode,
                prefs.homeVideoGridSize,
                prefs.lockVideoGridSize
            ) { homeMode, lockMode, homeSize, lockSize ->
                arrayOf(homeMode, lockMode, homeSize, lockSize)
            }.collect { packed ->
                _state.update {
                    it.copy(
                        homeVideoGridMode = packed[0] as String,
                        lockVideoGridMode = packed[1] as String,
                        homeVideoGridSize = packed[2] as Int,
                        lockVideoGridSize = packed[3] as Int
                    )
                }
            }
        }
        viewModelScope.launch {
            combine(prefs.homeVideoGridCellUris, prefs.lockVideoGridCellUris) { home, lock ->
                home to lock
            }.collect { (home, lock) ->
                _state.update {
                    it.copy(homeVideoGridCellUris = home, lockVideoGridCellUris = lock)
                }
            }
        }

        viewModelScope.launch {
            combine(
                prefs.wallpaperScaleMode,
                prefs.rotateMismatchEnabled,
                prefs.rotateMismatchCw
            ) { scale, rotateEn, rotateCw ->
                Triple(scale, rotateEn, rotateCw)
            }.collect { (scale, rotateEn, rotateCw) ->
                _state.update {
                    it.copy(
                        wallpaperScaleMode = scale,
                        rotateMismatchEnabled = rotateEn,
                        rotateMismatchCw = rotateCw
                    )
                }
            }
        }

        viewModelScope.launch {
            prefs.videoSharpnessMode.collect { sharpness ->
                _state.update { it.copy(videoSharpnessMode = sharpness) }
            }
        }

        viewModelScope.launch {
            prefs.videoGridStaggerMs.collect { ms ->
                _state.update { it.copy(videoGridStaggerMs = ms) }
            }
        }

        viewModelScope.launch {
            combine(
                prefs.tileRandomImageTarget,
                prefs.tileRandomVideoTarget,
                prefs.tileRestoreTarget
            ) { img, vid, restore -> Triple(img, vid, restore) }
                .collect { (img, vid, restore) ->
                    _state.update { it.copy(tileRandomImageTarget = img, tileRandomVideoTarget = vid, tileRestoreTarget = restore) }
                }
        }

        viewModelScope.launch {
            combine(
                prefs.tileStaticImageUri,
                prefs.tileStaticImageName,
                prefs.tileStaticImageTarget
            ) { uri, name, target -> Triple(uri, name, target) }
                .collect { (uri, name, target) ->
                    _state.update { it.copy(tileStaticImageUri = uri, tileStaticImageName = name, tileStaticImageTarget = target) }
                }
        }

        viewModelScope.launch {
            staticImageRepository.getAll().collect { items ->
                _state.update { s ->
                    val preview = if (s.mediaTab == MediaTab.STATIC) items else s.previewItems
                    s.copy(staticImages = items, previewItems = preview)
                }
            }
        }

        viewModelScope.launch {
            combine(
                prefs.defaultHomeImageFolderUri,
                prefs.defaultLockImageFolderUri,
                prefs.defaultHomeVideoFolderUri,
                prefs.defaultLockVideoFolderUri
            ) { homeImg, lockImg, homeVid, lockVid ->
                listOf(homeImg, lockImg, homeVid, lockVid)
            }.collect { d ->
                _state.update { it.copy(
                    defaultHomeImageFolderUri = d[0],
                    defaultLockImageFolderUri = d[1],
                    defaultHomeVideoFolderUri = d[2],
                    defaultLockVideoFolderUri = d[3]
                )}
            }
        }

        viewModelScope.launch {
            combine(
                prefs.activeFolderUri(WallpaperTarget.HOME, FolderType.IMAGE),
                prefs.activeFolderUri(WallpaperTarget.HOME, FolderType.VIDEO),
                prefs.activeFolderUri(WallpaperTarget.LOCK, FolderType.IMAGE),
                prefs.activeFolderUri(WallpaperTarget.LOCK, FolderType.VIDEO)
            ) { hImg, hVid, lImg, lVid ->
                listOf(hImg, hVid, lImg, lVid)
            }.collect { d ->
                savedHomeImage = d[0]
                savedHomeVideo = d[1]
                savedLockImage = d[2]
                savedLockVideo = d[3]
                _state.update {
                    it.copy(
                        activeHomeImageFolderUri = d[0],
                        activeHomeVideoFolderUri = d[1],
                        activeLockImageFolderUri = d[2],
                        activeLockVideoFolderUri = d[3]
                    )
                }
            }
        }

        viewModelScope.launch {
            combine(prefs.scheduleEnabled, prefs.presetEnabled) { scheduleOn, presetOn ->
                scheduleOn to presetOn
            }.collect { (scheduleOn, presetOn) ->
                _state.update { it.copy(scheduleEnabled = scheduleOn, presetEnabled = presetOn) }
                when {
                    presetOn -> syncFolderToPreset()
                    scheduleOn -> syncFolderToSchedule()
                    else -> applyPickerDefaultSelection()
                }
            }
        }

        viewModelScope.launch {
            combine(prefs.homeWallpaperUri, prefs.lockWallpaperUri) { home, lock ->
                home to lock
            }.collect { (home, lock) ->
                _state.update { it.copy(homeAppliedUri = home, lockAppliedUri = lock) }
            }
        }

        viewModelScope.launch {
            combine(
                prefs.presetEnabled,
                prefs.presetActiveSlot,
                prefs.presetSlots
            ) { enabled, active, slots ->
                Triple(enabled, active, slots)
            }.collect { (enabled, active, slots) ->
                val slotId = if (enabled) active else active
                val cfg = slots[slotId] ?: PresetSlotConfig()
                _state.update {
                    it.copy(
                        presetEnabled = enabled,
                        presetActiveSlot = active,
                        presetSlots = slots,
                        presetHomeUri = cfg.homeUri,
                        presetHomeIsVideo = cfg.homeIsVideo,
                        presetHomeSource = cfg.homeSource,
                        presetLockUri = cfg.lockUri,
                        presetLockIsVideo = cfg.lockIsVideo,
                        presetLockSource = cfg.lockSource
                    )
                }
                if (enabled) syncFolderToPreset()
            }
        }

        viewModelScope.launch {
            combine(prefs.folderHideMode, prefs.showHiddenFolders) { hide, show ->
                hide to show
            }.collect { (hide, show) ->
                _state.update { it.copy(folderHideMode = hide, showHiddenFolders = show) }
            }
        }
        viewModelScope.launch {
            folderRepository.getMarkedFolders().collect { list ->
                _state.update { it.copy(markedFolders = list) }
            }
        }
    }

    /** True when schedule (not preset) is driving folder resolution. */
    private fun isScheduleDrivingUi(): Boolean =
        _state.value.scheduleEnabled && !_state.value.presetEnabled

    private fun isPresetDrivingUi(): Boolean = _state.value.presetEnabled

    /** Lock picker to the active schedule folder for the current target (UI only — does not overwrite active prefs). */
    private suspend fun syncFolderToSchedule() {
        if (!scheduleManager.isEnabled()) return
        val screen = when (_state.value.target) {
            WallpaperTarget.LOCK -> WallpaperTarget.LOCK
            else -> WallpaperTarget.HOME
        }
        val rule = scheduleManager.currentRule(screen) ?: return
        val tab = if (rule.media == FolderType.VIDEO) MediaTab.VIDEO else MediaTab.IMAGE
        _state.update {
            it.copy(
                mediaTab = tab,
                selectedFolderUri = rule.folderUri,
                selectedItem = null,
                previewItems = emptyList(),
                isLoadingPreview = true
            )
        }
        loadPreviewItems(clearFirst = false)
    }

    private suspend fun syncFolderToPreset() {
        if (!_state.value.presetEnabled) return
        val cfg = _state.value.presetSlots[_state.value.presetActiveSlot] ?: return
        val screen = when (_state.value.target) {
            WallpaperTarget.LOCK -> WallpaperTarget.LOCK
            else -> WallpaperTarget.HOME
        }
        val isVideo = if (screen == WallpaperTarget.LOCK) cfg.lockIsVideo else cfg.homeIsVideo
        val source = if (screen == WallpaperTarget.LOCK) cfg.lockSource else cfg.homeSource
        val uri = if (screen == WallpaperTarget.LOCK) cfg.lockUri else cfg.homeUri
        if (source != "folder" || uri.isNullOrBlank()) return
        val tab = if (isVideo) MediaTab.VIDEO else MediaTab.IMAGE
        _state.update {
            it.copy(
                mediaTab = tab,
                selectedFolderUri = uri,
                selectedItem = null,
                previewItems = emptyList(),
                isLoadingPreview = true
            )
        }
        loadPreviewItems(clearFirst = false)
    }

    private fun refreshPresetTiles() {
        requestTileListening(context, PresetTileService::class.java)
        requestTileListening(context, Preset2TileService::class.java)
        requestTileListening(context, Preset3TileService::class.java)
        requestTileListening(context, ScheduleTileService::class.java)
    }

    fun presetSlotConfig(slot: Int): PresetSlotConfig =
        _state.value.presetSlots[PresetSlotConfig.normalizeSlot(slot)] ?: PresetSlotConfig()

    private fun screenTarget(): WallpaperTarget =
        if (_state.value.target == WallpaperTarget.LOCK) WallpaperTarget.LOCK else WallpaperTarget.HOME

    private fun putSaved(target: WallpaperTarget, tab: MediaTab, uri: String?) {
        when {
            target == WallpaperTarget.LOCK && tab == MediaTab.IMAGE -> savedLockImage = uri
            target == WallpaperTarget.LOCK && tab == MediaTab.VIDEO -> savedLockVideo = uri
            tab == MediaTab.IMAGE -> savedHomeImage = uri
            tab == MediaTab.VIDEO -> savedHomeVideo = uri
        }
    }

    /**
     * Picker dropdown default (browse only — does not write 指定仓):
     * type matches current screen wallpaper → resolve folder if visible;
     * else / hidden / miss → null = 「全部文件夹」.
     */
    private suspend fun defaultPickerFolderUri(
        target: WallpaperTarget,
        tab: MediaTab
    ): String? {
        if (tab != MediaTab.IMAGE && tab != MediaTab.VIDEO) return null
        val wantVideo = tab == MediaTab.VIDEO
        val screenIsVideo = if (target == WallpaperTarget.LOCK) {
            _state.value.lockIsVideo
        } else {
            _state.value.homeIsVideo
        }
        if (wantVideo != screenIsVideo) return null
        val type = if (wantVideo) FolderType.VIDEO else FolderType.IMAGE
        val uri = schemeResolver.resolveFolderUri(target, type) ?: return null
        val visible = if (wantVideo) _state.value.videoFolders else _state.value.imageFolders
        return uri.takeIf { u -> visible.any { it.uri == u } }
    }

    /** After schedule/preset release, or tab/target change — browse default only. */
    private suspend fun applyPickerDefaultSelection() {
        when {
            isPresetDrivingUi() -> {
                syncFolderToPreset()
                return
            }
            isScheduleDrivingUi() -> {
                syncFolderToSchedule()
                return
            }
        }
        savedHomeImage = prefs.activeFolderUri(WallpaperTarget.HOME, FolderType.IMAGE).first()
        savedHomeVideo = prefs.activeFolderUri(WallpaperTarget.HOME, FolderType.VIDEO).first()
        savedLockImage = prefs.activeFolderUri(WallpaperTarget.LOCK, FolderType.IMAGE).first()
        savedLockVideo = prefs.activeFolderUri(WallpaperTarget.LOCK, FolderType.VIDEO).first()
        val tab = _state.value.mediaTab
        if (tab == MediaTab.STATIC) return
        val folderUri = defaultPickerFolderUri(screenTarget(), tab)
        _state.update {
            it.copy(
                selectedFolderUri = folderUri,
                selectedItem = null,
                previewItems = emptyList(),
                isLoadingPreview = true
            )
        }
        loadPreviewItems(clearFirst = false)
    }

    fun setMediaTab(tab: MediaTab) {
        if (_state.value.isLoadingPreview && _state.value.mediaTab == tab) return
        if (isPresetDrivingUi()) {
            _state.update { it.copy(errorMessage = "预设方案已启用，请先关闭预设") }
            viewModelScope.launch { syncFolderToPreset() }
            return
        }
        if (isScheduleDrivingUi() && tab == MediaTab.STATIC) {
            _state.update { it.copy(errorMessage = "时段方案已启用，请使用当前时段文件夹") }
            return
        }
        if (isScheduleDrivingUi()) {
            viewModelScope.launch { syncFolderToSchedule() }
            return
        }
        // Clear grid in the same frame as the tab change so image thumbs never
        // sit under the video tab (or vice versa) while SAF scan is slow.
        _state.update {
            it.copy(
                mediaTab = tab,
                selectedItem = null,
                selectedFolderUri = null,
                previewItems = emptyList(),
                isLoadingPreview = true
            )
        }
        viewModelScope.launch {
            val folderUri = defaultPickerFolderUri(screenTarget(), tab)
            if (_state.value.mediaTab != tab) return@launch
            _state.update {
                it.copy(
                    selectedFolderUri = folderUri,
                    previewItems = emptyList(),
                    isLoadingPreview = true
                )
            }
            loadPreviewItems(clearFirst = false)
        }
    }

    fun setTarget(target: WallpaperTarget) {
        _state.update { it.copy(target = target) }
        viewModelScope.launch { applyPickerDefaultSelection() }
    }

    fun selectItem(item: WallpaperItem) {
        if (_state.value.isLoadingPreview) return
        _state.update { it.copy(selectedItem = item) }
    }

    /**
     * Browse-only: changes the picker preview folder.
     * Does NOT write 指定仓 — that happens when the user actually sets a wallpaper
     * (see [rememberActiveFolderFromItem]), so merely opening/refreshing folder B
     * cannot steal rotation away from folder A.
     */
    fun selectFolder(folderUri: String?) {
        if (_state.value.isLoadingPreview) return
        if (isPresetDrivingUi()) {
            _state.update { it.copy(errorMessage = "预设方案已启用，只能使用预设文件夹") }
            return
        }
        if (isScheduleDrivingUi()) {
            _state.update { it.copy(errorMessage = "时段方案已启用，只能使用当前时段文件夹") }
            return
        }
        val tab = _state.value.mediaTab
        if (tab != MediaTab.IMAGE && tab != MediaTab.VIDEO) return
        _state.update {
            it.copy(
                selectedFolderUri = folderUri,
                selectedItem = null,
                previewItems = emptyList(),
                isLoadingPreview = true
            )
        }
        loadPreviewItems(clearFirst = false)
    }

    /** Persist 指定仓 from a wallpaper that was actually applied. */
    private suspend fun rememberActiveFolderFromItem(
        item: WallpaperItem,
        target: WallpaperTarget
    ) {
        if (item.folderUri.isBlank()) return
        if (item.type != FolderType.IMAGE && item.type != FolderType.VIDEO) return
        val screens = when (target) {
            WallpaperTarget.BOTH -> listOf(WallpaperTarget.HOME, WallpaperTarget.LOCK)
            WallpaperTarget.LOCK -> listOf(WallpaperTarget.LOCK)
            else -> listOf(WallpaperTarget.HOME)
        }
        val tab = if (item.type == FolderType.VIDEO) MediaTab.VIDEO else MediaTab.IMAGE
        for (screen in screens) {
            putSaved(screen, tab, item.folderUri)
            prefs.setActiveFolder(screen, item.type, item.folderUri)
        }
    }

    /** Button-state scheme for banners: preset > schedule > tabbar > default. */
    suspend fun currentScheme(): WallpaperScheme = schemeResolver.currentScheme()

    fun setWallpaper() {
        val state = _state.value
        if (state.mediaTab == MediaTab.IMAGE && shouldUseImageGrid(state.target, state)) {
            viewModelScope.launch {
                // Draft manual is not confirmed yet → still auto fill.
                val preferManual =
                    imageGridModeFor(state.target, state) == ImageGrid.MODE_MANUAL &&
                        !isImageGridDraftManual(state.target, state)
                applyImageGridFromPicker(
                    preferManual = preferManual,
                    fromRandom = false
                )
            }
            return
        }
        if (state.mediaTab == MediaTab.VIDEO && shouldUseVideoGrid(state.target, state)) {
            viewModelScope.launch {
                val preferManual =
                    videoGridModeFor(state.target, state) == ImageGrid.MODE_MANUAL &&
                        !isVideoGridDraftManual(state.target, state)
                applyVideoGridFromPicker(
                    preferManual = preferManual,
                    fromRandom = false
                )
            }
            return
        }
        val item = state.selectedItem ?: return
        viewModelScope.launch { applyWallpaperItem(item, fromRandom = false) }
    }

    /**
     * Set wallpaper from an explicit item (preview / history).
     * If matching media grid is on, asks UI to confirm disabling that grid first.
     */
    fun setWallpaperItem(item: WallpaperItem) {
        val state = _state.value
        val needsDisable =
            item.gridCellUris.isEmpty() && when (item.type) {
                FolderType.IMAGE -> shouldUseImageGrid(state.target, state)
                FolderType.VIDEO -> shouldUseVideoGrid(state.target, state)
                else -> false
            }
        if (needsDisable) {
            _state.update { it.copy(pendingDisableGridForSingle = item) }
            return
        }
        viewModelScope.launch { applyWallpaperItem(item, fromRandom = false) }
    }

    fun cancelDisableGridForSingle() {
        _state.update { it.copy(pendingDisableGridForSingle = null) }
    }

    /** Confirm: turn off matching media grid on affected screens, then set the pending single. */
    fun confirmDisableGridAndSetSingle() {
        val item = _state.value.pendingDisableGridForSingle ?: return
        viewModelScope.launch {
            val target = _state.value.target
            val screens = when (target) {
                WallpaperTarget.BOTH -> listOf(WallpaperTarget.HOME, WallpaperTarget.LOCK)
                WallpaperTarget.LOCK -> listOf(WallpaperTarget.LOCK)
                else -> listOf(WallpaperTarget.HOME)
            }
            for (screen in screens) {
                when (item.type) {
                    FolderType.VIDEO -> {
                        if (ImageGrid.isEnabled(prefs.videoGridMode(screen).first())) {
                            prefs.setVideoGridMode(screen, ImageGrid.MODE_OFF)
                        }
                    }
                    else -> {
                        if (ImageGrid.isEnabled(prefs.imageGridMode(screen).first())) {
                            prefs.setImageGridMode(screen, ImageGrid.MODE_OFF)
                        }
                    }
                }
            }
            _state.update { it.copy(pendingDisableGridForSingle = null) }
            applyWallpaperItem(item, fromRandom = false)
        }
    }

    /** Re-apply a history media-grid group (refills missing cells randomly). */
    fun applyHistoryGridEntry(entry: WallpaperHistoryEntry) {
        if (!entry.isGrid) {
            entry.toWallpaperItem()?.let { setWallpaperItem(it) }
            return
        }
        val isVideo = entry.type == "video"
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val target = when (entry.target) {
                    "lock" -> WallpaperTarget.LOCK
                    else -> WallpaperTarget.HOME
                }
                val gridSize = entry.gridSize.takeIf { it > 0 } ?: entry.cellUris.size
                val ok = if (isVideo) {
                    if (!ImageGrid.isEnabled(prefs.videoGridMode(target).first())) {
                        prefs.setVideoGridMode(target, ImageGrid.MODE_AUTO)
                    }
                    if (entry.gridSize > 0) {
                        prefs.setVideoGridSize(target, entry.gridSize)
                    }
                    videoGridApplier.applyHistoryGroup(
                        target = target,
                        folderUri = entry.folderUri,
                        cellUris = entry.cellUris,
                        gridSize = gridSize
                    )
                } else {
                    if (!ImageGrid.isEnabled(prefs.imageGridMode(target).first())) {
                        prefs.setImageGridMode(target, ImageGrid.MODE_AUTO)
                    }
                    if (entry.gridSize > 0) {
                        prefs.setImageGridSize(target, entry.gridSize)
                    }
                    imageGridApplier.applyHistoryGroup(
                        target = target,
                        folderUri = entry.folderUri,
                        cellUris = entry.cellUris,
                        gridSize = gridSize
                    )
                }
                if (!ok) {
                    _state.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = if (isVideo) {
                                "应用视频宫格组失败：文件夹无可用视频"
                            } else {
                                "应用宫格组失败：文件夹无可用图片"
                            }
                        )
                    }
                    return@launch
                }
                finishApplyUi(
                    target,
                    fromRandom = false,
                    grid = !isVideo,
                    videoGrid = isVideo
                )
            } catch (e: Exception) {
                _state.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "应用宫格组失败")
                }
            }
        }
    }

    fun removeHistoryCell(entryId: String, cellUri: String) {
        viewModelScope.launch {
            wallpaperHistoryStore.removeCell(entryId, cellUri)
        }
    }

    fun removeHistoryEntry(entryId: String) {
        viewModelScope.launch {
            wallpaperHistoryStore.removeById(entryId)
        }
    }

    /** Random pick from the current picker folder (or visible pool) and set as wallpaper. */
    fun setRandomWallpaper() {
        if (isPresetDrivingUi()) {
            _state.update { it.copy(errorMessage = "预设方案已启用，请先关闭预设再手动指定") }
            return
        }
        if (isScheduleDrivingUi()) {
            _state.update { it.copy(errorMessage = "时段方案已启用，请从当前时段文件夹选择") }
            return
        }
        val tab = _state.value.mediaTab
        if (tab != MediaTab.IMAGE && tab != MediaTab.VIDEO) return
        val state = _state.value
        if (tab == MediaTab.IMAGE && shouldUseImageGrid(state.target, state)) {
            viewModelScope.launch {
                applyImageGridFromPicker(preferManual = false, fromRandom = true)
            }
            return
        }
        if (tab == MediaTab.VIDEO && shouldUseVideoGrid(state.target, state)) {
            viewModelScope.launch {
                applyVideoGridFromPicker(preferManual = false, fromRandom = true)
            }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val type = if (tab == MediaTab.VIDEO) FolderType.VIDEO else FolderType.IMAGE
                val sel = _state.value.selectedFolderUri
                val items = when {
                    !sel.isNullOrBlank() ->
                        folderRepository.getItemsFromFolder(sel, type)
                    else -> {
                        val cached = _state.value.previewItems.filter { it.type == type }
                        if (cached.isNotEmpty()) cached
                        else {
                            val folders = if (type == FolderType.VIDEO) {
                                _state.value.videoFolders
                            } else {
                                _state.value.imageFolders
                            }
                            folders.flatMap { folderRepository.getItemsFromFolder(it.uri, type) }
                        }
                    }
                }
                if (items.isEmpty()) {
                    _state.update { it.copy(isLoading = false, errorMessage = "当前文件夹没有可设置的文件") }
                    return@launch
                }
                val picked = if (!sel.isNullOrBlank()) {
                    shuffleHistoryManager.pickNext(items, sel, type) ?: items.random()
                } else {
                    shuffleHistoryManager.pickNextFromPool(items, type) ?: items.random()
                }
                applyWallpaperItem(picked, fromRandom = true)
            } catch (e: Exception) {
                _state.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "随机设置失败")
                }
            }
        }
    }

    /** True while picking cells (draft or confirmed manual). */
    private fun isImageGridManualSelecting(target: WallpaperTarget, state: WallpaperUiState): Boolean =
        isImageGridDraftManual(target, state) ||
            imageGridModeFor(target, state) == ImageGrid.MODE_MANUAL

    private fun isImageGridDraftManual(target: WallpaperTarget, state: WallpaperUiState): Boolean =
        when (target) {
            WallpaperTarget.LOCK -> state.lockImageGridDraftManual
            else -> state.homeImageGridDraftManual
        }

    private fun setDraftManual(target: WallpaperTarget, draft: Boolean) {
        _state.update {
            when (target) {
                WallpaperTarget.LOCK -> it.copy(lockImageGridDraftManual = draft)
                WallpaperTarget.HOME -> it.copy(homeImageGridDraftManual = draft)
                WallpaperTarget.BOTH -> it.copy(
                    homeImageGridDraftManual = draft,
                    lockImageGridDraftManual = draft
                )
            }
        }
    }

    private fun isVideoGridManualSelecting(target: WallpaperTarget, state: WallpaperUiState): Boolean =
        isVideoGridDraftManual(target, state) ||
            videoGridModeFor(target, state) == ImageGrid.MODE_MANUAL

    private fun isVideoGridDraftManual(target: WallpaperTarget, state: WallpaperUiState): Boolean =
        when (target) {
            WallpaperTarget.LOCK -> state.lockVideoGridDraftManual
            else -> state.homeVideoGridDraftManual
        }

    private fun setVideoDraftManual(target: WallpaperTarget, draft: Boolean) {
        _state.update {
            when (target) {
                WallpaperTarget.LOCK -> it.copy(lockVideoGridDraftManual = draft)
                WallpaperTarget.HOME -> it.copy(homeVideoGridDraftManual = draft)
                WallpaperTarget.BOTH -> it.copy(
                    homeVideoGridDraftManual = draft,
                    lockVideoGridDraftManual = draft
                )
            }
        }
    }

    /** Toggle a URI in the manual image-grid selection for the current target. */
    fun toggleImageGridCell(uri: String) {
        val state = _state.value
        val target = state.target
        if (target == WallpaperTarget.BOTH) return
        if (!isImageGridManualSelecting(target, state)) return
        val size = imageGridSizeFor(target, state)
        val need = ImageGrid.cellCount(size)
        val current = imageGridCellsFor(target, state).toMutableList()
        if (uri in current) {
            current.remove(uri)
        } else if (current.size < need) {
            current += uri
        } else {
            // Full: drop oldest selection and add the new one (no need to deselect first).
            current.removeAt(0)
            current += uri
        }
        viewModelScope.launch { prefs.setImageGridCellUris(target, current) }
    }

    /** Toggle a URI in the manual video-grid selection for the current target. */
    fun toggleVideoGridCell(uri: String) {
        val state = _state.value
        val target = state.target
        if (target == WallpaperTarget.BOTH) return
        if (!isVideoGridManualSelecting(target, state)) return
        val size = videoGridSizeFor(target, state)
        val need = ImageGrid.cellCount(size)
        val current = videoGridCellsFor(target, state).toMutableList()
        if (uri in current) {
            current.remove(uri)
        } else if (current.size < need) {
            current += uri
        } else {
            current.removeAt(0)
            current += uri
        }
        viewModelScope.launch { prefs.setVideoGridCellUris(target, current) }
    }

    /** Basics settings / picker auto: persist mode then apply (off→single; on→compose). */
    fun setImageGridMode(target: WallpaperTarget, mode: String) {
        viewModelScope.launch {
            val normalized = ImageGrid.normalizeMode(mode)
            // Draft is picker-only; settings never leaves a hanging draft.
            setDraftManual(target, false)
            prefs.setImageGridMode(target, normalized)
            when (normalized) {
                ImageGrid.MODE_OFF -> {
                    val ok = imageGridApplier.applySingleImage(target)
                    if (ok) finishApplyUi(target, fromRandom = true, grid = false)
                    else _state.update {
                        it.copy(errorMessage = "已关闭宫格，但未能切换单图（文件夹可能为空）")
                    }
                }
                ImageGrid.MODE_AUTO, ImageGrid.MODE_MANUAL -> {
                    val ok = imageGridApplier.tryApplyFromPicker(
                        target = target,
                        preferManual = normalized == ImageGrid.MODE_MANUAL,
                        folderUriHint = null
                    )
                    if (ok) finishApplyUi(target, fromRandom = false, grid = true)
                    else _state.update {
                        it.copy(errorMessage = "宫格应用失败：请确认图片文件夹有内容")
                    }
                }
            }
        }
    }

    fun setImageGridSize(target: WallpaperTarget, size: Int) {
        viewModelScope.launch {
            val normalized = ImageGrid.normalizeSize(size)
            prefs.setImageGridSize(target, normalized)
            val need = ImageGrid.cellCount(normalized)
            val cells = prefs.imageGridCellUris(target).first()
            if (cells.size > need) {
                prefs.setImageGridCellUris(target, cells.take(need))
            }
            val mode = ImageGrid.normalizeMode(prefs.imageGridMode(target).first())
            if (!ImageGrid.isEnabled(mode)) return@launch
            val ok = imageGridApplier.tryApplyFromPicker(
                target = target,
                preferManual = mode == ImageGrid.MODE_MANUAL,
                folderUriHint = null
            )
            if (ok) finishApplyUi(target, fromRandom = false, grid = true)
            else _state.update {
                it.copy(errorMessage = "宫格应用失败：请确认图片文件夹有内容")
            }
        }
    }

    /** Settings: persist video-grid mode then apply (off→single video; on→pick cell group). */
    fun setVideoGridMode(target: WallpaperTarget, mode: String) {
        viewModelScope.launch {
            val normalized = ImageGrid.normalizeMode(mode)
            setVideoDraftManual(target, false)
            prefs.setVideoGridMode(target, normalized)
            when (normalized) {
                ImageGrid.MODE_OFF -> {
                    val ok = videoGridApplier.applySingleVideo(target)
                    if (ok) finishApplyUi(target, fromRandom = true, grid = false, videoGrid = false)
                    else _state.update {
                        it.copy(errorMessage = "已关闭视频宫格，但未能切换单视频（文件夹可能为空）")
                    }
                }
                ImageGrid.MODE_AUTO, ImageGrid.MODE_MANUAL -> {
                    val ok = videoGridApplier.tryApplyFromPicker(
                        target = target,
                        preferManual = normalized == ImageGrid.MODE_MANUAL,
                        folderUriHint = null
                    )
                    if (ok) finishApplyUi(target, fromRandom = false, grid = false, videoGrid = true)
                    else _state.update {
                        it.copy(errorMessage = "视频宫格应用失败：请确认视频文件夹有内容")
                    }
                }
            }
        }
    }

    /** Settings: persist size, trim cells, re-apply group when enabled. */
    fun setVideoGridSize(target: WallpaperTarget, size: Int) {
        viewModelScope.launch {
            val normalized = ImageGrid.normalizeSize(size)
            prefs.setVideoGridSize(target, normalized)
            val need = ImageGrid.cellCount(normalized)
            val cells = prefs.videoGridCellUris(target).first()
            if (cells.size > need) {
                prefs.setVideoGridCellUris(target, cells.take(need))
            }
            val mode = ImageGrid.normalizeMode(prefs.videoGridMode(target).first())
            if (!ImageGrid.isEnabled(mode)) return@launch
            val ok = videoGridApplier.tryApplyFromPicker(
                target = target,
                preferManual = mode == ImageGrid.MODE_MANUAL,
                folderUriHint = null
            )
            if (ok) finishApplyUi(target, fromRandom = false, grid = false, videoGrid = true)
            else _state.update {
                it.copy(errorMessage = "视频宫格应用失败：请确认视频文件夹有内容")
            }
        }
    }

    /** Picker: select 手动 — draft only; rotation stays on persisted auto until confirm. */
    fun beginImageGridManualDraft(target: WallpaperTarget) {
        if (target == WallpaperTarget.BOTH) return
        setDraftManual(target, true)
    }

    /** Picker: select 自动随机 — persist auto, clear draft, apply once. */
    fun setImageGridFillAuto(target: WallpaperTarget) {
        if (target == WallpaperTarget.BOTH) return
        setImageGridMode(target, ImageGrid.MODE_AUTO)
    }

    /** Picker: 确认设置 — persist manual + apply selected cells (fill gaps randomly). */
    fun confirmImageGridManual(target: WallpaperTarget) {
        if (target == WallpaperTarget.BOTH) return
        viewModelScope.launch {
            setDraftManual(target, false)
            prefs.setImageGridMode(target, ImageGrid.MODE_MANUAL)
            if (_state.value.target != target) {
                _state.update { it.copy(target = target) }
            }
            applyImageGridFromPicker(
                preferManual = true,
                fromRandom = false
            )
        }
    }

    fun beginVideoGridManualDraft(target: WallpaperTarget) {
        if (target == WallpaperTarget.BOTH) return
        setVideoDraftManual(target, true)
    }

    fun setVideoGridFillAuto(target: WallpaperTarget) {
        if (target == WallpaperTarget.BOTH) return
        setVideoGridMode(target, ImageGrid.MODE_AUTO)
    }

    fun confirmVideoGridManual(target: WallpaperTarget) {
        if (target == WallpaperTarget.BOTH) return
        viewModelScope.launch {
            setVideoDraftManual(target, false)
            prefs.setVideoGridMode(target, ImageGrid.MODE_MANUAL)
            if (_state.value.target != target) {
                _state.update { it.copy(target = target) }
            }
            applyVideoGridFromPicker(preferManual = true, fromRandom = false)
        }
    }

    private fun shouldUseImageGrid(target: WallpaperTarget, state: WallpaperUiState): Boolean =
        when (target) {
            WallpaperTarget.HOME -> ImageGrid.isEnabled(state.homeImageGridMode)
            WallpaperTarget.LOCK -> ImageGrid.isEnabled(state.lockImageGridMode)
            WallpaperTarget.BOTH ->
                ImageGrid.isEnabled(state.homeImageGridMode) ||
                    ImageGrid.isEnabled(state.lockImageGridMode)
        }

    private fun shouldUseVideoGrid(target: WallpaperTarget, state: WallpaperUiState): Boolean =
        when (target) {
            WallpaperTarget.HOME -> ImageGrid.isEnabled(state.homeVideoGridMode)
            WallpaperTarget.LOCK -> ImageGrid.isEnabled(state.lockVideoGridMode)
            WallpaperTarget.BOTH ->
                ImageGrid.isEnabled(state.homeVideoGridMode) ||
                    ImageGrid.isEnabled(state.lockVideoGridMode)
        }

    private fun imageGridModeFor(target: WallpaperTarget, state: WallpaperUiState): String =
        when (target) {
            WallpaperTarget.LOCK -> state.lockImageGridMode
            else -> state.homeImageGridMode
        }

    private fun imageGridSizeFor(target: WallpaperTarget, state: WallpaperUiState): Int =
        when (target) {
            WallpaperTarget.LOCK -> state.lockImageGridSize
            else -> state.homeImageGridSize
        }

    private fun imageGridCellsFor(target: WallpaperTarget, state: WallpaperUiState): List<String> =
        when (target) {
            WallpaperTarget.LOCK -> state.lockImageGridCellUris
            else -> state.homeImageGridCellUris
        }

    private fun videoGridModeFor(target: WallpaperTarget, state: WallpaperUiState): String =
        when (target) {
            WallpaperTarget.LOCK -> state.lockVideoGridMode
            else -> state.homeVideoGridMode
        }

    private fun videoGridSizeFor(target: WallpaperTarget, state: WallpaperUiState): Int =
        when (target) {
            WallpaperTarget.LOCK -> state.lockVideoGridSize
            else -> state.homeVideoGridSize
        }

    private fun videoGridCellsFor(target: WallpaperTarget, state: WallpaperUiState): List<String> =
        when (target) {
            WallpaperTarget.LOCK -> state.lockVideoGridCellUris
            else -> state.homeVideoGridCellUris
        }

    private suspend fun applyImageGridFromPicker(preferManual: Boolean, fromRandom: Boolean) {
        _state.update { it.copy(isLoading = true, errorMessage = null) }
        try {
            val target = _state.value.target
            if (isPresetDrivingUi()) {
                _state.update {
                    it.copy(isLoading = false, errorMessage = "预设方案已启用，请先关闭预设再手动指定")
                }
                return
            }
            // When higher scheme drives folders, let applier resolve via scheme (ignore browse).
            val folderHint = if (scheduleManager.isEnabled()) {
                null
            } else {
                _state.value.selectedFolderUri
            }
            val manual = if (preferManual) {
                when (target) {
                    WallpaperTarget.LOCK -> _state.value.lockImageGridCellUris
                    WallpaperTarget.HOME -> _state.value.homeImageGridCellUris
                    WallpaperTarget.BOTH -> _state.value.homeImageGridCellUris
                }
            } else null
            val ok = imageGridApplier.tryApplyFromPicker(
                target = target,
                preferManual = preferManual,
                manualUris = manual,
                folderUriHint = folderHint
            )
            if (!ok) {
                _state.update {
                    it.copy(isLoading = false, errorMessage = "宫格应用失败：请确认文件夹有图片")
                }
                return
            }
            // Remember browse folder as 指定仓 when not driven by higher scheme.
            if (!isPresetDrivingUi() && !scheduleManager.isEnabled() && !folderHint.isNullOrBlank()) {
                val screens = when (target) {
                    WallpaperTarget.BOTH -> listOf(WallpaperTarget.HOME, WallpaperTarget.LOCK)
                    WallpaperTarget.LOCK -> listOf(WallpaperTarget.LOCK)
                    else -> listOf(WallpaperTarget.HOME)
                }
                for (screen in screens) {
                    prefs.setActiveFolder(screen, FolderType.IMAGE, folderHint)
                }
            }
            finishApplyUi(target, fromRandom, grid = true)
        } catch (e: Exception) {
            _state.update {
                it.copy(isLoading = false, errorMessage = e.message ?: "宫格应用失败")
            }
        }
    }

    private suspend fun applyVideoGridFromPicker(preferManual: Boolean, fromRandom: Boolean) {
        _state.update { it.copy(isLoading = true, errorMessage = null) }
        try {
            val target = _state.value.target
            if (isPresetDrivingUi()) {
                _state.update {
                    it.copy(isLoading = false, errorMessage = "预设方案已启用，请先关闭预设再手动指定")
                }
                return
            }
            val folderHint = if (scheduleManager.isEnabled()) {
                null
            } else {
                _state.value.selectedFolderUri
            }
            val manual = if (preferManual) {
                when (target) {
                    WallpaperTarget.LOCK -> _state.value.lockVideoGridCellUris
                    WallpaperTarget.HOME -> _state.value.homeVideoGridCellUris
                    WallpaperTarget.BOTH -> _state.value.homeVideoGridCellUris
                }
            } else null
            val ok = videoGridApplier.tryApplyFromPicker(
                target = target,
                preferManual = preferManual,
                manualUris = manual,
                folderUriHint = folderHint
            )
            if (!ok) {
                _state.update {
                    it.copy(isLoading = false, errorMessage = "视频宫格应用失败：请确认文件夹有视频")
                }
                return
            }
            if (!isPresetDrivingUi() && !scheduleManager.isEnabled() && !folderHint.isNullOrBlank()) {
                val screens = when (target) {
                    WallpaperTarget.BOTH -> listOf(WallpaperTarget.HOME, WallpaperTarget.LOCK)
                    WallpaperTarget.LOCK -> listOf(WallpaperTarget.LOCK)
                    else -> listOf(WallpaperTarget.HOME)
                }
                for (screen in screens) {
                    prefs.setActiveFolder(screen, FolderType.VIDEO, folderHint)
                }
            }
            finishApplyUi(target, fromRandom, grid = false, videoGrid = true)
        } catch (e: Exception) {
            _state.update {
                it.copy(isLoading = false, errorMessage = e.message ?: "视频宫格应用失败")
            }
        }
    }

    private suspend fun finishApplyUi(
        target: WallpaperTarget,
        fromRandom: Boolean,
        grid: Boolean,
        videoGrid: Boolean = false
    ) {
        val homeNeeded = (target == WallpaperTarget.HOME || target == WallpaperTarget.BOTH)
            && !wallpaperRepository.isHomeServiceActive()
        val lockNeeded = (target == WallpaperTarget.LOCK || target == WallpaperTarget.BOTH)
            && !wallpaperRepository.isLockServiceActive()
        val success = when {
            videoGrid && fromRandom -> "已随机应用视频宫格"
            videoGrid -> "已应用视频宫格"
            grid && fromRandom -> "已随机应用图片宫格"
            grid -> "已应用图片宫格"
            fromRandom -> "已随机设为壁纸"
            else -> "Wallpaper set!"
        }
        when {
            homeNeeded -> _state.update {
                it.copy(
                    isLoading = false,
                    promptActivateServiceClass = "com.klvw.wallpaper.service.KLVWallpaperService",
                    pendingPromptLock = lockNeeded
                )
            }
            lockNeeded -> _state.update {
                it.copy(
                    isLoading = false,
                    promptActivateServiceClass = "com.klvw.wallpaper.service.KLVWallpaperServiceLock",
                    pendingPromptLock = false
                )
            }
            else -> _state.update {
                it.copy(isLoading = false, successMessage = success, errorMessage = null)
            }
        }
    }

    private suspend fun applyWallpaperItem(item: WallpaperItem, fromRandom: Boolean) {
        _state.update { it.copy(isLoading = true, errorMessage = null) }
        try {
            val target = _state.value.target
            if (isPresetDrivingUi()) {
                _state.update {
                    it.copy(isLoading = false, errorMessage = "预设方案已启用，请先关闭预设再手动指定")
                }
                return
            }
            if (scheduleManager.isEnabled()) {
                val screens = when (target) {
                    WallpaperTarget.BOTH -> listOf(WallpaperTarget.HOME, WallpaperTarget.LOCK)
                    WallpaperTarget.LOCK -> listOf(WallpaperTarget.LOCK)
                    else -> listOf(WallpaperTarget.HOME)
                }
                for (screen in screens) {
                    val rule = scheduleManager.currentRule(screen)
                    if (rule == null || item.type != rule.media || item.folderUri != rule.folderUri) {
                        _state.update {
                            it.copy(isLoading = false, errorMessage = "时段方案已启用，请从当前时段文件夹选择")
                        }
                        return
                    }
                }
            }
            // Single / video apply only. Grid applies go through [applyImageGridFromPicker].
            wallpaperRepository.setWallpaper(item.copy(gridCellUris = emptyList(), gridSize = 0), target)
            // Only an actual set updates 指定仓 — browsing/refresh must not.
            if (!isPresetDrivingUi() && !scheduleManager.isEnabled()) {
                rememberActiveFolderFromItem(item, target)
            }

            val homeNeeded = (target == WallpaperTarget.HOME || target == WallpaperTarget.BOTH)
                && !wallpaperRepository.isHomeServiceActive()
            val lockNeeded = (target == WallpaperTarget.LOCK || target == WallpaperTarget.BOTH)
                && !wallpaperRepository.isLockServiceActive()

            when {
                homeNeeded -> _state.update {
                    it.copy(
                        isLoading = false,
                        promptActivateServiceClass = "com.klvw.wallpaper.service.KLVWallpaperService",
                        pendingPromptLock = lockNeeded
                    )
                }
                lockNeeded -> _state.update {
                    it.copy(
                        isLoading = false,
                        promptActivateServiceClass = "com.klvw.wallpaper.service.KLVWallpaperServiceLock",
                        pendingPromptLock = false
                    )
                }
                else -> _state.update {
                    it.copy(
                        isLoading = false,
                        successMessage = if (fromRandom) "已随机设为壁纸" else "Wallpaper set!",
                        selectedItem = item
                    )
                }
            }
        } catch (e: Exception) {
            _state.update { it.copy(isLoading = false, errorMessage = e.message ?: "Failed to set wallpaper") }
        }
    }

    fun dismissLiveWallpaperPrompt() {
        viewModelScope.launch {
            val needsLock = _state.value.pendingPromptLock
            _state.update { it.copy(promptActivateServiceClass = null, pendingPromptLock = false) }
            if (needsLock && !wallpaperRepository.isLockServiceActive()) {
                _state.update { it.copy(promptActivateServiceClass = "com.klvw.wallpaper.service.KLVWallpaperServiceLock") }
            } else if (!needsLock) {
                _state.update { it.copy(successMessage = "Wallpaper set!") }
            }
        }
    }

    fun addFolder(uri: Uri, type: FolderType) {
        viewModelScope.launch {
            folderRepository.addFolder(uri, type)
            // combine collector handles loadPreviewItems when folders change
        }
    }

    fun removeFolder(folder: FolderEntity) {
        viewModelScope.launch { folderRepository.removeFolder(folder) }
    }

    fun setFolderPrivacyMark(folder: FolderEntity, marked: Boolean) {
        viewModelScope.launch {
            folderRepository.setFolderPrivacyMark(folder, marked)
            // If hide-mode is on and we just marked the current picker folder, leave it.
            if (marked && _state.value.folderHideMode &&
                _state.value.selectedFolderUri == folder.uri
            ) {
                clearPickerIfSelected(folder)
            }
        }
    }

    fun setFolderHideMode(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setFolderHideMode(enabled)
            if (enabled) prefs.setShowHiddenFolders(false)
            requestTileListening(context, FolderHideTileService::class.java)
            if (enabled) {
                val sel = _state.value.selectedFolderUri
                val marked = _state.value.markedFolders.find { it.uri == sel }
                if (marked != null) clearPickerIfSelected(marked)
            }
        }
    }

    fun setShowHiddenFolders(show: Boolean) {
        viewModelScope.launch { prefs.setShowHiddenFolders(show) }
    }

    private suspend fun clearPickerIfSelected(folder: FolderEntity) {
        if (_state.value.selectedFolderUri != folder.uri) return
        if (folder.type == FolderType.STATIC) return
        val target = screenTarget()
        val tab = if (folder.type == FolderType.VIDEO) MediaTab.VIDEO else MediaTab.IMAGE
        // Hidden / unmarked current folder → 「全部文件夹」, do not force first row.
        putSaved(target, tab, null)
        prefs.setActiveFolder(target, folder.type, null)
        _state.update {
            it.copy(
                selectedFolderUri = null,
                previewItems = emptyList(),
                isLoadingPreview = true
            )
        }
        loadPreviewItems(clearFirst = true)
    }

    fun addStaticImage(uri: Uri, displayName: String) {
        viewModelScope.launch { staticImageRepository.add(uri, displayName) }
    }

    fun removeStaticImage(uri: Uri) {
        viewModelScope.launch { staticImageRepository.remove(uri) }
    }

    /**
     * Gate before delete confirm:
     * - last file in folder/path → [DeleteSourcePrep.Blocked]
     * - currently applied on home/lock → [DeleteSourcePrep.NeedSwitchFirst]
     * - otherwise → [DeleteSourcePrep.ReadyToConfirm]
     */
    fun prepareDeleteSource(item: WallpaperItem, onResult: (DeleteSourcePrep) -> Unit) {
        viewModelScope.launch {
            if (!folderRepository.canWriteSource(item)) {
                onResult(DeleteSourcePrep.NeedWritePermission(item))
                return@launch
            }
            val peers = peerItemsForDelete(item)
            if (peers.size <= 1) {
                onResult(
                    DeleteSourcePrep.Blocked("至少需要一个文件，请先切换到其他资源后再删除。")
                )
                return@launch
            }
            if (isSourceCurrentlyApplied(item)) {
                onResult(DeleteSourcePrep.NeedSwitchFirst(item))
            } else {
                onResult(DeleteSourcePrep.ReadyToConfirm(item))
            }
        }
    }

    /**
     * After user re-picks the folder via OpenDocumentTree (write grant).
     * Same folder → presets/schedules keep working; URI string may be remapped if the system returned a new tree URI.
     * [onDone] receives a possibly remapped [WallpaperItem] to continue delete with.
     */
    fun onFolderWriteReauthorized(
        item: WallpaperItem,
        grantedTree: Uri,
        onDone: (ok: Boolean, error: String?, remapped: WallpaperItem?) -> Unit
    ) {
        viewModelScope.launch {
            PermissionUtils.persistFolderPermission(context, grantedTree)
            if (!PermissionUtils.hasPersistedWrite(context, grantedTree)) {
                onDone(false, "未获得写入权限，请在系统弹窗中允许访问该文件夹", null)
                return@launch
            }
            val oldFolder = item.folderUri
            if (oldFolder.isBlank()) {
                PermissionUtils.persistDocumentPermission(context, item.uri)
                val ok = folderRepository.canWriteSource(item) ||
                    PermissionUtils.hasPersistedWrite(context, grantedTree)
                onDone(ok, if (ok) null else "授权后仍无法写入", item)
                return@launch
            }
            val oldUri = Uri.parse(oldFolder)
            val sameFolder = oldFolder == grantedTree.toString() ||
                sameTreeDocument(oldUri, grantedTree)
            if (!sameFolder) {
                onDone(false, "请选择原来的那个文件夹（只需重新授权，不必重配预设/时段）", null)
                return@launch
            }
            val newStr = grantedTree.toString()
            val remapped = if (oldFolder != newStr) {
                folderRepository.remapFolderUri(oldFolder, newStr)
                prefs.remapFolderUriReferences(oldFolder, newStr)
                wallpaperHistoryStore.remapFolderUri(oldFolder, newStr)
                folderRepository.invalidateItemsCache()
                item.copy(
                    folderUri = newStr,
                    uri = rebuildTreeDocumentUri(item.uri, grantedTree)
                        ?: Uri.parse(item.uri.toString().replace(oldFolder, newStr))
                )
            } else {
                item
            }
            onDone(true, null, remapped)
        }
    }

    private fun sameTreeDocument(a: Uri, b: Uri): Boolean {
        return try {
            DocumentsContract.getTreeDocumentId(a) == DocumentsContract.getTreeDocumentId(b)
        } catch (_: Exception) {
            false
        }
    }

    private fun rebuildTreeDocumentUri(fileUri: Uri, newTree: Uri): Uri? {
        return try {
            val docId = DocumentsContract.getDocumentId(fileUri)
            DocumentsContract.buildDocumentUriUsingTree(newTree, docId)
        } catch (_: Exception) {
            null
        }
    }

    /** Rotate home/lock off [item], then caller may show the normal delete confirm. */
    fun switchAwayFromSource(item: WallpaperItem, onDone: (ok: Boolean, error: String?) -> Unit) {
        viewModelScope.launch {
            val uriStr = item.uri.toString()
            val homeUri = prefs.homeWallpaperUri.first()
            val lockUri = prefs.lockWallpaperUri.first()
            val screens = buildList {
                if (homeUri == uriStr) add(WallpaperTarget.HOME)
                if (lockUri == uriStr) add(WallpaperTarget.LOCK)
            }
            if (screens.isEmpty()) {
                onDone(true, null)
                return@launch
            }
            for (screen in screens) {
                val next = pickReplacementForDelete(item) ?: run {
                    onDone(false, "没有可切换的其他资源")
                    return@launch
                }
                try {
                    wallpaperRepository.setWallpaper(next, screen)
                } catch (e: Exception) {
                    onDone(false, e.message ?: "切换资源失败")
                    return@launch
                }
            }
            // Keep UI "使用中" badge in sync without waiting for prefs Flow.
            _state.update {
                it.copy(
                    homeAppliedUri = prefs.homeWallpaperUri.first(),
                    lockAppliedUri = prefs.lockWallpaperUri.first(),
                    homeIsVideo = prefs.homeIsVideo.first(),
                    lockIsVideo = prefs.lockIsVideo.first()
                )
            }
            onDone(true, null)
        }
    }

    private suspend fun isSourceCurrentlyApplied(item: WallpaperItem): Boolean {
        val uriStr = item.uri.toString()
        return prefs.homeWallpaperUri.first() == uriStr ||
            prefs.lockWallpaperUri.first() == uriStr
    }

    private suspend fun peerItemsForDelete(item: WallpaperItem): List<WallpaperItem> {
        return when (item.type) {
            FolderType.STATIC -> _state.value.staticImages
            FolderType.IMAGE, FolderType.VIDEO -> {
                val folder = item.folderUri
                if (folder.isNotBlank()) {
                    folderRepository.getItemsFromFolder(folder, item.type)
                } else {
                    _state.value.previewItems.filter { it.type == item.type }
                }
            }
        }
    }

    private suspend fun pickReplacementForDelete(item: WallpaperItem): WallpaperItem? {
        val peers = peerItemsForDelete(item).filter { it.uri != item.uri }
        if (peers.isEmpty()) return null
        val folder = item.folderUri
        return if (folder.isNotBlank() && item.type != FolderType.STATIC) {
            shuffleHistoryManager.pickNext(peers, folder, item.type) ?: peers.random()
        } else {
            peers.random()
        }
    }

    /**
     * Deletes the on-disk / SAF source file, related caches, then refreshes the picker grid.
     * [onDone] receives (ok, message) so callers outside the wallpaper tab can show feedback.
     */
    fun deleteSourceFile(item: WallpaperItem, onDone: (Boolean, String?) -> Unit = { _, _ -> }) {
        viewModelScope.launch {
            // Re-check guards so callers cannot bypass UI.
            if (!folderRepository.canWriteSource(item)) {
                val msg = "无写入权限。请重新点选原文件夹授权后再删（预设/时段不用重配）。"
                _state.update { it.copy(errorMessage = msg) }
                onDone(false, msg)
                return@launch
            }
            val peers = peerItemsForDelete(item)
            if (peers.size <= 1) {
                val msg = "至少需要一个文件，请先切换到其他资源后再删除。"
                _state.update { it.copy(errorMessage = msg) }
                onDone(false, msg)
                return@launch
            }
            if (isSourceCurrentlyApplied(item)) {
                val msg = "请先切换资源"
                _state.update { it.copy(errorMessage = msg) }
                onDone(false, msg)
                return@launch
            }
            when (val result = folderRepository.deleteSourceFile(item)) {
                is SourceDeleteResult.Ok -> {
                    val uriKey = item.uri.toString()
                    VideoPlaybackPositions.clear(uriKey)
                    shuffleHistoryManager.forgetUri(uriKey)
                    wallpaperHistoryStore.removeByFileUri(uriKey)
                    mediaDisplayOverrideStore.remove(uriKey)
                    if (item.type == FolderType.STATIC) {
                        staticImageRepository.remove(item.uri)
                    }
                    runCatching {
                        val loader = SingletonImageLoader.get(context)
                        val cacheKey = "${item.uri}_${item.lastModified}"
                        loader.memoryCache?.remove(MemoryCache.Key(cacheKey))
                        loader.diskCache?.remove(cacheKey)
                    }
                    _state.update { s ->
                        s.copy(
                            selectedItem = if (s.selectedItem?.uri == item.uri) null else s.selectedItem,
                            previewItems = s.previewItems.filterNot { it.uri == item.uri }
                        )
                    }
                    loadPreviewItems(clearFirst = false, forceRefresh = true)
                    val msg = "源文件已删除"
                    _state.update { it.copy(successMessage = msg) }
                    onDone(true, msg)
                }
                is SourceDeleteResult.Err -> {
                    _state.update { it.copy(errorMessage = result.reason) }
                    onDone(false, result.reason)
                }
            }
        }
    }

    fun clearMessage() {
        _state.update { it.copy(successMessage = null, errorMessage = null) }
    }

    // ── Daily schedule ──────────────────────────────────────────────

    val scheduleGroupsJson: StateFlow<String> = prefs.scheduleGroupsJson
        .stateIn(viewModelScope, SharingStarted.Eagerly, "[]")
    val scheduleActiveGroupId: StateFlow<String?> = prefs.scheduleActiveGroupId
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val scheduleEnabledFlow: StateFlow<Boolean> = prefs.scheduleEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setScheduleEnabled(enabled: Boolean, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            val err = scheduleManager.setEnabled(enabled)
            requestTileListening(context, ScheduleTileService::class.java)
            onResult(err)
        }
    }

    fun setScheduleActiveGroup(id: String?, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            onResult(scheduleManager.setActiveGroupId(id))
        }
    }

    fun saveScheduleGroups(
        groups: List<com.klvw.wallpaper.data.model.ScheduleGroup>,
        onResult: (String?) -> Unit
    ) {
        viewModelScope.launch {
            onResult(scheduleManager.saveGroups(groups))
        }
    }

    // ── Scene preset (up to 3 mutually exclusive slots) ─────────────

    fun setPresetHome(slot: Int, uri: String?, isVideo: Boolean, source: String? = null) {
        viewModelScope.launch { prefs.setPresetHome(slot, uri, isVideo, source) }
    }

    fun setPresetLock(slot: Int, uri: String?, isVideo: Boolean, source: String? = null) {
        viewModelScope.launch { prefs.setPresetLock(slot, uri, isVideo, source) }
    }

    fun setPresetHomeMedia(slot: Int, isVideo: Boolean) {
        viewModelScope.launch {
            val cfg = prefs.getPresetSlot(slot)
            prefs.setPresetHome(slot, null, isVideo, cfg.homeSource)
        }
    }

    fun setPresetLockMedia(slot: Int, isVideo: Boolean) {
        viewModelScope.launch {
            val cfg = prefs.getPresetSlot(slot)
            prefs.setPresetLock(slot, null, isVideo, cfg.lockSource)
        }
    }

    fun setPresetHomeSource(slot: Int, source: String) {
        viewModelScope.launch { prefs.setPresetHomeSource(slot, source) }
    }

    fun setPresetLockSource(slot: Int, source: String) {
        viewModelScope.launch { prefs.setPresetLockSource(slot, source) }
    }

    /** null = follow global grid; true = force on; false = force off. */
    fun setPresetHomeGridEnabled(slot: Int, enabled: Boolean?) {
        viewModelScope.launch {
            prefs.setPresetHomeGridEnabled(slot, enabled)
            // Active preset: re-apply so grid on/off takes effect immediately.
            reapplyPresetIfActive(slot)
        }
    }

    fun setPresetLockGridEnabled(slot: Int, enabled: Boolean?) {
        viewModelScope.launch {
            prefs.setPresetLockGridEnabled(slot, enabled)
            reapplyPresetIfActive(slot)
        }
    }

    private suspend fun reapplyPresetIfActive(slot: Int) {
        val id = com.klvw.wallpaper.preset.PresetSlotConfig.normalizeSlot(slot)
        if (!prefs.presetEnabled.first()) return
        if (prefs.presetActiveSlot.first() != id) return
        presetManager.enable(id)
    }

    fun enablePreset(slot: Int, onResult: (String?) -> Unit = {}) {
        viewModelScope.launch {
            val err = presetManager.enable(slot)
            refreshPresetTiles()
            onResult(err)
        }
    }

    fun disablePreset(onResult: (String?) -> Unit = {}) {
        viewModelScope.launch {
            val err = presetManager.disable()
            refreshPresetTiles()
            onResult(err)
        }
    }

    fun setUseVulkan(enabled: Boolean) {
        viewModelScope.launch { prefs.setUseVulkan(enabled) }
    }

    fun setWallpaperScaleMode(value: String) {
        viewModelScope.launch { prefs.setWallpaperScaleMode(value) }
    }

    /**
     * Per-file scale override. Pass null / blank to clear and follow global again.
     * Values: fill | fit | stretch.
     */
    fun setItemScaleMode(fileUri: String, scaleMode: String?) {
        if (fileUri.isBlank()) return
        viewModelScope.launch {
            mediaDisplayOverrideStore.setScaleMode(fileUri, scaleMode)
        }
    }

    /**
     * Per-file rotate override. Pass null / blank to follow global auto-rotate.
     * Values: off | 90 | 180 | 270 (clockwise degrees).
     */
    fun setItemRotateMode(fileUri: String, rotateMode: String?) {
        if (fileUri.isBlank()) return
        viewModelScope.launch {
            mediaDisplayOverrideStore.setRotateMode(fileUri, rotateMode)
        }
    }

    /** Per-file video play-once. null = follow global. */
    fun setItemPlayOnce(fileUri: String, playOnce: Boolean?) {
        if (fileUri.isBlank()) return
        viewModelScope.launch {
            mediaDisplayOverrideStore.setPlayOnce(fileUri, playOnce)
        }
    }

    fun setRotateMismatchEnabled(enabled: Boolean) {
        viewModelScope.launch { prefs.setRotateMismatchEnabled(enabled) }
    }

    fun setRotateMismatchCw(clockwise: Boolean) {
        viewModelScope.launch { prefs.setRotateMismatchCw(clockwise) }
    }

    fun setVideoSharpnessMode(value: String) {
        viewModelScope.launch { prefs.setVideoSharpnessMode(value) }
    }

    fun setVideoGridStaggerMs(ms: Long) {
        viewModelScope.launch { prefs.setVideoGridStaggerMs(ms) }
    }

    fun clearSharpnessLogs() {
        sharpnessLogStore.clear()
    }

    fun setDoubleTapEnabled(enabled: Boolean) {
        viewModelScope.launch { prefs.setDoubleTapEnabled(enabled) }
    }

    fun setVideoPlayOnceEnabled(enabled: Boolean) {
        viewModelScope.launch { prefs.setVideoPlayOnceEnabled(enabled) }
    }

    fun setForceIconColor(value: String) {
        viewModelScope.launch { prefs.setForceIconColor(value) }
    }

    fun setTileRandomImageTarget(v: String) { viewModelScope.launch { prefs.setTileRandomImageTarget(v) } }
    fun setTileRandomVideoTarget(v: String) { viewModelScope.launch { prefs.setTileRandomVideoTarget(v) } }
    fun setTileRestoreTarget(v: String) { viewModelScope.launch { prefs.setTileRestoreTarget(v) } }
    fun setTileStaticImage(uri: String?, name: String) { viewModelScope.launch { prefs.setTileStaticImage(uri, name) } }
    fun setTileStaticImageTarget(v: String) { viewModelScope.launch { prefs.setTileStaticImageTarget(v) } }

    fun setDefaultFolder(target: String, mediaType: String, uri: String?) {
        viewModelScope.launch { prefs.setDefaultFolderUri(target, mediaType, uri) }
    }

    fun getAvailableAerFolders(relPath: String? = null): List<AerFolder> = folderRepository.getAerFolders(relPath)

    fun addAerFolder(aerFolder: AerFolder, type: FolderType) {
        viewModelScope.launch { folderRepository.addAerFolder(aerFolder, type) }
    }

    /** Manual rescan of the current folder(s); use after the user added files on disk. */
    fun refreshPreviewList() {
        val tab = _state.value.mediaTab
        if (tab == MediaTab.STATIC) return
        if (_state.value.isLoadingPreview) return
        loadPreviewItems(clearFirst = true, forceRefresh = true)
    }

    private fun loadPreviewItems(clearFirst: Boolean = false, forceRefresh: Boolean = false) {
        val gen = previewLoadGeneration.incrementAndGet()
        viewModelScope.launch(Dispatchers.IO) {
            if (clearFirst) {
                _state.update { it.copy(isLoadingPreview = true, previewItems = emptyList()) }
            }
            val s = _state.value
            val tab = s.mediaTab
            val selUri = s.selectedFolderUri
            val items = when (tab) {
                MediaTab.STATIC -> s.staticImages
                MediaTab.IMAGE -> when {
                    selUri == null ->
                        s.imageFolders.flatMap {
                            folderRepository.getItemsFromFolder(it.uri, FolderType.IMAGE, forceRefresh)
                        }
                    else ->
                        s.imageFolders.find { it.uri == selUri }
                            ?.let {
                                folderRepository.getItemsFromFolder(it.uri, FolderType.IMAGE, forceRefresh)
                            }
                            ?: emptyList()
                }
                MediaTab.VIDEO -> when {
                    selUri == null ->
                        s.videoFolders.flatMap {
                            folderRepository.getItemsFromFolder(it.uri, FolderType.VIDEO, forceRefresh)
                        }
                    else ->
                        s.videoFolders.find { it.uri == selUri }
                            ?.let {
                                folderRepository.getItemsFromFolder(it.uri, FolderType.VIDEO, forceRefresh)
                            }
                            ?: emptyList()
                }
            }
            if (gen != previewLoadGeneration.get()) return@launch
            // Tab/folder may have changed while scanning — only apply matching results.
            val latest = _state.value
            if (latest.mediaTab != tab || latest.selectedFolderUri != selUri) return@launch
            _state.update { it.copy(previewItems = items, isLoadingPreview = false) }
        }
    }
}
