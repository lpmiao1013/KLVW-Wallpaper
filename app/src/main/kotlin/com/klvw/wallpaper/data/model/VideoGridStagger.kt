package com.klvw.wallpaper.data.model

/**
 * Global video-grid decoder stagger (shared by home + lock engines).
 * Discrete choices only — free-form ms is intentionally not offered.
 */
object VideoGridStagger {
    val OPTIONS_MS: List<Long> = listOf(1_000L, 1_500L, 2_000L, 2_500L, 3_000L)
    const val DEFAULT_MS: Long = 1_500L

    fun normalize(ms: Long): Long =
        OPTIONS_MS.minByOrNull { kotlin.math.abs(it - ms) } ?: DEFAULT_MS

    fun labelZh(ms: Long): String {
        val n = normalize(ms)
        return if (n % 1000L == 0L) "${n / 1000L}s" else "${n / 1000.0}s"
    }
}
