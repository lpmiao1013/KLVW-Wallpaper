package com.klvw.wallpaper.service

import android.app.KeyguardManager
import android.app.WallpaperColors
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import com.klvw.wallpaper.data.model.FolderType
import com.klvw.wallpaper.data.model.ImageGrid
import com.klvw.wallpaper.data.model.VideoMinPlayHold
import com.klvw.wallpaper.data.model.VideoSharpnessMode
import com.klvw.wallpaper.data.model.WallpaperScaleMode
import com.klvw.wallpaper.data.model.WallpaperTarget
import com.klvw.wallpaper.data.prefs.MediaDisplayOverrideStore
import com.klvw.wallpaper.data.prefs.SettingsPreferences
import com.klvw.wallpaper.service.renderer.EGLImageRenderer
import com.klvw.wallpaper.service.renderer.VideoGridRenderer
import com.klvw.wallpaper.service.renderer.VideoPlaybackPositions
import com.klvw.wallpaper.service.renderer.VideoRenderer
import com.klvw.wallpaper.util.DisplayUtils
import com.klvw.wallpaper.util.SharpnessLogStore
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

private data class LockCollectParams(
    val uri: String?,
    val isVideo: Boolean,
    val scale: String,
    val rotateOverride: String?,
    val rotateEn: Boolean,
    val rotateCw: Boolean,
    val sharpness: String,
    val playOnce: Boolean,
    val videoGridMode: String,
    val videoGridSize: Int,
    val videoGridCells: List<String>,
    val overrides: Map<String, com.klvw.wallpaper.data.prefs.MediaDisplayOverride>,
    val staggerMs: Long,
    val dualPressure: Boolean
)

@AndroidEntryPoint
class KLVWallpaperServiceLock : WallpaperService() {

    @Inject lateinit var prefs: SettingsPreferences
    @Inject lateinit var displayUtils: DisplayUtils
    @Inject lateinit var sharpnessLogStore: SharpnessLogStore
    @Inject lateinit var mediaDisplayOverrides: MediaDisplayOverrideStore
    @Inject lateinit var folderRepository: com.klvw.wallpaper.data.repository.FolderRepository
    @Inject lateinit var wallpaperRepository: com.klvw.wallpaper.data.repository.WallpaperRepository
    @Inject lateinit var shuffleHistoryManager: com.klvw.wallpaper.data.prefs.ShuffleHistoryManager
    @Inject lateinit var scheduleManager: com.klvw.wallpaper.schedule.ScheduleManager
    @Inject lateinit var videoGridApplier: com.klvw.wallpaper.data.repository.VideoGridApplier

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreateEngine(): Engine {
        serviceScope.launch { prefs.setLockServiceActivated(true) }
        return KLVWallpaperEngineLock()
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.launch { prefs.setLockServiceActivated(false) }
        serviceScope.cancel()
    }

    inner class KLVWallpaperEngineLock : Engine() {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private var collectorJob: Job? = null
        private var colorJob: Job? = null
        private var imageRenderer: EGLImageRenderer? = null
        private var videoRenderer: VideoRenderer? = null
        private var videoGridRenderer: VideoGridRenderer? = null
        private var isVideo = false
        private var forceIconColor: String = "auto"
        private var computedWallpaperColors: WallpaperColors? = null
        private var resizeJob: Job? = null
        private var advanceJob: Job? = null
        private var lastSurfaceW = 0
        private var lastSurfaceH = 0
        @Volatile private var lastUri: String? = null
        @Volatile private var lastScaleMode: WallpaperScaleMode = WallpaperScaleMode.FILL
        @Volatile private var lastRotateOverride: String? = null
        @Volatile private var lastRotateEn = false
        @Volatile private var lastRotateCw = true
        /** Prefer OEM [onVisibilityChanged]; fall back to keyguard/screen when unreliable. */
        @Volatile private var oemVisibilityKnown = false
        @Volatile private var oemVisible = false

        private val screenVisibilityReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        if (isVideo) {
                            videoRenderer?.pause()
                            videoGridRenderer?.pause()
                        }
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        // Unlocked to home — force pause. Drop OEM latch so a later
                        // re-lock can resume via keyguard fallback until OEM reports again.
                        if (isVideo) {
                            oemVisibilityKnown = false
                            oemVisible = false
                            videoRenderer?.pause()
                            videoGridRenderer?.pause()
                        }
                    }
                    Intent.ACTION_SCREEN_ON -> applyLockPlaybackVisibility()
                }
            }
        }

        private val userStartReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != VideoPlaybackPositions.ACTION_USER_START) return
                val uri = intent.getStringExtra(VideoPlaybackPositions.EXTRA_URI) ?: return
                if (uri != lastUri || !isVideo) return
                val pos = intent.getLongExtra(VideoPlaybackPositions.EXTRA_POSITION_MS, -1L)
                if (pos < 0L) return
                videoRenderer?.seekToUserStart(pos)
            }
        }

        private val syntheticWhiteColors by lazy {
            Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                .also { it.eraseColor(Color.WHITE) }
                .let { bmp -> WallpaperColors.fromBitmap(bmp).also { bmp.recycle() } }
        }
        private val syntheticBlackColors by lazy {
            Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                .also { it.eraseColor(Color.BLACK) }
                .let { bmp -> WallpaperColors.fromBitmap(bmp).also { bmp.recycle() } }
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            registerReceiver(
                screenVisibilityReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                },
                Context.RECEIVER_NOT_EXPORTED
            )
            registerReceiver(
                userStartReceiver,
                IntentFilter(VideoPlaybackPositions.ACTION_USER_START),
                Context.RECEIVER_NOT_EXPORTED
            )
            // Seed with persisted value so the very first onComputeColors() call is correct.
            prefs.lockWallpaperIsLightCache.value?.let { isLight ->
                computedWallpaperColors = if (isLight) syntheticWhiteColors else syntheticBlackColors
            }
            startCollecting(holder)
            startColorCollecting()
        }

        private fun startColorCollecting() {
            colorJob?.cancel()
            colorJob = scope.launch {
                prefs.forceIconColor.collect { color ->
                    forceIconColor = color
                    notifyColorsChanged()
                }
            }
        }

        private fun loadColorsAsync(uri: Uri, isVideo: Boolean) {
            scope.launch {
                try {
                    val result: Pair<Boolean, WallpaperColors>? = withContext(Dispatchers.IO) {
                        val bitmap = if (isVideo) {
                            MediaMetadataRetriever().use { r ->
                                r.setDataSource(applicationContext, uri)
                                r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            }
                        } else {
                            val opts = BitmapFactory.Options().apply { inSampleSize = 16 }
                            applicationContext.contentResolver.openInputStream(uri)
                                ?.use { BitmapFactory.decodeStream(it, null, opts) }
                        }
                        bitmap?.let { bmp ->
                            try {
                                val topH = (bmp.height * 0.6f).toInt().coerceAtLeast(1)
                                val topBmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, topH)
                                val light = isLightBitmap(topBmp)
                                topBmp.recycle()
                                light to (if (light) syntheticWhiteColors else syntheticBlackColors)
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                    if (result != null) {
                        val (isLight, colors) = result
                        computedWallpaperColors = colors
                        prefs.setLockWallpaperIsLightCache(isLight)
                    }
                    if (forceIconColor == "auto") notifyColorsChanged()
                } catch (_: Throwable) {}
            }
        }

        override fun onComputeColors(): WallpaperColors = when (forceIconColor) {
            "dark"  -> syntheticWhiteColors
            "light" -> syntheticBlackColors
            else    -> computedWallpaperColors ?: syntheticBlackColors
        }

        private fun startCollecting(holder: SurfaceHolder) {
            collectorJob?.cancel()
            collectorJob = scope.launch {
                combine(
                    combine(
                        prefs.lockWallpaperState,
                        prefs.wallpaperScaleMode,
                        mediaDisplayOverrides.overrides,
                        prefs.videoPlayOnceEnabled
                    ) { state, scale, ov, playOnceGlobal ->
                        arrayOf(state, scale, ov, playOnceGlobal)
                    },
                    combine(
                        prefs.effectiveVideoGridModeFlow(WallpaperTarget.LOCK),
                        prefs.lockVideoGridSize,
                        prefs.lockVideoGridCellUris
                    ) { mode, size, cells ->
                        Triple(mode, size, cells)
                    },
                    combine(
                        prefs.rotateMismatchEnabled,
                        prefs.rotateMismatchCw,
                        prefs.videoSharpnessMode,
                        prefs.videoGridStaggerMs
                    ) { rotateEn, rotateCw, sharpness, stagger ->
                        arrayOf(rotateEn, rotateCw, sharpness, stagger)
                    },
                    prefs.effectiveVideoGridModeFlow(WallpaperTarget.HOME)
                ) { pack, grid, rotatePack, homeGridMode ->
                    @Suppress("UNCHECKED_CAST")
                    val state = pack[0] as Pair<String?, Boolean>
                    val globalScale = pack[1] as String
                    @Suppress("UNCHECKED_CAST")
                    val ov = pack[2] as Map<String, com.klvw.wallpaper.data.prefs.MediaDisplayOverride>
                    val playOnceGlobal = pack[3] as Boolean
                    val rotateEn = rotatePack[0] as Boolean
                    val rotateCw = rotatePack[1] as Boolean
                    val sharpness = rotatePack[2] as String
                    val staggerMs = rotatePack[3] as Long
                    val uri = state.first
                    val scale = MediaDisplayOverrideStore.resolveScalePref(uri, globalScale, ov)
                    val rotateOv = MediaDisplayOverrideStore.rotateOverrideOf(uri, ov)
                    val playOnce = state.second && MediaDisplayOverrideStore.resolvePlayOnce(
                        uri, playOnceGlobal, ov
                    )
                    val dualPressure = ImageGrid.isEnabled(homeGridMode)
                    LockCollectParams(
                        uri, state.second, scale, rotateOv, rotateEn, rotateCw, sharpness, playOnce,
                        grid.first, grid.second, grid.third, ov, staggerMs, dualPressure
                    )
                }.distinctUntilChanged { a, b ->
                    a.uri == b.uri &&
                        a.isVideo == b.isVideo &&
                        a.scale == b.scale &&
                        a.rotateOverride == b.rotateOverride &&
                        a.rotateEn == b.rotateEn &&
                        a.rotateCw == b.rotateCw &&
                        a.sharpness == b.sharpness &&
                        a.playOnce == b.playOnce &&
                        a.overrides == b.overrides &&
                        (
                            !a.isVideo ||
                                (
                                    a.videoGridMode == b.videoGridMode &&
                                        a.videoGridSize == b.videoGridSize &&
                                        a.videoGridCells == b.videoGridCells &&
                                        a.staggerMs == b.staggerMs &&
                                        a.dualPressure == b.dualPressure
                                    )
                            )
                }.collect { q ->
                    try {
                        resizeJob?.cancel()
                        val uri = q.uri ?: run {
                            releaseRenderersSuspending()
                            return@collect
                        }
                        isVideo = q.isVideo
                        val mode = WallpaperScaleMode.fromPref(q.scale)
                        val sharpness = VideoSharpnessMode.fromPref(q.sharpness)
                        lastUri = uri
                        lastScaleMode = mode
                        lastRotateOverride = q.rotateOverride
                        lastRotateEn = q.rotateEn
                        lastRotateCw = q.rotateCw
                        if (sharpness != VideoSharpnessMode.POWER) {
                            displayUtils.suggestDesiredWallpaperSize()
                        }
                        val frame = holder.surfaceFrame
                        val sw = if (frame.width() > 0) frame.width() else lastSurfaceW
                        val sh = if (frame.height() > 0) frame.height() else lastSurfaceH
                        if (sw > 0 && sh > 0) {
                            lastSurfaceW = sw
                            lastSurfaceH = sh
                        }
                        if (q.isVideo) {
                            // Process death / first engine attach: arm 10s hold if none yet.
                            VideoMinPlayHold.ensureStarted(WallpaperTarget.LOCK)
                            val useGrid = ImageGrid.isEnabled(q.videoGridMode) &&
                                q.videoGridCells.isNotEmpty()
                            if (useGrid) {
                                val endedCb: (() -> Unit)? =
                                    if (q.playOnce) {{ advanceAfterVideoEnded() }} else null
                                val swapped = videoGridRenderer?.tryUpdateCells(
                                    cellUris = q.videoGridCells,
                                    gridSize = q.videoGridSize,
                                    scaleMode = mode,
                                    rotateMismatchEnabled = q.rotateEn,
                                    rotateMismatchCw = q.rotateCw,
                                    sharpnessMode = sharpness,
                                    overrides = q.overrides,
                                    playOnce = q.playOnce,
                                    onPlaybackEnded = endedCb,
                                    staggerMs = q.staggerMs,
                                    dualPressure = q.dualPressure
                                ) == true
                                if (swapped) {
                                    try { videoRenderer?.releaseSuspending() } catch (_: Throwable) {}
                                    videoRenderer = null
                                    try { imageRenderer?.release() } catch (_: Throwable) {}
                                    imageRenderer = null
                                } else {
                                    releaseRenderersSuspending()
                                    val gridOk = withContext(Dispatchers.IO) {
                                        try {
                                            videoGridRenderer = VideoGridRenderer(
                                                applicationContext, displayUtils
                                            )
                                            videoGridRenderer!!.load(
                                                cellUris = q.videoGridCells,
                                                gridSize = q.videoGridSize,
                                                holder = holder,
                                                scaleMode = mode,
                                                rotateMismatchEnabled = q.rotateEn,
                                                rotateMismatchCw = q.rotateCw,
                                                sharpnessMode = sharpness,
                                                overrides = q.overrides,
                                                playOnce = q.playOnce,
                                                onPlaybackEnded = endedCb,
                                                staggerMs = q.staggerMs,
                                                dualPressure = q.dualPressure
                                            )
                                            true
                                        } catch (_: Throwable) {
                                            try { videoGridRenderer?.release() } catch (_: Throwable) {}
                                            videoGridRenderer = null
                                            false
                                        }
                                    }
                                    if (!gridOk) {
                                        videoRenderer = VideoRenderer(
                                            applicationContext, displayUtils, sharpnessLogStore
                                        )
                                        videoRenderer!!.load(
                                            Uri.parse(uri),
                                            holder,
                                            mode,
                                            q.rotateOverride,
                                            q.rotateEn,
                                            q.rotateCw,
                                            sharpness,
                                            playOnce = q.playOnce,
                                            onPlaybackEnded = endedCb
                                        )
                                    }
                                }
                            } else {
                                releaseRenderersSuspending()
                                videoRenderer = VideoRenderer(
                                    applicationContext, displayUtils, sharpnessLogStore
                                )
                                videoRenderer!!.load(
                                    Uri.parse(uri),
                                    holder,
                                    mode,
                                    q.rotateOverride,
                                    q.rotateEn,
                                    q.rotateCw,
                                    sharpness,
                                    playOnce = q.playOnce,
                                    onPlaybackEnded = if (q.playOnce) {
                                        { advanceAfterVideoEnded() }
                                    } else null
                                )
                            }
                        } else {
                            releaseRenderersSuspending()
                            imageRenderer = EGLImageRenderer(applicationContext, displayUtils)
                            imageRenderer!!.load(
                                Uri.parse(uri),
                                holder,
                                mode,
                                q.rotateOverride,
                                q.rotateEn,
                                q.rotateCw,
                                sw,
                                sh
                            )
                        }
                        if (q.isVideo) applyLockPlaybackVisibility()
                        loadColorsAsync(Uri.parse(uri), q.isVideo)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        release()
                    }
                }
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            if (width <= 0 || height <= 0) return
            if (width == lastSurfaceW && height == lastSurfaceH) return
            lastSurfaceW = width
            lastSurfaceH = height
            if (isVideo) {
                videoGridRenderer?.surfaceChanged(width, height)
                    ?: videoRenderer?.surfaceChanged(width, height)
                return
            }
            val uri = lastUri ?: return
            val mode = lastScaleMode
            val rotateOverride = lastRotateOverride
            val rotateEn = lastRotateEn
            val rotateCw = lastRotateCw
            resizeJob?.cancel()
            resizeJob = scope.launch {
                try {
                    val renderer = imageRenderer ?: return@launch
                    renderer.load(
                        Uri.parse(uri),
                        holder,
                        mode,
                        rotateOverride,
                        rotateEn,
                        rotateCw,
                        width,
                        height
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Throwable) {
                }
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            oemVisibilityKnown = true
            oemVisible = visible
            applyLockPlaybackVisibility()
        }

        /**
         * Pause lock decode when not on the lock screen.
         * Prefer OEM visibility; if never reported, fall back to screen-on + keyguard locked.
         */
        private fun applyLockPlaybackVisibility() {
            if (!isVideo) return
            val shouldPlay = if (oemVisibilityKnown) {
                oemVisible
            } else {
                val pm = applicationContext.getSystemService(PowerManager::class.java)
                val km = applicationContext.getSystemService(KeyguardManager::class.java)
                val screenOn = pm?.isInteractive != false
                val locked = km?.isKeyguardLocked == true
                screenOn && locked
            }
            if (shouldPlay) {
                videoGridRenderer?.resume()
                videoRenderer?.resume()
            } else {
                videoGridRenderer?.pause()
                videoRenderer?.pause()
            }
        }

        private fun advanceAfterVideoEnded() {
            if (advanceJob?.isActive == true) return
            advanceJob = scope.launch(Dispatchers.IO) {
                try {
                    if (!prefs.appEnabled.first()) return@launch
                    // Hold first: keep seamless loop, wait out global hold, then retry once.
                    if (!VideoMinPlayHold.allowsAdvance(WallpaperTarget.LOCK)) {
                        withContext(Dispatchers.Main) {
                            try {
                                videoGridRenderer?.restartLeadFromStartForMinHold()
                                    ?: videoRenderer?.restartFromStartForMinHold()
                            } catch (_: Throwable) {
                            }
                        }
                        delay(
                            VideoMinPlayHold.remainingMs(WallpaperTarget.LOCK).coerceAtLeast(100L)
                        )
                        if (!VideoMinPlayHold.allowsAdvance(WallpaperTarget.LOCK)) return@launch
                    }
                    // Play-once: flip manual→auto, but never bypass the 10s source hold.
                    if (videoGridApplier.tryAdvance(
                            WallpaperTarget.LOCK,
                            fromDoubleTap = true,
                            bypassMinHold = false
                        )
                    ) {
                        return@launch
                    }
                    val folderUri = scheduleManager.resolveFolderUri(
                        WallpaperTarget.LOCK, FolderType.VIDEO
                    ) ?: return@launch
                    val items = folderRepository.getItemsFromFolder(folderUri, FolderType.VIDEO)
                    val item = shuffleHistoryManager.pickNext(items, folderUri, FolderType.VIDEO)
                        ?: return@launch
                    wallpaperRepository.setWallpaper(item, WallpaperTarget.LOCK)
                } catch (_: Throwable) {
                }
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            try { unregisterReceiver(screenVisibilityReceiver) } catch (_: Exception) {}
            try { unregisterReceiver(userStartReceiver) } catch (_: Exception) {}
            advanceJob?.cancel()
            advanceJob = null
            collectorJob?.cancel()
            collectorJob = null
            resizeJob?.cancel()
            resizeJob = null
            colorJob?.cancel()
            colorJob = null
            videoRenderer?.detachSurface()
            videoGridRenderer?.detachSurface()
            release()
        }

        override fun onDestroy() {
            super.onDestroy()
            try { unregisterReceiver(screenVisibilityReceiver) } catch (_: Exception) {}
            try { unregisterReceiver(userStartReceiver) } catch (_: Exception) {}
            advanceJob?.cancel()
            advanceJob = null
            collectorJob?.cancel()
            collectorJob = null
            resizeJob?.cancel()
            resizeJob = null
            colorJob?.cancel()
            colorJob = null
            release()
            scope.cancel()
        }

        private suspend fun releaseRenderersSuspending() {
            try { imageRenderer?.release() } catch (_: Throwable) {}
            imageRenderer = null
            try { videoGridRenderer?.releaseSuspending() } catch (_: Throwable) {}
            videoGridRenderer = null
            try { videoRenderer?.releaseSuspending() } catch (_: Throwable) {}
            videoRenderer = null
            computedWallpaperColors = null
        }

        private fun release() {
            try { imageRenderer?.release() } catch (_: Throwable) {}
            imageRenderer = null
            try { videoGridRenderer?.release() } catch (_: Throwable) {}
            videoGridRenderer = null
            try { videoRenderer?.release() } catch (_: Throwable) {}
            videoRenderer = null
            computedWallpaperColors = null
        }
    }
}
