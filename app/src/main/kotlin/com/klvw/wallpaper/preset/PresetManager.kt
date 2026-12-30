package com.klvw.wallpaper.preset

import android.net.Uri
import com.klvw.wallpaper.data.model.FolderType
import com.klvw.wallpaper.data.model.WallpaperItem
import com.klvw.wallpaper.data.model.WallpaperTarget
import com.klvw.wallpaper.data.prefs.SettingsPreferences
import com.klvw.wallpaper.data.prefs.ShuffleHistoryManager
import com.klvw.wallpaper.data.repository.FolderRepository
import com.klvw.wallpaper.data.repository.ImageGridApplier
import com.klvw.wallpaper.data.repository.VideoGridApplier
import com.klvw.wallpaper.data.repository.WallpaperRepository
import dagger.Lazy
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import org.json.JSONObject

/**
 * Highest-priority scene presets: up to [PresetSlotConfig.SLOT_COUNT] slots, mutually exclusive.
 * When any slot is active, schedule auto-apply is suspended; timers / double-tap / scale still work.
 * Folder source also feeds [resolveFolderUri] for timers while preset is on.
 *
 * Grid appliers are [Lazy] to break Hilt cycle:
 * PresetManager → GridApplier → ScheduleManager → SchemeResolver → PresetManager.
 */
@Singleton
class PresetManager @Inject constructor(
    private val prefs: SettingsPreferences,
    private val wallpaperRepository: WallpaperRepository,
    private val folderRepository: FolderRepository,
    private val shuffleHistoryManager: ShuffleHistoryManager,
    private val imageGridApplier: Lazy<ImageGridApplier>,
    private val videoGridApplier: Lazy<VideoGridApplier>
) {
    suspend fun isActive(): Boolean = prefs.presetEnabled.first()

    suspend fun activeSlot(): Int =
        if (isActive()) PresetSlotConfig.normalizeSlot(prefs.presetActiveSlot.first()) else 0

    /**
     * Enable [slot] (1..3). Switching from another slot keeps history and only re-applies.
     * Returns error toast text, or null on success.
     */
    suspend fun enable(slot: Int): String? {
        val id = PresetSlotConfig.normalizeSlot(slot)
        validateConfigured(id)?.let { return it }
        val wasActive = isActive()
        if (!wasActive) {
            prefs.setPresetHistoryJson(captureHistory().toString())
        }
        prefs.setPresetActive(id)
        applyPresetWallpapers(id)?.let { return it }
        return null
    }

    /** Enable currently selected / last active slot (defaults to 1). */
    suspend fun enable(): String? {
        val slot = PresetSlotConfig.normalizeSlot(prefs.presetActiveSlot.first())
        return enable(slot)
    }

    /**
     * Disable preset and restore history. Returns error toast text, or null.
     */
    suspend fun disable(): String? {
        if (!isActive()) return null
        val history = prefs.presetHistoryJson.first()?.let { parseHistory(it) }
        prefs.setPresetEnabled(false)
        prefs.setPresetHistoryJson(null)
        if (history != null) {
            prefs.setScheduleActiveGroupId(history.scheduleActiveGroupId)
            prefs.setScheduleEnabled(history.scheduleEnabled)
            // Always restore wallpaper URIs so lock does not keep the preset pick.
            // (Previously skipped when schedule was on → lock stayed on preset folder media.)
            if (!history.homeUri.isNullOrBlank()) {
                prefs.setHomeWallpaper(history.homeUri, history.homeIsVideo)
            }
            if (!history.lockUri.isNullOrBlank()) {
                prefs.setLockWallpaper(history.lockUri, history.lockIsVideo)
            } else {
                // No explicit lock before preset — clear so engine falls back to home.
                prefs.clearLockWallpaper()
            }
        }
        return null
    }

    /**
     * Toggle [slot]: if that slot is already active → disable; otherwise enable that slot
     * (switching off any other active slot without restoring history).
     */
    suspend fun toggle(slot: Int): String? {
        val id = PresetSlotConfig.normalizeSlot(slot)
        return if (isActive() && activeSlot() == id) disable() else enable(id)
    }

    /** Toggle the currently active slot, or slot 1 if none active. */
    suspend fun toggle(): String? {
        val slot = if (isActive()) activeSlot() else 1
        return toggle(slot.coerceIn(PresetSlotConfig.SLOT_IDS))
    }

    /**
     * While preset is active and that screen uses a folder source with matching media,
     * return the preset folder for timers / double-tap.
     */
    suspend fun resolveFolderUri(target: WallpaperTarget, type: FolderType): String? {
        if (!isActive()) return null
        if (target != WallpaperTarget.HOME && target != WallpaperTarget.LOCK) return null
        val cfg = prefs.getPresetSlot(activeSlot())
        val isVideo = type == FolderType.VIDEO
        val (source, uri, configuredVideo) = when (target) {
            WallpaperTarget.HOME -> Triple(cfg.homeSource, cfg.homeUri, cfg.homeIsVideo)
            WallpaperTarget.LOCK -> Triple(cfg.lockSource, cfg.lockUri, cfg.lockIsVideo)
            else -> return null
        }
        if (source != "folder") return null
        if (configuredVideo != isVideo) return null
        return uri?.takeIf { it.isNotBlank() }
    }

    private suspend fun validateConfigured(slot: Int): String? {
        val cfg = prefs.getPresetSlot(slot)
        if (cfg.homeUri.isNullOrBlank()) {
            return if (cfg.homeSource == "folder") {
                "请先配置预设${slot}桌面文件夹"
            } else {
                "请先配置预设${slot}桌面文件"
            }
        }
        if (cfg.lockUri.isNullOrBlank()) {
            return if (cfg.lockSource == "folder") {
                "请先配置预设${slot}锁屏文件夹"
            } else {
                "请先配置预设${slot}锁屏文件"
            }
        }
        return null
    }

    private suspend fun applyPresetWallpapers(slot: Int): String? {
        val cfg = prefs.getPresetSlot(slot)
        applySide(
            WallpaperTarget.HOME,
            cfg.homeIsVideo,
            cfg.homeSource,
            cfg.homeUri,
            slot
        )?.let { return it }
        applySide(
            WallpaperTarget.LOCK,
            cfg.lockIsVideo,
            cfg.lockSource,
            cfg.lockUri,
            slot
        )?.let { return it }
        return null
    }

    private suspend fun applySide(
        target: WallpaperTarget,
        isVideo: Boolean,
        source: String,
        uri: String?,
        slot: Int
    ): String? {
        if (uri.isNullOrBlank()) return "预设${slot}路径无效"
        val type = if (isVideo) FolderType.VIDEO else FolderType.IMAGE
        val label = if (target == WallpaperTarget.LOCK) "锁屏" else "桌面"
        if (source == "folder") {
            // Preset already active — appliers honor per-slot grid override over global.
            val gridOk = if (isVideo) {
                val applier = videoGridApplier.get()
                applier.isEnabled(target) &&
                    applier.tryApplyFromPicker(
                        target = target,
                        preferManual = false,
                        folderUriHint = uri
                    )
            } else {
                val applier = imageGridApplier.get()
                applier.isEnabled(target) &&
                    applier.tryApplyFromPicker(
                        target = target,
                        preferManual = false,
                        folderUriHint = uri
                    )
            }
            if (gridOk) return null
            val items = folderRepository.getItemsFromFolder(uri, type)
            val item = shuffleHistoryManager.pickNext(items, uri, type)
                ?: return "预设${slot}${label}文件夹为空"
            wallpaperRepository.setWallpaper(item, target)
        } else {
            wallpaperRepository.setWallpaper(
                WallpaperItem(Uri.parse(uri), type, "preset${slot}_$label", ""),
                target
            )
        }
        return null
    }

    private suspend fun captureHistory(): JSONObject = JSONObject().apply {
        put("scheduleEnabled", prefs.scheduleEnabled.first())
        put("scheduleActiveGroupId", prefs.scheduleActiveGroupId.first() ?: JSONObject.NULL)
        put("homeUri", prefs.homeWallpaperUri.first() ?: JSONObject.NULL)
        put("homeIsVideo", prefs.homeIsVideo.first())
        put("lockUri", prefs.lockWallpaperUri.first() ?: JSONObject.NULL)
        put("lockIsVideo", prefs.lockIsVideo.first())
    }

    private fun parseHistory(json: String): History? = try {
        val o = JSONObject(json)
        fun strOrNull(key: String): String? =
            if (o.isNull(key)) null
            else o.optString(key).takeIf { it.isNotBlank() && it != "null" }
        History(
            scheduleEnabled = o.optBoolean("scheduleEnabled", false),
            scheduleActiveGroupId = strOrNull("scheduleActiveGroupId"),
            homeUri = strOrNull("homeUri"),
            homeIsVideo = o.optBoolean("homeIsVideo", false),
            lockUri = strOrNull("lockUri"),
            lockIsVideo = o.optBoolean("lockIsVideo", false)
        )
    } catch (_: Exception) {
        null
    }

    private data class History(
        val scheduleEnabled: Boolean,
        val scheduleActiveGroupId: String?,
        val homeUri: String?,
        val homeIsVideo: Boolean,
        val lockUri: String?,
        val lockIsVideo: Boolean
    )
}
