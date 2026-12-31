package com.klvw.wallpaper.data.model

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * Fixed minimum wall-clock hold for a video **source** (single file or one video-grid group).
 * From the moment the source is applied, auto advance (unlock / timer / 立即更换 / play-once)
 * waits until [MIN_MS] elapses. Double-tap bypasses ([allowsAdvance] with [bypass]=true).
 * No user setting — product-fixed at 10s.
 */
object VideoMinPlayHold {
    const val MIN_MS: Long = 10_000L

    private val startedElapsedMs = ConcurrentHashMap<WallpaperTarget, Long>()

    /** Call when a VIDEO wallpaper (single or grid) source **changes** on [target]. */
    fun markStarted(target: WallpaperTarget) {
        val now = SystemClock.elapsedRealtime()
        when (target) {
            WallpaperTarget.HOME, WallpaperTarget.LOCK -> startedElapsedMs[target] = now
            WallpaperTarget.BOTH -> {
                startedElapsedMs[WallpaperTarget.HOME] = now
                startedElapsedMs[WallpaperTarget.LOCK] = now
            }
        }
    }

    /**
     * Cold start / process death: engine is already showing a video but [markStarted] never ran
     * (in-memory map is empty). Arm the hold once without resetting an existing clock.
     */
    fun ensureStarted(target: WallpaperTarget) {
        val now = SystemClock.elapsedRealtime()
        when (target) {
            WallpaperTarget.HOME, WallpaperTarget.LOCK ->
                startedElapsedMs.putIfAbsent(target, now)
            WallpaperTarget.BOTH -> {
                startedElapsedMs.putIfAbsent(WallpaperTarget.HOME, now)
                startedElapsedMs.putIfAbsent(WallpaperTarget.LOCK, now)
            }
        }
    }

    /**
     * @param bypass true for user double-tap (higher priority than the hold).
     * Missing mark → allow only as a last resort (engine should [ensureStarted] on video play).
     */
    fun allowsAdvance(target: WallpaperTarget, bypass: Boolean = false): Boolean {
        if (bypass) return true
        val screen = when (target) {
            WallpaperTarget.HOME, WallpaperTarget.LOCK -> target
            WallpaperTarget.BOTH -> WallpaperTarget.HOME
        }
        val started = startedElapsedMs[screen] ?: return true
        return SystemClock.elapsedRealtime() - started >= MIN_MS
    }

    /** Local renderer loop: true if this source still owes playtime before play-once may fire. */
    fun stillHolding(startedElapsedRealtime: Long): Boolean {
        if (startedElapsedRealtime <= 0L) return false
        return SystemClock.elapsedRealtime() - startedElapsedRealtime < MIN_MS
    }

    /** Ms until [MIN_MS] elapses from [startedElapsedRealtime]; 0 if already due. */
    fun remainingMs(startedElapsedRealtime: Long): Long {
        if (startedElapsedRealtime <= 0L) return 0L
        val left = MIN_MS - (SystemClock.elapsedRealtime() - startedElapsedRealtime)
        return left.coerceAtLeast(0L)
    }

    /** Ms until screen hold elapses; 0 if missing mark or already due. */
    fun remainingMs(target: WallpaperTarget): Long {
        val screen = when (target) {
            WallpaperTarget.HOME, WallpaperTarget.LOCK -> target
            WallpaperTarget.BOTH -> WallpaperTarget.HOME
        }
        val started = startedElapsedMs[screen] ?: return 0L
        return remainingMs(started)
    }
}
