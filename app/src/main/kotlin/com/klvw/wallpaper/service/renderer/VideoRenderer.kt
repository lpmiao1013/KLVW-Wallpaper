package com.klvw.wallpaper.service.renderer

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.klvw.wallpaper.data.model.VideoMinPlayHold
import com.klvw.wallpaper.data.model.VideoSharpnessMode
import com.klvw.wallpaper.data.model.WallpaperScaleMode
import com.klvw.wallpaper.data.prefs.MediaDisplayOverrideStore
import com.klvw.wallpaper.util.DisplayUtils
import com.klvw.wallpaper.util.SharpnessLogStore
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Video live-wallpaper renderer.
 *
 * Preferred path: ExoPlayer → SurfaceTexture (OES) → GLES onto the wallpaper
 * SurfaceHolder, so FIT / FILL / STRETCH and optional 90° rotate apply.
 *
 * Fallback: direct SurfaceHolder playback (scale mode limited by ExoPlayer) if
 * EGL/GL setup fails — keeps double-tap / timer / unlock wallpaper changes alive.
 */
class VideoRenderer(
    private val context: Context,
    private val displayUtils: DisplayUtils,
    private val sharpnessLogStore: SharpnessLogStore? = null
) {
    private val generation = AtomicInteger(0)

    @Volatile private var player: ExoPlayer? = null
    @Volatile private var usingGlPath = false

    private var surfaceHolder: SurfaceHolder? = null
    private var intentionalRelease = false
    private var currentUri: Uri? = null

    private var glThread: HandlerThread? = null
    private var glHandler: Handler? = null

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglCtx: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurf: EGLSurface = EGL14.EGL_NO_SURFACE
    private var cfg: EGLConfig? = null

    private var prog = 0
    private var posAttr = 0
    private var uvAttr = 0
    private var mvpUniform = 0
    private var stUniform = 0
    private var samplerUniform = 0
    private val tex = IntArray(1)

    private var surfaceTexture: SurfaceTexture? = null
    private var decoderSurface: Surface? = null
    private val frameAvailable = AtomicBoolean(false)

    private var scaleMode: WallpaperScaleMode = WallpaperScaleMode.FILL
    private var sharpnessMode: VideoSharpnessMode = VideoSharpnessMode.STANDARD
    private var rotateOverride: String? = null
    private var rotateMismatchEnabled = false
    private var rotateMismatchCw = true
    /** When true: play once to end then invoke [onPlaybackEnded]; else loop. */
    private var playOnce = false
    private var onPlaybackEnded: (() -> Unit)? = null
    private val endedNotified = AtomicBoolean(false)
    /** Wall-clock start of this source (for fixed 10s min-hold before play-once advance). */
    @Volatile private var sourceStartedElapsedMs = 0L
    /**
     * Play-once saw ENDED before the 10s hold elapsed (short clip). Seamless
     * [Player.REPEAT_MODE_ONE] until hold expiry, then cut (mid-loop OK).
     */
    private val shortPadActive = AtomicBoolean(false)
    private var holdCutRunnable: Runnable? = null
    /** Final clockwise degrees after override/global resolve: 0 / 90 / 180 / 270. */
    private var rotateDegreesCw = 0
    private var videoW = 0
    private var videoH = 0
    private var screenW = 0
    private var screenH = 0

    private val stMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val texMatrix = FloatArray(16)

    companion object {
        private const val TAG = "KLVW-Sharpness"

        /**
         * Extra UV turns — WallpaperSwitcher style (column-major), applied as
         * R * SurfaceTextureMatrix so text is not mirrored.
         * CW 90:  x' = y,     y' = 1 - x
         * CW 180: x' = 1 - x, y' = 1 - y
         * CW 270 (= CCW 90): x' = 1 - y, y' = x
         */
        private val EXTRA_ROTATE_90_CW = floatArrayOf(
            0f, -1f, 0f, 0f,
            1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 1f, 0f, 1f
        )
        private val EXTRA_ROTATE_180_CW = floatArrayOf(
            -1f, 0f, 0f, 0f,
            0f, -1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            1f, 1f, 0f, 1f
        )
        private val EXTRA_ROTATE_270_CW = floatArrayOf(
            0f, 1f, 0f, 0f,
            -1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f,
            1f, 0f, 0f, 1f
        )

        private fun extraRotateMatrix(degreesCw: Int): FloatArray? {
            return when (((degreesCw % 360) + 360) % 360) {
                90 -> EXTRA_ROTATE_90_CW
                180 -> EXTRA_ROTATE_180_CW
                270 -> EXTRA_ROTATE_270_CW
                else -> null
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            if (!intentionalRelease) {
                postToPlayerThread { try { player?.prepare() } catch (_: Exception) {} }
            }
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED && playOnce && !intentionalRelease) {
                // Short clip: first ENDED before 10s → seamless loop, cut when hold elapses.
                if (VideoMinPlayHold.stillHolding(sourceStartedElapsedMs)) {
                    enterShortPadLoop()
                    return
                }
                notifyPlaybackEnded()
                return
            }
            if (playbackState == Player.STATE_IDLE && !intentionalRelease) {
                postToPlayerThread { try { player?.prepare() } catch (_: Exception) {} }
            }
        }
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                videoW = videoSize.width
                videoH = videoSize.height
                refreshRotateDegrees()
                glHandler?.post { if (usingGlPath) requestDraw() }
            }
        }
    }

    private fun notifyPlaybackEnded() {
        if (!endedNotified.compareAndSet(false, true)) return
        cancelShortPad()
        val cb = onPlaybackEnded ?: return
        // Deliver on main so Engine can launch coroutines safely.
        Handler(Looper.getMainLooper()).post {
            try {
                cb()
            } catch (_: Throwable) {
            }
        }
    }

    private fun refreshRotateDegrees() {
        rotateDegreesCw = MediaDisplayOverrideStore.resolveRotateDegreesCw(
            rotateOverride,
            videoW,
            videoH,
            screenW,
            screenH,
            rotateMismatchEnabled,
            rotateMismatchCw
        )
    }

    fun load(
        uri: Uri,
        holder: SurfaceHolder,
        scaleMode: WallpaperScaleMode = WallpaperScaleMode.FILL,
        rotateOverride: String? = null,
        rotateMismatchEnabled: Boolean = false,
        rotateMismatchCw: Boolean = true,
        sharpnessMode: VideoSharpnessMode = VideoSharpnessMode.STANDARD,
        playOnce: Boolean = false,
        onPlaybackEnded: (() -> Unit)? = null
    ) {
        release()
        intentionalRelease = false
        endedNotified.set(false)
        // release() already cancelShortPad(); clock starts for this load.
        sourceStartedElapsedMs = SystemClock.elapsedRealtime()
        val gen = generation.incrementAndGet()
        surfaceHolder = holder
        currentUri = uri
        this.scaleMode = scaleMode
        this.rotateOverride = rotateOverride
        this.rotateMismatchEnabled = rotateMismatchEnabled
        this.rotateMismatchCw = rotateMismatchCw
        this.sharpnessMode = sharpnessMode
        this.playOnce = playOnce
        this.onPlaybackEnded = onPlaybackEnded

        val metrics = displayUtils.getScreenMetrics()
        val frame = holder.surfaceFrame
        // Must match the real wallpaper Surface buffer (EGL window size).
        // Do not invent a larger viewport — that desyncs from the buffer and can go black.
        val frameW = if (frame.width() > 0) frame.width() else metrics.widthPx
        val frameH = if (frame.height() > 0) frame.height() else metrics.heightPx
        screenW = frameW
        screenH = frameH
        val probed = probeDisplaySize(uri)
        videoW = probed.first
        videoH = probed.second
        refreshRotateDegrees()
        val startPositionMs = VideoPlaybackPositions.get(uri.toString())
        // User pin consumed once playback starts from it; pause may then advance the node.
        VideoPlaybackPositions.markUserStartApplied(uri.toString())

        val thread = HandlerThread("KLVW-VideoGL").also { it.start() }
        glThread = thread
        val handler = Handler(thread.looper)
        glHandler = handler

        handler.post {
            if (gen != generation.get()) return@post
            try {
                setupEgl(holder)
                setupGl()
                val st = SurfaceTexture(tex[0]).also { surfaceTexture = it }
                val (bufW, bufH) = resolveOesBufferSize(
                    sharpnessMode, videoW, videoH, screenW, screenH,
                    metrics.widthPx, metrics.heightPx
                )
                st.setDefaultBufferSize(bufW, bufH)
                val summary =
                    "display=${metrics.widthPx}x${metrics.heightPx} " +
                        "surfaceFrame=${frameW}x${frameH} " +
                        "egl=${screenW}x${screenH} " +
                        "video=${videoW}x${videoH} " +
                        "oesBuf=${bufW}x${bufH} " +
                        "mode=${sharpnessMode.prefValue}"
                Log.i(TAG, summary)
                val verdict = when {
                    screenW >= metrics.widthPx * 0.9f && screenH >= metrics.heightPx * 0.9f ->
                        "EGL 接近全屏，清晰度上限较好"
                    bufW >= max(videoW, 1) && videoW > screenW ->
                        "解码按片源分辨率，再缩放到偏小 Surface（清晰度受 Surface 限制）"
                    sharpnessMode == VideoSharpnessMode.POWER ->
                        "省电模式：OES 跟随 Surface，可能更糊、更省带宽"
                    else ->
                        "Wallpaper Surface 偏小；当前安全方案无法强制放大缓冲"
                }
                sharpnessLogStore?.append(
                    title = "视频渲染启动",
                    mode = sharpnessMode.labelZh,
                    lines = listOf(
                        "屏幕 ${metrics.widthPx}×${metrics.heightPx}",
                        "surfaceFrame ${frameW}×${frameH}",
                        "EGL ${screenW}×${screenH}",
                        "片源 ${videoW}×${videoH}",
                        "OES 缓冲 ${bufW}×${bufH}",
                        verdict
                    )
                )
                st.setOnFrameAvailableListener({
                    frameAvailable.set(true)
                    handler.post { if (gen == generation.get()) drainAndDraw() }
                }, handler)
                decoderSurface = Surface(st)

                val exo = buildPlayer(uri, startPositionMs)
                exo.setVideoSurface(decoderSurface)
                exo.addListener(playerListener)
                exo.prepare()
                exo.playWhenReady = true
                player = exo
                usingGlPath = true
            } catch (_: Throwable) {
                // Keep wallpaper switching working even if GL path fails.
                try {
                    releaseGlOnly()
                    startSurfaceHolderFallback(uri, holder, scaleMode, gen, startPositionMs)
                    sharpnessLogStore?.append(
                        title = "GL 失败，已回退 SurfaceHolder",
                        mode = sharpnessMode.labelZh,
                        lines = listOf("uri=$uri")
                    )
                } catch (_: Throwable) {
                    releaseGlOnly()
                }
            }
        }
    }

    private fun resolveOesBufferSize(
        mode: VideoSharpnessMode,
        vw: Int,
        vh: Int,
        sw: Int,
        sh: Int,
        dw: Int,
        dh: Int
    ): Pair<Int, Int> {
        val surfaceW = sw.coerceAtLeast(1)
        val surfaceH = sh.coerceAtLeast(1)
        val videoOk = vw > 0 && vh > 0
        return when (mode) {
            VideoSharpnessMode.POWER -> surfaceW to surfaceH
            VideoSharpnessMode.STANDARD -> {
                if (videoOk) vw to vh else surfaceW to surfaceH
            }
            VideoSharpnessMode.QUALITY -> {
                if (videoOk) max(vw, dw) to max(vh, dh)
                else max(surfaceW, dw) to max(surfaceH, dh)
            }
        }
    }

    private fun startSurfaceHolderFallback(
        uri: Uri,
        holder: SurfaceHolder,
        scaleMode: WallpaperScaleMode,
        gen: Int,
        startPositionMs: Long
    ) {
        if (gen != generation.get()) return
        usingGlPath = false
        val exo = buildPlayer(uri, startPositionMs)
        exo.videoScalingMode = when (scaleMode) {
            WallpaperScaleMode.FIT -> C.VIDEO_SCALING_MODE_SCALE_TO_FIT
            WallpaperScaleMode.FILL, WallpaperScaleMode.STRETCH ->
                C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
        }
        exo.setVideoSurfaceHolder(holder)
        exo.addListener(playerListener)
        exo.prepare()
        exo.playWhenReady = true
        player = exo
    }

    private fun buildPlayer(uri: Uri, startPositionMs: Long = 0L): ExoPlayer {
        // Wallpaper needs pixels only — skip audio decoder entirely (mute alone still may open it).
        val selector = DefaultTrackSelector(context).apply {
            parameters = buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .build()
        }
        return ExoPlayer.Builder(context)
            .setTrackSelector(selector)
            .build()
            .apply {
                // Same-URI resume: start at last remembered position (0 = beginning).
                setMediaItem(MediaItem.fromUri(uri), startPositionMs.coerceAtLeast(0L))
                repeatMode = if (playOnce) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
                volume = 0f
            }
    }

    private fun persistCurrentPosition(
        uriKey: String? = currentUri?.toString(),
        p: ExoPlayer? = player
    ) {
        if (uriKey == null || p == null) return
        try {
            val pos = p.currentPosition
            val dur = p.duration
            VideoPlaybackPositions.setFromRenderer(uriKey, pos, if (dur == C.TIME_UNSET) 0L else dur)
        } catch (_: Exception) {
        }
    }

    fun detachSurface() {
        val handler = glHandler
        if (handler != null) {
            handler.post {
                try { player?.clearVideoSurface() } catch (_: Exception) {}
                if (eglSurf != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    EGL14.eglDestroySurface(display, eglSurf)
                    eglSurf = EGL14.EGL_NO_SURFACE
                }
            }
        } else {
            try { player?.clearVideoSurfaceHolder(surfaceHolder) } catch (_: Exception) {}
        }
    }

    fun pause() = postToPlayerThread {
        try {
            persistCurrentPosition()
            player?.pause()
        } catch (_: Exception) {}
    }
    fun resume() = postToPlayerThread { try { player?.play() } catch (_: Exception) {} }

    /**
     * Seamless loop without resetting the min-hold clock (engine hold-blocked recovery).
     * Arms hold-cut only while local hold remains (avoid rem=0 → re-notify spin).
     */
    fun restartFromStartForMinHold() {
        enterShortPadLoop(armHoldCut = VideoMinPlayHold.stillHolding(sourceStartedElapsedMs))
    }

    /**
     * Short-clip pad: [Player.REPEAT_MODE_ONE] so the last frame never freezes.
     * @param armHoldCut when true, cut (mid-loop OK) once wall-clock hold elapses.
     */
    private fun enterShortPadLoop(armHoldCut: Boolean = true) {
        if (intentionalRelease || !playOnce) return
        endedNotified.set(false)
        shortPadActive.set(true)
        postToPlayerThread {
            try {
                val p = player ?: return@postToPlayerThread
                // REPEAT_ONE is far more reliable than ENDED→seek→prepare on many OEMs.
                p.repeatMode = Player.REPEAT_MODE_ONE
                p.seekTo(0L)
                p.playWhenReady = true
            } catch (_: Exception) {
            }
        }
        if (armHoldCut) scheduleHoldCut()
    }

    private fun scheduleHoldCut() {
        val handler = glHandler ?: Handler(Looper.getMainLooper())
        holdCutRunnable?.let { handler.removeCallbacks(it) }
        val rem = VideoMinPlayHold.remainingMs(sourceStartedElapsedMs)
        val gen = generation.get()
        val r = Runnable {
            if (intentionalRelease || gen != generation.get()) return@Runnable
            if (!playOnce || !shortPadActive.get()) return@Runnable
            notifyPlaybackEnded()
        }
        holdCutRunnable = r
        if (rem <= 0L) {
            handler.post(r)
        } else {
            handler.postDelayed(r, rem)
        }
    }

    private fun cancelShortPad() {
        shortPadActive.set(false)
        val r = holdCutRunnable ?: return
        holdCutRunnable = null
        try {
            glHandler?.removeCallbacks(r)
        } catch (_: Exception) {
        }
        try {
            Handler(Looper.getMainLooper()).removeCallbacks(r)
        } catch (_: Exception) {
        }
    }

    /** Seek live wallpaper to a user-pinned start (same URI already playing). */
    fun seekToUserStart(positionMs: Long) {
        val uriKey = currentUri?.toString() ?: return
        postToPlayerThread {
            try {
                player?.seekTo(positionMs.coerceAtLeast(0L))
                VideoPlaybackPositions.markUserStartApplied(uriKey)
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Viewport / OEM surface buffer resize (e.g. after a landscape app exits).
     * Updates FIT/FILL math and recreates the EGL window so the buffer matches
     * the new surface — glViewport alone leaves a stale buffer on some devices.
     */
    fun surfaceChanged(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val handler = glHandler
        if (handler == null) {
            screenW = width
            screenH = height
            return
        }
        handler.post {
            val sizeChanged = screenW != width || screenH != height
            screenW = width
            screenH = height
            if (!usingGlPath || !sizeChanged) return@post
            val holder = surfaceHolder ?: return@post
            val surface = holder.surface
            if (surface == null || !surface.isValid) return@post
            val config = cfg ?: return@post
            try {
                if (eglSurf != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglMakeCurrent(
                        display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
                    )
                    EGL14.eglDestroySurface(display, eglSurf)
                    eglSurf = EGL14.EGL_NO_SURFACE
                }
                eglSurf = EGL14.eglCreateWindowSurface(
                    display, config, surface, intArrayOf(EGL14.EGL_NONE), 0
                )
                if (eglSurf == EGL14.EGL_NO_SURFACE) return@post
                if (!EGL14.eglMakeCurrent(display, eglSurf, eglSurf, eglCtx)) return@post
                syncScreenSizeFromEgl()
                // Re-present last frame with the new quad / viewport (no new decode).
                redrawLastFrame()
            } catch (_: Throwable) {
            }
        }
    }

    /** Draw using the last uploaded OES frame + ST matrix (skip updateTexImage). */
    private fun redrawLastFrame() {
        if (!usingGlPath) return
        if (display == EGL14.EGL_NO_DISPLAY || eglSurf == EGL14.EGL_NO_SURFACE) return
        if (surfaceTexture == null || tex[0] == 0) return
        try {
            if (!EGL14.eglMakeCurrent(display, eglSurf, eglSurf, eglCtx)) return
            drawFrame()
            EGL14.eglSwapBuffers(display, eglSurf)
        } catch (_: Throwable) {
        }
    }

    /**
     * Fire-and-forget cleanup for onDestroy / detach.
     * Prefer [releaseSuspending] before attaching an image EGL surface.
     */
    fun release() {
        intentionalRelease = true
        onPlaybackEnded = null
        cancelShortPad()
        generation.incrementAndGet()
        val handler = glHandler
        val thread = glThread
        val holder = surfaceHolder
        val uriKey = currentUri?.toString()
        val p = player
        glHandler = null
        glThread = null
        surfaceHolder = null
        usingGlPath = false
        // Clear before load() assigns the next URI (async release must not save under wrong key).
        currentUri = null

        if (handler != null && thread != null && thread.isAlive) {
            handler.post {
                releasePlayerAndGl(holder, uriKey, p)
                thread.quitSafely()
            }
        } else {
            releasePlayerAndGl(holder, uriKey, p)
        }
    }

    /**
     * Wait until ExoPlayer + EGL window surface are gone so image renderer can bind.
     * Async [release] left the wallpaper Surface busy → home image reloads looked “dead”.
     */
    suspend fun releaseSuspending() {
        intentionalRelease = true
        onPlaybackEnded = null
        cancelShortPad()
        generation.incrementAndGet()
        val handler = glHandler
        val thread = glThread
        val holder = surfaceHolder
        val uriKey = currentUri?.toString()
        val p = player
        glHandler = null
        glThread = null
        surfaceHolder = null
        usingGlPath = false
        currentUri = null

        if (handler == null || thread == null || !thread.isAlive) {
            releasePlayerAndGl(holder, uriKey, p)
            // Brief settle so the next eglCreateWindowSurface can attach.
            delay(32)
            return
        }

        suspendCancellableCoroutine { cont ->
            val posted = handler.post {
                try {
                    releasePlayerAndGl(holder, uriKey, p)
                } finally {
                    thread.quitSafely()
                    if (cont.isActive) cont.resume(Unit)
                }
            }
            if (!posted && cont.isActive) {
                releasePlayerAndGl(holder, uriKey, p)
                thread.quitSafely()
                cont.resume(Unit)
            }
        }
        // Ensure GL thread finished destroying the window surface before image EGL binds.
        withContext(Dispatchers.IO) {
            try { thread.join(1500) } catch (_: InterruptedException) {}
        }
        delay(32)
    }

    private fun releasePlayerAndGl(
        holder: SurfaceHolder? = surfaceHolder,
        uriKey: String? = currentUri?.toString(),
        p: ExoPlayer? = player
    ) {
        persistCurrentPosition(uriKey, p)
        val active = p ?: player
        try { active?.removeListener(playerListener) } catch (_: Exception) {}
        try { active?.stop() } catch (_: Exception) {}
        try { active?.clearVideoSurface() } catch (_: Exception) {}
        // Fallback path used setVideoSurfaceHolder — clearVideoSurface alone is not enough.
        if (holder != null) {
            try { active?.clearVideoSurfaceHolder(holder) } catch (_: Exception) {}
        }
        try { active?.release() } catch (_: Exception) {}
        if (player === active || p == null) player = null
        releaseGlOnly()
    }

    private fun postToPlayerThread(block: () -> Unit) {
        val handler = glHandler
        if (handler != null) handler.post(block)
        else if (Looper.myLooper() == Looper.getMainLooper()) {
            // Fallback player may live on caller thread during brief windows.
            try { block() } catch (_: Exception) {}
        } else {
            Handler(Looper.getMainLooper()).post {
                try { block() } catch (_: Exception) {}
            }
        }
    }

    private fun setupEgl(holder: SurfaceHolder) {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY) { "eglGetDisplay failed" }
        check(EGL14.eglInitialize(display, null, 0, null, 0)) { "eglInitialize failed" }
        val attribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE
        )
        val cfgs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        check(EGL14.eglChooseConfig(display, attribs, 0, cfgs, 0, 1, n, 0) && n[0] > 0) {
            "eglChooseConfig failed"
        }
        cfg = cfgs[0]!!
        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglCtx = EGL14.eglCreateContext(display, cfg!!, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        check(eglCtx != EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed" }
        val surface = holder.surface
        check(surface != null && surface.isValid) { "wallpaper surface invalid" }
        eglSurf = EGL14.eglCreateWindowSurface(display, cfg!!, surface, intArrayOf(EGL14.EGL_NONE), 0)
        check(eglSurf != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface failed" }
        check(EGL14.eglMakeCurrent(display, eglSurf, eglSurf, eglCtx)) { "eglMakeCurrent failed" }
        // surfaceFrame can under-report on some OEM wallpaper Surfaces; EGL size is authoritative.
        syncScreenSizeFromEgl()
    }

    /** Read the real drawable buffer size after the EGL window surface exists. */
    private fun syncScreenSizeFromEgl() {
        if (display == EGL14.EGL_NO_DISPLAY || eglSurf == EGL14.EGL_NO_SURFACE) return
        val w = IntArray(1)
        val h = IntArray(1)
        if (!EGL14.eglQuerySurface(display, eglSurf, EGL14.EGL_WIDTH, w, 0)) return
        if (!EGL14.eglQuerySurface(display, eglSurf, EGL14.EGL_HEIGHT, h, 0)) return
        if (w[0] > 0 && h[0] > 0) {
            screenW = w[0]
            screenH = h[0]
        }
    }

    private fun setupGl() {
        val vs = """
            attribute vec2 aP;
            attribute vec2 aT;
            uniform mat4 uMVP;
            uniform mat4 uST;
            varying vec2 vT;
            void main() {
              gl_Position = uMVP * vec4(aP, 0.0, 1.0);
              vT = (uST * vec4(aT, 0.0, 1.0)).xy;
            }
        """.trimIndent()
        val precision = if (sharpnessMode == VideoSharpnessMode.POWER) "mediump" else "highp"
        val fs = """
            #extension GL_OES_EGL_image_external : require
            precision $precision float;
            uniform samplerExternalOES uS;
            varying vec2 vT;
            void main() {
              gl_FragColor = texture2D(uS, vT);
            }
        """.trimIndent()
        prog = linkProgram(compileShader(GLES20.GL_VERTEX_SHADER, vs), compileShader(GLES20.GL_FRAGMENT_SHADER, fs))
        posAttr = GLES20.glGetAttribLocation(prog, "aP")
        uvAttr = GLES20.glGetAttribLocation(prog, "aT")
        mvpUniform = GLES20.glGetUniformLocation(prog, "uMVP")
        stUniform = GLES20.glGetUniformLocation(prog, "uST")
        samplerUniform = GLES20.glGetUniformLocation(prog, "uS")

        GLES20.glGenTextures(1, tex, 0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0])
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun drainAndDraw() {
        if (!frameAvailable.compareAndSet(true, false)) return
        requestDraw()
    }

    private fun requestDraw() {
        if (!usingGlPath) return
        val st = surfaceTexture ?: return
        if (display == EGL14.EGL_NO_DISPLAY || eglSurf == EGL14.EGL_NO_SURFACE) return
        try {
            if (!EGL14.eglMakeCurrent(display, eglSurf, eglSurf, eglCtx)) return
            st.updateTexImage()
            st.getTransformMatrix(stMatrix)
            drawFrame()
            EGL14.eglSwapBuffers(display, eglSurf)
        } catch (_: Throwable) {
        }
    }

    private fun drawFrame() {
        val sw = screenW.coerceAtLeast(1)
        val sh = screenH.coerceAtLeast(1)

        // Same pipeline as WallpaperSwitcher: NDC video quad (UV origin bottom-left)
        // + optional R * SurfaceTextureMatrix. Our old top-left dest-rect UVs made
        // those R matrices mirror the whole frame.
        val (effW, effH) = WallpaperLayout.effectiveSize(
            videoW.coerceAtLeast(1),
            videoH.coerceAtLeast(1),
            rotateDegreesCw
        )
        val verts = WallpaperLayout.computeVideoQuad(
            effW.toFloat(), effH.toFloat(), sw.toFloat(), sh.toFloat(), scaleMode
        )

        Matrix.setIdentityM(mvpMatrix, 0)
        val extra = extraRotateMatrix(rotateDegreesCw)
        if (extra != null) {
            Matrix.multiplyMM(texMatrix, 0, extra, 0, stMatrix, 0)
        } else {
            System.arraycopy(stMatrix, 0, texMatrix, 0, 16)
        }

        GLES20.glViewport(0, 0, sw, sh)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(prog)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0])
        GLES20.glUniform1i(samplerUniform, 0)
        GLES20.glUniformMatrix4fv(mvpUniform, 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(stUniform, 1, false, texMatrix, 0)

        val buf = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buf.put(verts).position(0)
        val stride = 4 * 4
        buf.position(0)
        GLES20.glEnableVertexAttribArray(posAttr)
        GLES20.glVertexAttribPointer(posAttr, 2, GLES20.GL_FLOAT, false, stride, buf)
        buf.position(2)
        GLES20.glEnableVertexAttribArray(uvAttr)
        GLES20.glVertexAttribPointer(uvAttr, 2, GLES20.GL_FLOAT, false, stride, buf)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posAttr)
        GLES20.glDisableVertexAttribArray(uvAttr)
    }

    private fun releaseGlOnly() {
        try { decoderSurface?.release() } catch (_: Exception) {}
        decoderSurface = null
        try { surfaceTexture?.release() } catch (_: Exception) {}
        surfaceTexture = null
        if (tex[0] != 0) {
            try { GLES20.glDeleteTextures(1, tex, 0) } catch (_: Exception) {}
            tex[0] = 0
        }
        if (prog != 0) {
            try { GLES20.glDeleteProgram(prog) } catch (_: Exception) {}
            prog = 0
        }
        if (eglSurf != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, eglSurf)
            eglSurf = EGL14.EGL_NO_SURFACE
        }
        if (eglCtx != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglDestroyContext(display, eglCtx)
            eglCtx = EGL14.EGL_NO_CONTEXT
        }
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglTerminate(display)
            display = EGL14.EGL_NO_DISPLAY
        }
        cfg = null
        frameAvailable.set(false)
        usingGlPath = false
    }

    private fun compileShader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        return s
    }

    private fun linkProgram(vs: Int, fs: Int): Int {
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, vs)
        GLES20.glAttachShader(p, fs)
        GLES20.glLinkProgram(p)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return p
    }

    private fun probeDisplaySize(uri: Uri): Pair<Int, Int> {
        return try {
            MediaMetadataRetriever().use { r ->
                r.setDataSource(context, uri)
                val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                if (rot == 90 || rot == 270) h to w else w to h
            }
        } catch (_: Exception) {
            0 to 0
        }
    }
}
