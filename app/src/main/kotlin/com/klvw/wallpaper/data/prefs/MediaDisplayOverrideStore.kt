package com.klvw.wallpaper.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.klvw.wallpaper.data.model.WallpaperScaleMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

private val Context.mediaDisplayOverrideStore: DataStore<Preferences> by preferencesDataStore(
    name = "klvw_media_display_overrides"
)

/**
 * Per-file display overrides. Null fields mean "follow global".
 * [scaleMode] uses [WallpaperScaleMode.prefValue] when set.
 */
data class MediaDisplayOverride(
    val scaleMode: String? = null
)

/**
 * URI-keyed overrides for wallpaper display (scale first; rotation can extend later).
 * Resolution: override > global. Missing / blank override keeps existing global behavior.
 */
@Singleton
class MediaDisplayOverrideStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val key = stringPreferencesKey("overrides_json")

    val overrides: Flow<Map<String, MediaDisplayOverride>> =
        context.mediaDisplayOverrideStore.data
            .map { prefs -> parse(prefs[key].orEmpty()) }
            .distinctUntilChanged()

    suspend fun setScaleMode(fileUri: String, scaleMode: String?) {
        if (fileUri.isBlank()) return
        context.mediaDisplayOverrideStore.edit { prefs ->
            val map = parse(prefs[key].orEmpty()).toMutableMap()
            val normalized = scaleMode
                ?.takeIf { it.isNotBlank() }
                ?.let { WallpaperScaleMode.fromPref(it).prefValue }
            val next = (map[fileUri] ?: MediaDisplayOverride()).copy(scaleMode = normalized)
            if (next.isEmpty()) map.remove(fileUri) else map[fileUri] = next
            prefs[key] = encode(map)
        }
    }

    suspend fun remove(fileUri: String) {
        if (fileUri.isBlank()) return
        context.mediaDisplayOverrideStore.edit { prefs ->
            val map = parse(prefs[key].orEmpty()).toMutableMap()
            if (map.remove(fileUri) != null) {
                prefs[key] = encode(map)
            }
        }
    }

    companion object {
        fun resolveScalePref(
            fileUri: String?,
            globalScale: String,
            overrides: Map<String, MediaDisplayOverride>
        ): String {
            if (fileUri.isNullOrBlank()) return globalScale
            val override = overrides[fileUri]?.scaleMode?.takeIf { it.isNotBlank() } ?: return globalScale
            return WallpaperScaleMode.fromPref(override).prefValue
        }
    }

    private fun MediaDisplayOverride.isEmpty(): Boolean = scaleMode.isNullOrBlank()

    private fun parse(json: String): Map<String, MediaDisplayOverride> {
        if (json.isBlank()) return emptyMap()
        return try {
            val root = JSONObject(json)
            buildMap {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val uri = keys.next()
                    val o = root.optJSONObject(uri) ?: continue
                    val scale = o.optString("scale").takeIf { it.isNotBlank() }
                    if (scale != null) {
                        put(uri, MediaDisplayOverride(scaleMode = scale))
                    }
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun encode(map: Map<String, MediaDisplayOverride>): String {
        val root = JSONObject()
        map.forEach { (uri, ov) ->
            if (ov.isEmpty()) return@forEach
            val o = JSONObject()
            ov.scaleMode?.takeIf { it.isNotBlank() }?.let { o.put("scale", it) }
            if (o.length() > 0) root.put(uri, o)
        }
        return root.toString()
    }
}
