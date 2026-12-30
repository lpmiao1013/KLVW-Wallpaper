package com.klvw.wallpaper.tile

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.klvw.wallpaper.data.model.FolderType
import com.klvw.wallpaper.data.model.VideoMinPlayHold
import com.klvw.wallpaper.data.model.WallpaperTarget
import com.klvw.wallpaper.data.prefs.SettingsPreferences
import com.klvw.wallpaper.data.prefs.ShuffleHistoryManager
import com.klvw.wallpaper.data.repository.FolderRepository
import com.klvw.wallpaper.data.repository.WallpaperRepository
import com.klvw.wallpaper.schedule.ScheduleManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class TimerActionReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ActionEntryPoint {
        fun timerManager(): WallpaperTimerManager
        fun prefs(): SettingsPreferences
        fun folderRepository(): FolderRepository
        fun wallpaperRepository(): WallpaperRepository
        fun shuffleHistoryManager(): ShuffleHistoryManager
        fun scheduleManager(): ScheduleManager
        fun imageGridApplier(): com.klvw.wallpaper.data.repository.ImageGridApplier
        fun videoGridApplier(): com.klvw.wallpaper.data.repository.VideoGridApplier
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TimerStatusNotificationHelper.ACTION_TIMER_ACTION) return
        val action = intent.getStringExtra(TimerStatusNotificationHelper.EXTRA_ACTION) ?: return

        val ep = EntryPointAccessors.fromApplication(
            context.applicationContext, ActionEntryPoint::class.java
        )
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (action) {
                    TimerStatusNotificationHelper.VALUE_TOGGLE_ALL -> {
                        val keys = intent.getStringArrayListExtra(
                            TimerStatusNotificationHelper.EXTRA_TIMER_KEYS
                        ) ?: return@launch
                        applyToggleAll(keys, ep.timerManager(), ep.prefs())
                    }
                    TimerStatusNotificationHelper.VALUE_CHANGE_NOW -> {
                        val key = intent.getStringExtra(
                            TimerStatusNotificationHelper.EXTRA_TIMER_KEY
                        ) ?: return@launch
                        applyChangeNow(
                            key, ep.prefs(),
                            ep.folderRepository(), ep.wallpaperRepository(),
                            ep.shuffleHistoryManager(), ep.scheduleManager(),
                            ep.imageGridApplier(), ep.videoGridApplier()
                        )
                    }
                    else -> {
                        val key = intent.getStringExtra(
                            TimerStatusNotificationHelper.EXTRA_TIMER_KEY
                        ) ?: return@launch
                        applyAction(action, key, ep.timerManager(), ep.prefs())
                    }
                }
                TimerStatusNotificationHelper.showFromState(
                    context.applicationContext, ep.prefs(), ep.timerManager()
                )
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {

        /** Pause / Resume / Reset a single timer key. Also called from TimerActionPickerActivity. */
        suspend fun applyAction(
            action: String,
            key: String,
            timerManager: WallpaperTimerManager,
            prefs: SettingsPreferences
        ) {
            when (action) {
                TimerStatusNotificationHelper.VALUE_PAUSE -> timerManager.pause(key)
                TimerStatusNotificationHelper.VALUE_RESUME -> {
                    timerManager.resume(key)
                }
                TimerStatusNotificationHelper.VALUE_RESET -> {
                    val interval = intervalForKey(prefs, key)
                    timerManager.resume(key)
                    timerManager.scheduleAlarm(key, interval)
                }
            }
        }

        /**
         * Notification body tap: if all timers are paused → resume all;
         * otherwise → pause all currently active ones.
         */
        suspend fun applyToggleAll(
            keys: List<String>,
            timerManager: WallpaperTimerManager,
            prefs: SettingsPreferences
        ) {
            val allPaused = keys.all { timerManager.paused.value[it] == true }
            if (allPaused) {
                keys.forEach { key -> timerManager.resume(key) }
            } else {
                keys.filter { timerManager.paused.value[it] != true }
                    .forEach { timerManager.pause(it) }
            }
        }

        /**
         * "立即更换" button: immediately pick the next shuffle-bag wallpaper for this
         * timer's linked folder and apply it, without touching the timer schedule.
         * Also called from TimerActionPickerActivity for the multi-timer picker path.
         */
        suspend fun applyChangeNow(
            key: String,
            prefs: SettingsPreferences,
            folderRepository: FolderRepository,
            wallpaperRepository: WallpaperRepository,
            shuffleHistoryManager: ShuffleHistoryManager,
            scheduleManager: ScheduleManager,
            imageGridApplier: com.klvw.wallpaper.data.repository.ImageGridApplier? = null,
            videoGridApplier: com.klvw.wallpaper.data.repository.VideoGridApplier? = null
        ) {
            val screen = WallpaperTimerManager.normalizeKey(key)
            val target = when (screen) {
                WallpaperTimerManager.KEY_LOCK -> WallpaperTarget.LOCK
                else -> WallpaperTarget.HOME
            }
            val isVideo = when (target) {
                WallpaperTarget.LOCK -> prefs.lockIsVideo.first()
                else -> prefs.homeIsVideo.first()
            }
            val type = if (isVideo) FolderType.VIDEO else FolderType.IMAGE
            // Same hold as timer/unlock — 立即更换 is not double-tap.
            if (type == FolderType.VIDEO && !VideoMinPlayHold.allowsAdvance(target)) return
            val gridHandled = when (type) {
                FolderType.IMAGE -> imageGridApplier?.tryAdvance(target) == true
                FolderType.VIDEO -> videoGridApplier?.tryAdvance(target) == true
                else -> false
            }
            if (gridHandled) return
            val folderUri = scheduleManager.resolveFolderUri(target, type) ?: return
            val items = folderRepository.getItemsFromFolder(folderUri, type)
            val item = shuffleHistoryManager.pickNext(items, folderUri, type) ?: return
            wallpaperRepository.setWallpaper(item, target)
        }

        private suspend fun intervalForKey(prefs: SettingsPreferences, key: String) =
            when (WallpaperTimerManager.normalizeKey(key)) {
                WallpaperTimerManager.KEY_LOCK -> prefs.lockTimerIntervalMin.first()
                else -> prefs.homeTimerIntervalMin.first()
            }
    }
}
