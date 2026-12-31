package com.klvw.wallpaper.service.renderer

import android.content.Context
import android.graphics.SurfaceTexture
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
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.klvw.wallpaper.data.model.ImageGrid
import com.klvw.wallpaper.data.model.VideoGridStagger
import com.klvw.wallpaper.data.model.VideoMinPlayHold
import com.klvw.wallpaper.data.model.VideoSharpnessMode
import com.klvw.wallpaper.data.model.WallpaperScaleMode
import com.klvw.wallpaper.data.prefs.MediaDisplayOverride
import com.klvw.wallpaper.data.prefs.MediaDisplayOverrideStore
import com.klvw.wallpaper.util.DisplayUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Multi-cell video wallpaper: N ExoPlayers → N OES SurfaceTextures → one GLES composite.
 * Falls through to caller (single [VideoRenderer]) if EGL/player setup fails.
 *
 * Memory note: each cell opens a HW decoder (OES size alone does not shrink codec alloc).
 * We disable audio, shrink Exo buffers, cap OES to cell pixels, and stagger prepare
 * asynchronously so [load] does not block the wallpaper collect path for N×decode warm-up.
 */
class VideoGridRenderer(
    private val context: Context,
    private val displayUtils: DisplayUtils
) {
    private val generation = AtomicInteger(0)
    /** Bumps on in-place cell swaps so stale staggered setMediaItem posts are dropped. */
    private val swapGeneration = AtomicInteger(0)

    private var surfaceHolder: SurfaceHolder? = null
    private var intentionalRelease = false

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

    private var scaleMode: WallpaperScaleMode = WallpaperScaleMode.FILL
    private var sharpnessMode: VideoSharpnessMode = VideoSharpnessMode.STANDARD
    private var rotateMismatchEnabled = false
    private var rotateMismatchCw = true
    private var overrides: Map<String, MediaDisplayOverride> = emptyMap()
    private var playOnce = false
    private var onPlaybackEnded: (() -> Unit)? = null
    private val playOnceEnded = AtomicBoolean(false)
    /** Wall-clock start of this grid group (10s min-hold before play-once advance). */
    @Volatile private var sourceStartedElapsedMs = 0L
    /**
     * Lead ENDED before hold elapsed → seamless pad; cut whole group when hold expires
     * (mid-loop OK). Non-lead short cells also seamless-loop so they never freeze.
     */
    private val shortPadActive = AtomicBoolean(false)
    private var holdCutRunnable: Runnable? = null
    /**
     * After lead [replaceCellMedia] / restart, ignore STATE_ENDED until the new item reaches
     * READY/BUFFERING. Exo often emits a spurious ENDED for the previous item on setMediaItem;
     * clearing via handler.post alone can race and still eat [playOnceEnded].
     */
    private val awaitReadyAfterLeadReplace = AtomicBoolean(false)
    /**
     * When true, new/staggered cell starts stay paused ([playWhenReady]=false).
     * Prevents delayed [startCellPlayer] from undoing an earlier [pause].
     */
    private val playbackPaused = AtomicBoolean(false)
    /** Global decoder start/swap stagger (shared home+lock preference). */
    private var staggerMs: Long = VideoGridStagger.DEFAULT_MS
    /** True when the peer screen also runs a video grid — clamp OES harder. */
    private var dualPressure = false

    private var screenW = 0
    private var screenH = 0
    private var cols = 2
    private var rows = 2

    private var cells: List<Cell> = emptyList()
    private var usingGlPath = false

    private val mvpMatrix = FloatArray(16)
    private val texMatrix = FloatArray(16)
    private val dirty = AtomicBoolean(false)

    private class Cell(
        var uri: Uri,
        var player: ExoPlayer? = null,
        var surfaceTexture: SurfaceTexture? = null,
        var decoderSurface: Surface? = null,
        var texId: Int = 0,
        var videoW: Int = 0,
        var videoH: Int = 0,
        var rotateDegreesCw: Int = 0,
        val stMatrix: FloatArray = FloatArray(16),
        val frameAvailable: AtomicBoolean = AtomicBoolean(false)
    )

    companion object {
        private const val TAG = "KLVW-VideoGrid"

        /** Same media identity for in-place skip (trim + decode-normalized string). */
        fun sameMediaUri(a: Uri, b: Uri): Boolean {
            if (a == b) return true
            val sa = a.toString().trim()
            val sb = b.toString().trim()
            if (sa == sb) return true
            return try {
                Uri.decode(sa) == Uri.decode(sb)
            } catch (_: Exception) {
                false
            }
        }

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

        private fun extraRotateMatrix(degreesCw: Int): FloatArray? =
            when (((degreesCw % 360) + 360) % 360) {
                90 -> EXTRA_ROTATE_90_CW
                180 -> EXTRA_ROTATE_180_CW
                270 -> EXTRA_ROTATE_270_CW
                else -> null
            }
    }

    /**
     * @throws IllegalStateException when GL path cannot start (caller should fall back to single video).
     */
    fun load(
        cellUris: List<String>,
        gridSize: Int,
        holder: SurfaceHolder,
        scaleMode: WallpaperScaleMode = WallpaperScaleMode.FILL,
        rotateMismatchEnabled: Boolean = false,
        rotateMismatchCw: Boolean = true,
        sharpnessMode: VideoSharpnessMode = VideoSharpnessMode.STANDARD,
        overrides: Map<String, MediaDisplayOverride> = emptyMap(),
        playOnce: Boolean = false,
        onPlaybackEnded: (() -> Unit)? = null,
        staggerMs: Long = VideoGridStagger.DEFAULT_MS,
        dualPressure: Boolean = false
    ) {
        release()
        intentionalRelease = false
        val gen = generation.incrementAndGet()
        surfaceHolder = holder
        this.scaleMode = scaleMode
        this.sharpnessMode = sharpnessMode
        this.rotateMismatchEnabled = rotateMismatchEnabled
        this.rotateMismatchCw = rotateMismatchCw
        this.overrides = overrides
        this.playOnce = playOnce
        this.onPlaybackEnded = onPlaybackEnded
        this.staggerMs = VideoGridStagger.normalize(staggerMs)
        this.dualPressure = dualPressure
        playOnceEnded.set(false)
        awaitReadyAfterLeadReplace.set(false)
        // release() already cancelShortPad(); clock starts for this load.
        sourceStartedElapsedMs = SystemClock.elapsedRealtime()

        val size = ImageGrid.normalizeSize(gridSize)
        val (c, r) = ImageGrid.colsRows(size)
        cols = c
        rows = r
        val need = c * r
        val uris = cellUris.map { it.trim() }.filter { it.isNotEmpty() }
        require(uris.isNotEmpty()) { "video grid cells empty" }
        val resolved = List(need) { i -> uris[i % uris.size] }

        val metrics = displayUtils.getScreenMetrics()
        val frame = holder.surfaceFrame
        screenW = if (frame.width() > 0) frame.width() else metrics.widthPx
        screenH = if (frame.height() > 0) frame.height() else metrics.heightPx

        // Defer MediaMetadataRetriever probes — N×probe at once spikes memory before decoders.
        cells = resolved.map { uriStr -> Cell(uri = Uri.parse(uriStr)) }

        val thread = HandlerThread("KLVW-VideoGridGL").also { it.start() }
        glThread = thread
        val handler = Handler(thread.looper)
        glHandler = handler

        var err: Throwable? = null
        val done = java.util.concurrent.CountDownLatch(1)
        handler.post {
            try {
                if (gen != generation.get()) return@post
                setupEgl(holder)
                setupGlProgramOnly()
                val cellW = (screenW / cols).coerceAtLeast(1)
                val cellH = (screenH / rows).coerceAtLeast(1)
                val (bufW, bufH) = resolveOesBufferSize(
                    sharpnessMode, cellW, cellH, cells.size, dualPressure
                )
                Log.i(
                    TAG,
                    "grid ${cols}x${rows} egl=${screenW}x${screenH} cell=${cellW}x${cellH} " +
                        "oes=${bufW}x${bufH} stagger=${staggerMs}ms dual=$dualPressure"
                )
                // Phase 1: GL surfaces only — unblock [load] quickly so wallpaper collect
                // does not sit on IO while N codecs warm (that race often double-allocates).
                for (cell in cells) {
                    if (gen != generation.get()) return@post
                    cell.rotateDegreesCw = MediaDisplayOverrideStore.resolveRotateDegreesCw(
                        MediaDisplayOverrideStore.rotateOverrideOf(cell.uri.toString(), overrides),
                        cell.videoW.coerceAtLeast(1),
                        cell.videoH.coerceAtLeast(1),
                        cellW,
                        cellH,
                        rotateMismatchEnabled,
                        rotateMismatchCw
                    )
                    val texIds = IntArray(1)
                    GLES20.glGenTextures(1, texIds, 0)
                    cell.texId = texIds[0]
                    GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cell.texId)
                    GLES20.glTexParameteri(
                        GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR
                    )
                    GLES20.glTexParameteri(
                        GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR
                    )
                    GLES20.glTexParameteri(
                        GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE
                    )
                    GLES20.glTexParameteri(
                        GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE
                    )
                    val st = SurfaceTexture(cell.texId).also { cell.surfaceTexture = it }
                    st.setDefaultBufferSize(bufW, bufH)
                    st.setOnFrameAvailableListener({
                        cell.frameAvailable.set(true)
                        dirty.set(true)
                        handler.post { if (gen == generation.get()) drainAndDraw() }
                    }, handler)
                    cell.decoderSurface = Surface(st)
                }
                usingGlPath = true
            } catch (t: Throwable) {
                err = t
                Log.e(TAG, "grid setup failed", t)
                releaseGlAndPlayersOnThread()
            } finally {
                done.countDown()
            }
            if (err != null || !usingGlPath || gen != generation.get()) return@post

            // Phase 2: stagger ExoPlayers off the await path (no Thread.sleep).
            val cellW = (screenW / cols).coerceAtLeast(1)
            val cellH = (screenH / rows).coerceAtLeast(1)
            val step = staggerMs
            cells.forEachIndexed { index, cell ->
                handler.postDelayed({
                    if (gen != generation.get() || intentionalRelease) return@postDelayed
                    try {
                        startCellPlayer(cell, cellW, cellH, gen, handler, isLead = index == 0)
                    } catch (t: Throwable) {
                        Log.e(TAG, "cell player failed index=$index", t)
                        // Leave other cells; wallpaper stays up with partial grid.
                    }
                }, index * step)
            }
        }
        done.await(8, java.util.concurrent.TimeUnit.SECONDS)
        if (err != null || !usingGlPath) {
            release()
            throw IllegalStateException("VideoGridRenderer setup failed", err)
        }
    }

    /**
     * Same grid layout + warmed players: swap media in place (staggered) instead of
     * tearing down EGL / N codecs. Returns false when a full [load] is required.
     */
    fun tryUpdateCells(
        cellUris: List<String>,
        gridSize: Int,
        scaleMode: WallpaperScaleMode = this.scaleMode,
        rotateMismatchEnabled: Boolean = this.rotateMismatchEnabled,
        rotateMismatchCw: Boolean = this.rotateMismatchCw,
        sharpnessMode: VideoSharpnessMode = this.sharpnessMode,
        overrides: Map<String, MediaDisplayOverride> = this.overrides,
        playOnce: Boolean = this.playOnce,
        onPlaybackEnded: (() -> Unit)? = this.onPlaybackEnded,
        staggerMs: Long = this.staggerMs,
        dualPressure: Boolean = this.dualPressure
    ): Boolean {
        if (!usingGlPath || intentionalRelease) return false
        // OES default buffer was sized for sharpness / dual pressure — rebuild if either changes.
        if (sharpnessMode != this.sharpnessMode) return false
        if (dualPressure != this.dualPressure) return false
        val size = ImageGrid.normalizeSize(gridSize)
        val (c, r) = ImageGrid.colsRows(size)
        if (c != cols || r != rows || cells.size != c * r) return false
        // Surfaces must exist. Players may still be warming via stagger — updating
        // [Cell.uri] is enough for pending startCellPlayer; do NOT force full rebuild
        // (that race made unlock/timer advances look like a no-op after 1.5s stagger).
        if (cells.any { it.decoderSurface == null }) return false
        val uris = cellUris.map { it.trim() }.filter { it.isNotEmpty() }
        if (uris.isEmpty()) return false
        val resolved = List(cells.size) { i -> uris[i % uris.size] }
        val newUris = resolved.map { Uri.parse(it) }
        val handler = glHandler ?: return false
        val gen = generation.get()

        this.scaleMode = scaleMode
        this.rotateMismatchEnabled = rotateMismatchEnabled
        this.rotateMismatchCw = rotateMismatchCw
        this.overrides = overrides
        this.playOnce = playOnce
        this.onPlaybackEnded = onPlaybackEnded
        this.staggerMs = VideoGridStagger.normalize(staggerMs)
        playOnceEnded.set(false)

        val cellW = (screenW / cols).coerceAtLeast(1)
        val cellH = (screenH / rows).coerceAtLeast(1)
        val step = this.staggerMs
        // Only cells that already have a player need an explicit media swap.
        // Not-yet-started cells pick up the new URI from the pending startCellPlayer.
        val changeIndexes = ArrayList<Int>(cells.size)
        var pendingStartsUpdated = 0
        cells.forEachIndexed { index, cell ->
            val newUri = newUris[index]
            if (sameMediaUri(cell.uri, newUri)) {
                cell.uri = newUri // normalize encoded/trimmed form without re-prepare
                // Still refresh repeat mode for play-once toggles; keep decoder warm.
                try {
                    cell.player?.repeatMode =
                        if (playOnce) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
                } catch (_: Exception) {
                }
            } else {
                cell.uri = newUri
                if (cell.player != null) {
                    changeIndexes.add(index)
                } else {
                    pendingStartsUpdated++
                }
            }
        }
        if (changeIndexes.isEmpty()) {
            Log.i(
                TAG,
                "in-place skip swap (same or pending-start only) " +
                    "pendingUriUpdates=$pendingStartsUpdated/${cells.size}"
            )
            // Same URIs while lead already ENDED: no new ENDED will fire — restart lead
            // so play-once can complete again (avoids latch stuck after a no-op apply).
            restartLeadIfPlayOnceEnded()
            return true
        }
        // New group: restart the 10s source hold clock.
        cancelShortPad()
        sourceStartedElapsedMs = SystemClock.elapsedRealtime()
        val swapId = swapGeneration.incrementAndGet()
        changeIndexes.forEachIndexed { delayIndex, index ->
            val cell = cells[index]
            handler.postDelayed({
                if (intentionalRelease ||
                    gen != generation.get() ||
                    swapId != swapGeneration.get()
                ) {
                    return@postDelayed
                }
                try {
                    replaceCellMedia(cell, cellW, cellH, gen, handler, isLead = index == 0)
                } catch (t: Throwable) {
                    Log.e(TAG, "cell swap failed index=$index", t)
                }
            }, delayIndex * step)
        }
        Log.i(
            TAG,
            "in-place swap cells=${changeIndexes.size}/${cells.size} " +
                "pendingUri=$pendingStartsUpdated stagger=${step}ms"
        )
        return true
    }

    private fun replaceCellMedia(
        cell: Cell,
        cellW: Int,
        cellH: Int,
        gen: Int,
        handler: Handler,
        isLead: Boolean
    ) {
        val player = cell.player
        if (player == null) {
            startCellPlayer(cell, cellW, cellH, gen, handler, isLead = isLead)
            return
        }
        // Reuse decoder instance where possible — avoid stop()/release of the player.
        // Lead only: arm await-READY so a spurious old-item ENDED cannot latch play-once.
        if (isLead) {
            awaitReadyAfterLeadReplace.set(true)
            playOnceEnded.set(false)
        }
        try {
            player.repeatMode = if (playOnce) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
            player.setMediaItem(MediaItem.fromUri(cell.uri), 0L)
            player.prepare()
            player.playWhenReady = !playbackPaused.get()
        } catch (t: Throwable) {
            if (isLead) awaitReadyAfterLeadReplace.set(false)
            throw t
        }
    }

    private fun startCellPlayer(
        cell: Cell,
        cellW: Int,
        cellH: Int,
        gen: Int,
        handler: Handler,
        isLead: Boolean
    ) {
        if (cell.player != null) return
        val surface = cell.decoderSurface ?: return
        // Do NOT setMaxVideoSize — local progressive files have one track; capping can
        // deselect video entirely and trigger error/retry churn that worsens LMK.
        val selector = DefaultTrackSelector(context).apply {
            parameters = buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .build()
        }
        // One LoadControl per player (not shared) — Media3 is not multi-player safe here.
        // Keep buffers modest for N players, but not so tiny that local clips rebuffer/stutter.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs */ 2_000,
                /* maxBufferMs */ 4_000,
                /* bufferForPlaybackMs */ 750,
                /* bufferForPlaybackAfterRebufferMs */ 1_250
            )
            .build()
        val exo = ExoPlayer.Builder(context)
            .setTrackSelector(selector)
            .setLoadControl(loadControl)
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(cell.uri), 0L)
                repeatMode = if (playOnce) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
                volume = 0f
            }
        exo.setVideoSurface(surface)
        exo.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    cell.videoW = videoSize.width
                    cell.videoH = videoSize.height
                    cell.rotateDegreesCw =
                        MediaDisplayOverrideStore.resolveRotateDegreesCw(
                            MediaDisplayOverrideStore.rotateOverrideOf(
                                cell.uri.toString(), overrides
                            ),
                            cell.videoW,
                            cell.videoH,
                            cellW,
                            cellH,
                            rotateMismatchEnabled,
                            rotateMismatchCw
                        )
                    dirty.set(true)
                    handler.post { if (gen == generation.get()) drainAndDraw() }
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (intentionalRelease || !playOnce) return
                if (isLead) {
                    if (playbackState == Player.STATE_READY ||
                        playbackState == Player.STATE_BUFFERING
                    ) {
                        if (awaitReadyAfterLeadReplace.compareAndSet(true, false)) {
                            playOnceEnded.set(false)
                        }
                    }
                    if (awaitReadyAfterLeadReplace.get()) return
                }
                if (playbackState != Player.STATE_ENDED) return
                // Every cell: short clips must seamless-loop (no freeze on last frame).
                if (VideoMinPlayHold.stillHolding(sourceStartedElapsedMs)) {
                    enterCellShortPad(cell)
                    if (isLead) {
                        shortPadActive.set(true)
                        scheduleHoldCut(gen)
                    }
                    return
                }
                if (isLead) {
                    notifyPlayOnceEnded(gen)
                } else {
                    // Hold met, waiting for lead/group swap — keep non-lead alive.
                    enterCellShortPad(cell)
                }
            }
        })
        exo.prepare()
        exo.playWhenReady = !playbackPaused.get()
        cell.player = exo
    }

    /** Deliver on main looper (same as [VideoRenderer]) so Engine can launch work safely. */
    private fun notifyPlayOnceEnded(gen: Int) {
        if (!playOnce || intentionalRelease) return
        if (awaitReadyAfterLeadReplace.get()) return
        deliverPlayOnceEnded(gen)
    }

    /**
     * Hold-cut path must not be swallowed by [awaitReadyAfterLeadReplace]
     * (otherwise short-pad timer fires once and never advances).
     */
    private fun forceNotifyPlayOnceEnded(gen: Int) {
        if (!playOnce || intentionalRelease) return
        awaitReadyAfterLeadReplace.set(false)
        deliverPlayOnceEnded(gen)
    }

    private fun deliverPlayOnceEnded(gen: Int) {
        if (gen != generation.get()) return
        if (!playOnceEnded.compareAndSet(false, true)) return
        cancelShortPad()
        val cb = onPlaybackEnded ?: return
        Handler(Looper.getMainLooper()).post {
            if (gen != generation.get() || intentionalRelease) return@post
            try {
                cb()
            } catch (_: Throwable) {
            }
        }
    }

    /** Same-URI no-op while lead already ENDED — pad so play-once can finish. */
    private fun restartLeadIfPlayOnceEnded() {
        if (!playOnce || intentionalRelease) return
        val lead = cells.firstOrNull() ?: return
        val ended = try {
            lead.player?.playbackState == Player.STATE_ENDED
        } catch (_: Exception) {
            false
        }
        if (!ended) return
        padLeadForMinHold()
    }

    /**
     * Seamless lead loop without resetting the group min-hold clock.
     * Arms hold-cut only while local hold remains (no rem=0 re-notify spin).
     */
    fun restartLeadFromStartForMinHold() {
        if (intentionalRelease) return
        padLeadForMinHold()
    }

    private fun padLeadForMinHold() {
        val lead = cells.firstOrNull() ?: return
        enterCellShortPad(lead)
        shortPadActive.set(true)
        if (VideoMinPlayHold.stillHolding(sourceStartedElapsedMs)) {
            scheduleHoldCut(generation.get())
        }
    }

    /** Seamless loop one cell (REPEAT_ONE + seek 0) — no last-frame freeze. */
    private fun enterCellShortPad(cell: Cell) {
        if (intentionalRelease) return
        val player = cell.player ?: return
        playOnceEnded.set(false)
        try {
            player.repeatMode = Player.REPEAT_MODE_ONE
            player.seekTo(0L)
            player.playWhenReady = !playbackPaused.get()
        } catch (_: Exception) {
        }
    }

    private fun scheduleHoldCut(gen: Int) {
        val handler = glHandler ?: Handler(Looper.getMainLooper())
        holdCutRunnable?.let { handler.removeCallbacks(it) }
        val rem = VideoMinPlayHold.remainingMs(sourceStartedElapsedMs)
        val r = Runnable {
            if (intentionalRelease || gen != generation.get()) return@Runnable
            if (!playOnce || !shortPadActive.get()) return@Runnable
            forceNotifyPlayOnceEnded(gen)
        }
        holdCutRunnable = r
        if (rem <= 0L) handler.post(r) else handler.postDelayed(r, rem)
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

    /**
     * Per-cell OES buffer: never exceed cell pixels; clamp harder when many cells
     * or when home+lock video grids are both likely active ([dualPressure]).
     * Note: HW decoder may still allocate near source resolution — this mainly caps GPU side.
     */
    private fun resolveOesBufferSize(
        mode: VideoSharpnessMode,
        cellW: Int,
        cellH: Int,
        cellCount: Int,
        dualPressure: Boolean
    ): Pair<Int, Int> {
        val cw = cellW.coerceAtLeast(1)
        val ch = cellH.coerceAtLeast(1)
        val baseEdge = when (mode) {
            VideoSharpnessMode.POWER -> 480
            VideoSharpnessMode.STANDARD -> 540
            VideoSharpnessMode.QUALITY -> 720
        }
        // 4/6/8 cells: keep each OES smaller — multi-decoder is the LMK driver.
        val tierCap = when {
            cellCount >= 8 -> 360
            cellCount >= 6 -> 420
            cellCount >= 4 -> 480
            else -> Int.MAX_VALUE
        }
        // Dual open: step down one more tier instead of auto-raising stagger.
        val dualCap = if (dualPressure) {
            when {
                cellCount >= 8 -> 288
                cellCount >= 6 -> 320
                cellCount >= 4 -> 360
                else -> 480
            }
        } else {
            Int.MAX_VALUE
        }
        val maxEdge = min(baseEdge, min(tierCap, dualCap))
        val longEdge = max(cw, ch)
        if (longEdge <= maxEdge) return cw to ch
        val scale = maxEdge.toFloat() / longEdge.toFloat()
        return max(1, (cw * scale).toInt()) to max(1, (ch * scale).toInt())
    }

    fun pause() {
        playbackPaused.set(true)
        glHandler?.post {
            cells.forEach { try { it.player?.pause() } catch (_: Exception) {} }
        }
    }

    fun resume() {
        playbackPaused.set(false)
        glHandler?.post {
            cells.forEach { try { it.player?.play() } catch (_: Exception) {} }
        }
    }

    fun detachSurface() {
        glHandler?.post {
            cells.forEach { try { it.player?.clearVideoSurface() } catch (_: Exception) {} }
            if (eglSurf != EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(
                    display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
                )
                EGL14.eglDestroySurface(display, eglSurf)
                eglSurf = EGL14.EGL_NO_SURFACE
            }
        }
    }

    fun surfaceChanged(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        glHandler?.post {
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
                dirty.set(true)
                drainAndDraw()
            } catch (_: Throwable) {
            }
        }
    }

    fun release() {
        intentionalRelease = true
        playbackPaused.set(false)
        cancelShortPad()
        generation.incrementAndGet()
        swapGeneration.incrementAndGet()
        onPlaybackEnded = null
        playOnceEnded.set(false)
        awaitReadyAfterLeadReplace.set(false)
        val handler = glHandler
        val thread = glThread
        glHandler = null
        glThread = null
        surfaceHolder = null
        usingGlPath = false
        if (handler != null && thread != null && thread.isAlive) {
            // Drop staggered startCellPlayer callbacks before teardown.
            handler.removeCallbacksAndMessages(null)
            handler.post {
                releaseGlAndPlayersOnThread()
                thread.quitSafely()
            }
        } else {
            releaseGlAndPlayersQuick()
        }
        cells = emptyList()
    }

    suspend fun releaseSuspending() {
        intentionalRelease = true
        playbackPaused.set(false)
        cancelShortPad()
        generation.incrementAndGet()
        swapGeneration.incrementAndGet()
        onPlaybackEnded = null
        playOnceEnded.set(false)
        awaitReadyAfterLeadReplace.set(false)
        val handler = glHandler
        val thread = glThread
        glHandler = null
        glThread = null
        surfaceHolder = null
        usingGlPath = false
        if (handler == null || thread == null || !thread.isAlive) {
            releaseGlAndPlayersQuick()
            delay(32)
            cells = emptyList()
            return
        }
        handler.removeCallbacksAndMessages(null)
        suspendCancellableCoroutine { cont ->
            val posted = handler.post {
                try {
                    releaseGlAndPlayersOnThread()
                } finally {
                    thread.quitSafely()
                    if (cont.isActive) cont.resume(Unit)
                }
            }
            if (!posted && cont.isActive) {
                releaseGlAndPlayersQuick()
                thread.quitSafely()
                cont.resume(Unit)
            }
        }
        withContext(Dispatchers.IO) {
            try { thread.join(2000) } catch (_: InterruptedException) {}
        }
        delay(32)
        cells = emptyList()
    }

    private fun releaseGlAndPlayersQuick() {
        cells.forEach { cell ->
            try { cell.player?.stop() } catch (_: Exception) {}
            try { cell.player?.clearVideoSurface() } catch (_: Exception) {}
            try { cell.player?.release() } catch (_: Exception) {}
            cell.player = null
            try { cell.decoderSurface?.release() } catch (_: Exception) {}
            cell.decoderSurface = null
            try { cell.surfaceTexture?.release() } catch (_: Exception) {}
            cell.surfaceTexture = null
        }
        // GL objects may already be gone if no context — best-effort.
        releaseEglOnly()
    }

    private fun releaseGlAndPlayersOnThread() {
        cells.forEach { cell ->
            try { cell.player?.stop() } catch (_: Exception) {}
            try { cell.player?.clearVideoSurface() } catch (_: Exception) {}
            try { cell.player?.release() } catch (_: Exception) {}
            cell.player = null
            try { cell.decoderSurface?.release() } catch (_: Exception) {}
            cell.decoderSurface = null
            try { cell.surfaceTexture?.release() } catch (_: Exception) {}
            cell.surfaceTexture = null
            if (cell.texId != 0) {
                try { GLES20.glDeleteTextures(1, intArrayOf(cell.texId), 0) } catch (_: Exception) {}
                cell.texId = 0
            }
        }
        if (prog != 0) {
            try { GLES20.glDeleteProgram(prog) } catch (_: Exception) {}
            prog = 0
        }
        releaseEglOnly()
        usingGlPath = false
    }

    private fun releaseEglOnly() {
        if (eglSurf != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(
                display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
            )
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
        syncScreenSizeFromEgl()
    }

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

    private fun setupGlProgramOnly() {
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
    }

    private fun drainAndDraw() {
        if (!usingGlPath) return
        if (display == EGL14.EGL_NO_DISPLAY || eglSurf == EGL14.EGL_NO_SURFACE) return
        try {
            if (!EGL14.eglMakeCurrent(display, eglSurf, eglSurf, eglCtx)) return
            for (cell in cells) {
                if (cell.frameAvailable.compareAndSet(true, false)) {
                    try {
                        cell.surfaceTexture?.updateTexImage()
                        cell.surfaceTexture?.getTransformMatrix(cell.stMatrix)
                    } catch (_: Throwable) {
                    }
                }
            }
            dirty.set(false)
            drawAllCells()
            EGL14.eglSwapBuffers(display, eglSurf)
        } catch (_: Throwable) {
        }
    }

    private fun drawAllCells() {
        val sw = screenW.coerceAtLeast(1)
        val sh = screenH.coerceAtLeast(1)
        val cellWBase = sw / cols
        val cellHBase = sh / rows
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(prog)

        cells.forEachIndexed { i, cell ->
            if (cell.texId == 0) return@forEachIndexed
            val col = i % cols
            val row = i / cols
            val left = col * cellWBase
            val top = row * cellHBase
            val right = if (col == cols - 1) sw else left + cellWBase
            val bottom = if (row == rows - 1) sh else top + cellHBase
            val cw = (right - left).coerceAtLeast(1)
            val ch = (bottom - top).coerceAtLeast(1)
            // GL viewport origin is bottom-left.
            val glY = sh - bottom
            GLES20.glViewport(left, glY, cw, ch)

            val (effW, effH) = WallpaperLayout.effectiveSize(
                cell.videoW.coerceAtLeast(1),
                cell.videoH.coerceAtLeast(1),
                cell.rotateDegreesCw
            )
            val verts = WallpaperLayout.computeVideoQuad(
                effW.toFloat(), effH.toFloat(), cw.toFloat(), ch.toFloat(), scaleMode
            )
            Matrix.setIdentityM(mvpMatrix, 0)
            val extra = extraRotateMatrix(cell.rotateDegreesCw)
            if (extra != null) {
                Matrix.multiplyMM(texMatrix, 0, extra, 0, cell.stMatrix, 0)
            } else {
                System.arraycopy(cell.stMatrix, 0, texMatrix, 0, 16)
            }

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cell.texId)
            GLES20.glUniform1i(samplerUniform, 0)
            GLES20.glUniformMatrix4fv(mvpUniform, 1, false, mvpMatrix, 0)
            GLES20.glUniformMatrix4fv(stUniform, 1, false, texMatrix, 0)

            val buf = ByteBuffer.allocateDirect(verts.size * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer()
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
        GLES20.glViewport(0, 0, sw, sh)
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

}
