package com.klvw.wallpaper.tile

import android.service.quicksettings.TileService
import com.klvw.wallpaper.R
import com.klvw.wallpaper.data.prefs.SettingsPreferences
import com.klvw.wallpaper.preset.PresetManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class Preset3TileService : TileService() {

    @Inject lateinit var prefs: SettingsPreferences
    @Inject lateinit var presetManager: PresetManager

    private var controller: PresetTileController? = null

    private fun ensureController(): PresetTileController {
        val existing = controller
        if (existing != null) return existing
        return PresetTileController(
            this,
            prefs,
            presetManager,
            slot = 3,
            labelRes = R.string.preset_tile_label_3,
            iconRes = presetSlotIconRes(3)
        ).also { controller = it }
    }

    override fun onStartListening() {
        super.onStartListening()
        ensureController().startListening()
    }

    override fun onStopListening() {
        controller?.stopListening()
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        ensureController().onClick()
    }

    override fun onDestroy() {
        controller?.destroy()
        controller = null
        super.onDestroy()
    }
}
