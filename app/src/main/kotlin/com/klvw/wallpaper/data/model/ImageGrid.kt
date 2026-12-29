package com.klvw.wallpaper.data.model

import android.net.Uri

/**
 * Shared wallpaper-grid helpers (mode / size / layout / labels).
 * Used by both image collage and video multi-cell playback.
 * Not a scheme priority layer — applies to the folder already resolved by scheme.
 */
object ImageGrid {
    const val MODE_OFF = "off"
    const val MODE_AUTO = "auto"
    const val MODE_MANUAL = "manual"

    fun normalizeSize(size: Int): Int = when (size) {
        6, 8 -> size
        else -> 4
    }

    fun normalizeMode(mode: String?): String = when (mode?.trim()?.lowercase()) {
        MODE_AUTO -> MODE_AUTO
        MODE_MANUAL -> MODE_MANUAL
        else -> MODE_OFF
    }

    fun isEnabled(mode: String?): Boolean = normalizeMode(mode) != MODE_OFF

    /** cols × rows: 4→2×2, 6→2×3, 8→2×4 */
    fun colsRows(size: Int): Pair<Int, Int> = when (normalizeSize(size)) {
        6 -> 2 to 3
        8 -> 2 to 4
        else -> 2 to 2
    }

    fun cellCount(size: Int): Int {
        val (c, r) = colsRows(size)
        return c * r
    }

    /** Last path segment of a content/file URI, percent-decoded for UI labels. */
    fun decodeFileLabel(uriString: String, fallback: String = "未命名"): String {
        val raw = uriString.substringAfterLast('/').substringAfterLast(':')
        val decoded = try {
            Uri.decode(raw)
        } catch (_: Exception) {
            raw
        }
        return decoded.ifBlank { fallback }
    }
}
