package com.klvw.wallpaper.tile

import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.klvw.wallpaper.R
import com.klvw.wallpaper.data.prefs.SettingsPreferences
import com.klvw.wallpaper.preset.PresetManager
import com.klvw.wallpaper.preset.PresetSlotConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** QS / add-tile icon for preset slot 1..3 (stacked layers + corner digit). */
fun presetSlotIconRes(slot: Int): Int = when (PresetSlotConfig.normalizeSlot(slot)) {
    2 -> R.drawable.ic_qs_preset_2
    3 -> R.drawable.ic_qs_preset_3
    else -> R.drawable.ic_qs_preset_1
}

/**
 * Shared QS logic for preset slots 1..3.
 * ACTIVE only when preset is enabled AND [slot] is the active slot.
 */
internal class PresetTileController(
    private val service: TileService,
    private val prefs: SettingsPreferences,
    private val presetManager: PresetManager,
    private val slot: Int,
    private val labelRes: Int,
    private val iconRes: Int
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var listenJob: Job? = null
    private val slotId = PresetSlotConfig.normalizeSlot(slot)

    fun startListening() {
        listenJob?.cancel()
        listenJob = scope.launch {
            combine(prefs.presetEnabled, prefs.presetActiveSlot) { enabled, active ->
                enabled to active
            }.collect { (enabled, active) ->
                refreshTile(enabled && active == slotId)
            }
        }
    }

    fun stopListening() {
        listenJob?.cancel()
        listenJob = null
    }

    fun onClick() {
        scope.launch {
            val err = presetManager.toggle(slotId)
            withContext(Dispatchers.Main) {
                if (err != null) {
                    Toast.makeText(service.applicationContext, err, Toast.LENGTH_SHORT).show()
                }
            }
            val enabled = prefs.presetEnabled.first()
            val active = prefs.presetActiveSlot.first()
            refreshTile(enabled && active == slotId)
            // Nudge sibling tiles so only one shows ACTIVE.
            requestTileListening(service, PresetTileService::class.java)
            requestTileListening(service, Preset2TileService::class.java)
            requestTileListening(service, Preset3TileService::class.java)
            requestTileListening(service, ScheduleTileService::class.java)
        }
    }

    fun destroy() {
        listenJob?.cancel()
        scope.cancel()
    }

    private fun refreshTile(on: Boolean) {
        val tile = service.qsTile ?: return
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(service, iconRes)
        tile.label = service.getString(labelRes)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (on) "已启用" else "未启用"
        }
        tile.updateTile()
    }
}
