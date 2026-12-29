package com.klvw.wallpaper.ui.screens

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.size.Scale
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.klvw.wallpaper.data.model.FolderType
import com.klvw.wallpaper.data.model.ImageGrid
import com.klvw.wallpaper.data.model.WallpaperItem
import com.klvw.wallpaper.data.model.WallpaperTarget
import com.klvw.wallpaper.service.renderer.VideoPlaybackPositions
import com.klvw.wallpaper.ui.theme.SurfaceGlass
import com.klvw.wallpaper.ui.viewmodel.DeleteSourcePrep
import com.klvw.wallpaper.ui.viewmodel.MediaTab
import com.klvw.wallpaper.ui.viewmodel.WallpaperViewModel
import com.klvw.wallpaper.util.PermissionUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WallpaperPickerScreen(viewModel: WallpaperViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { picked ->
            PermissionUtils.persistDocumentPermission(context, picked)
            val displayName = picked.lastPathSegment?.substringAfterLast('/') ?: "图片"
            when (state.mediaTab) {
                MediaTab.STATIC -> viewModel.addStaticImage(picked, displayName)
                else -> {
                    val type = if (state.mediaTab == MediaTab.IMAGE) FolderType.IMAGE else FolderType.VIDEO
                    val item = WallpaperItem(picked, type, displayName, "")
                    viewModel.selectItem(item)
                }
            }
        }
    }

    val liveWallpaperLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { viewModel.dismissLiveWallpaperPrompt() }

    state.promptActivateServiceClass?.let { serviceClass ->
        LaunchedEffect(serviceClass) {
            try {
                liveWallpaperLauncher.launch(
                    Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                        putExtra(
                            WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                            ComponentName(context.packageName, serviceClass)
                        )
                    }
                )
            } catch (_: Exception) {
                viewModel.dismissLiveWallpaperPrompt()
            }
        }
    }

    state.successMessage?.let { msg ->
        LaunchedEffect(msg) {
            kotlinx.coroutines.delay(2000)
            viewModel.clearMessage()
        }
    }

    val folders = if (state.mediaTab == MediaTab.VIDEO) state.videoFolders else state.imageFolders
    var folderMenuExpanded by remember { mutableStateOf(false) }
    var previewItem by remember { mutableStateOf<WallpaperItem?>(null) }
    val imageGridModeForTarget = when (state.target) {
        WallpaperTarget.LOCK -> state.lockImageGridMode
        else -> state.homeImageGridMode
    }
    val imageGridSizeForTarget = when (state.target) {
        WallpaperTarget.LOCK -> state.lockImageGridSize
        else -> state.homeImageGridSize
    }
    val imageGridCellsForTarget = when (state.target) {
        WallpaperTarget.LOCK -> state.lockImageGridCellUris
        else -> state.homeImageGridCellUris
    }
    val videoGridModeForTarget = when (state.target) {
        WallpaperTarget.LOCK -> state.lockVideoGridMode
        else -> state.homeVideoGridMode
    }
    val videoGridSizeForTarget = when (state.target) {
        WallpaperTarget.LOCK -> state.lockVideoGridSize
        else -> state.homeVideoGridSize
    }
    val videoGridCellsForTarget = when (state.target) {
        WallpaperTarget.LOCK -> state.lockVideoGridCellUris
        else -> state.homeVideoGridCellUris
    }
    val imageGridActive = state.mediaTab == MediaTab.IMAGE && ImageGrid.isEnabled(imageGridModeForTarget)
    val videoGridActive = state.mediaTab == MediaTab.VIDEO && ImageGrid.isEnabled(videoGridModeForTarget)
    val mediaGridActive = imageGridActive || videoGridActive
    val imageGridDraftManual = when (state.target) {
        WallpaperTarget.LOCK -> state.lockImageGridDraftManual
        else -> state.homeImageGridDraftManual
    }
    val videoGridDraftManual = when (state.target) {
        WallpaperTarget.LOCK -> state.lockVideoGridDraftManual
        else -> state.homeVideoGridDraftManual
    }
    // Draft or confirmed manual — allow multi-select; rotation still follows prefs until confirm.
    val imageGridManual = imageGridActive &&
        (imageGridDraftManual || imageGridModeForTarget == ImageGrid.MODE_MANUAL)
    val videoGridManual = videoGridActive &&
        (videoGridDraftManual || videoGridModeForTarget == ImageGrid.MODE_MANUAL)
    val mediaGridManual = imageGridManual || videoGridManual
    val onItemClick = remember(viewModel, imageGridManual, videoGridManual) {
        { item: WallpaperItem ->
            when {
                imageGridManual -> {
                    viewModel.toggleImageGridCell(item.uri.toString())
                    viewModel.selectItem(item)
                }
                videoGridManual -> {
                    viewModel.toggleVideoGridCell(item.uri.toString())
                    viewModel.selectItem(item)
                }
                else -> viewModel.selectItem(item)
            }
        }
    }
    val onDeleteItem = remember(viewModel) { { item: WallpaperItem -> viewModel.removeStaticImage(item.uri) } }
    val appliedUri = when (state.target) {
        WallpaperTarget.LOCK -> state.lockAppliedUri
        else -> state.homeAppliedUri
    }
    val gridState = rememberLazyGridState()
    // Scroll to the applied item only when the visible set changes (folder/tab/target
    // load finished) — not on every carousel advance, which would jank large folders.
    LaunchedEffect(state.selectedFolderUri, state.mediaTab, state.target, state.isLoadingPreview) {
        if (state.isLoadingPreview) return@LaunchedEffect
        val uri = when (state.target) {
            WallpaperTarget.LOCK -> state.lockAppliedUri
            else -> state.homeAppliedUri
        }
        if (uri.isNullOrBlank()) return@LaunchedEffect
        val items = state.previewItems
        if (items.isEmpty()) return@LaunchedEffect
        val idx = items.indexOfFirst { it.uri.toString() == uri }
        if (idx < 0) return@LaunchedEffect
        val visible = gridState.layoutInfo.visibleItemsInfo
        val alreadyVisible = visible.any { it.index == idx }
        if (!alreadyVisible) {
            // Instant jump: animateScrollToItem across thousands of rows feels laggy.
            gridState.scrollToItem(idx)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(8.dp))

        val hasTabbar = listOf(
            state.activeHomeImageFolderUri,
            state.activeHomeVideoFolderUri,
            state.activeLockImageFolderUri,
            state.activeLockVideoFolderUri
        ).any { !it.isNullOrBlank() }
        val schemeLabel = when {
            state.presetEnabled -> "当前：预设${state.presetActiveSlot}（独立仓）"
            state.scheduleEnabled -> "当前：时段（独立仓）"
            hasTabbar -> "当前：壁纸页指定（本屏独立仓）"
            else -> "当前：默认文件夹"
        }
        Text(
            schemeLabel,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary
        )

        // Three-tab selector: Image | Static | Video
        val tabsEnabled = !state.isLoadingPreview
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(SurfaceGlass)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(MediaTab.IMAGE to "图片", MediaTab.STATIC to "静态", MediaTab.VIDEO to "视频").forEach { (tab, label) ->
                val selected = state.mediaTab == tab
                val labelColor = when {
                    selected -> MaterialTheme.colorScheme.onPrimary
                    tabsEnabled -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable(enabled = tabsEnabled && !selected) { viewModel.setMediaTab(tab) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        color = labelColor
                    )
                }
            }
        }

        // Target selector
        Text("应用到", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(WallpaperTarget.HOME to "桌面", WallpaperTarget.LOCK to "锁屏").forEach { (t, label) ->
                FilterChip(
                    selected = state.target == t,
                    onClick = { viewModel.setTarget(t) },
                    label = { Text(label) }
                )
            }
        }

        // Folder selector — only for Image and Video tabs
        if (state.mediaTab != MediaTab.STATIC && folders.isNotEmpty()) {
            val selUri = state.selectedFolderUri
            val buttonLabel = when {
                folders.size == 1 -> folders.first().displayName
                selUri == null -> "全部文件夹"
                else -> folders.find { it.uri == selUri }?.displayName ?: "选择文件夹"
            }
            val hasMultiple = folders.size > 1
            Box(modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { if (hasMultiple && tabsEnabled) folderMenuExpanded = true },
                    enabled = tabsEnabled,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(
                        buttonLabel,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (hasMultiple) {
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }
                DropdownMenu(
                    expanded = folderMenuExpanded,
                    onDismissRequest = { folderMenuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("全部文件夹") },
                        onClick = { viewModel.selectFolder(null); folderMenuExpanded = false },
                        leadingIcon = if (selUri == null) {
                            { Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)) }
                        } else null
                    )
                    HorizontalDivider()
                    folders.forEach { folder ->
                        DropdownMenuItem(
                            text = { Text(folder.displayName, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            onClick = { viewModel.selectFolder(folder.uri); folderMenuExpanded = false },
                            leadingIcon = when {
                                selUri == folder.uri -> { { Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)) } }
                                folder.uri.startsWith("klvw-aer://") -> { { Icon(Icons.Default.Lock, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp)) } }
                                else -> null
                            }
                        )
                    }
                }
            }
        }

        // Media grid / loading / empty state
        when {
            state.isLoadingPreview -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(SurfaceGlass),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator()
                        Text(
                            when (state.mediaTab) {
                                MediaTab.STATIC -> "加载中…"
                                MediaTab.IMAGE -> "正在加载图片…"
                                MediaTab.VIDEO -> "正在加载视频…"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            state.previewItems.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(SurfaceGlass),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        when (state.mediaTab) {
                            MediaTab.STATIC -> "用下方按钮添加图片"
                            MediaTab.IMAGE -> if (folders.isEmpty()) "添加文件夹以查看图片" else "未找到图片"
                            MediaTab.VIDEO -> if (folders.isEmpty()) "添加文件夹以查看视频" else "未找到视频"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 90.dp),
                    state = gridState,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(16.dp)),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(state.previewItems, key = { it.uri.toString() }) { item ->
                        val itemUri = item.uri.toString()
                        val selectedCells = when {
                            imageGridManual -> imageGridCellsForTarget
                            videoGridManual -> videoGridCellsForTarget
                            else -> emptyList()
                        }
                        val selected = if (mediaGridManual) {
                            itemUri in selectedCells
                        } else {
                            item.uri == state.selectedItem?.uri
                        }
                        MediaThumbnail(
                            item = item,
                            isSelected = selected,
                            isApplied = appliedUri != null && itemUri == appliedUri,
                            onClick = remember(item.uri, mediaGridManual) { { onItemClick(item) } },
                            onLongClick = remember(item.uri) { { previewItem = item } },
                            onDelete = if (state.mediaTab == MediaTab.STATIC) {
                                remember(item.uri) { { onDeleteItem(item) } }
                            } else null
                        )
                    }
                }
            }
        }

        // Action buttons
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val mimes = if (state.mediaTab == MediaTab.VIDEO)
                            arrayOf("video/*") else arrayOf("image/*")
                        filePicker.launch(mimes)
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        if (state.mediaTab == MediaTab.STATIC) "添加图片" else "从相册选择",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (state.mediaTab != MediaTab.STATIC) {
                    OutlinedButton(
                        onClick = { viewModel.setRandomWallpaper() },
                        modifier = Modifier.weight(1f),
                        enabled = tabsEnabled &&
                            !state.isLoading &&
                            !state.isLoadingPreview &&
                            state.previewItems.isNotEmpty(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("随机设置", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Button(
                    onClick = { viewModel.setWallpaper() },
                    modifier = Modifier.weight(1f),
                    enabled = !state.isLoading && (
                        mediaGridActive || state.selectedItem != null
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (state.isLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text(
                            if (mediaGridActive) "应用宫格" else "设为壁纸",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            if (state.mediaTab != MediaTab.STATIC) {
                OutlinedButton(
                    onClick = { viewModel.refreshPreviewList() },
                    enabled = !state.isLoadingPreview && !state.isLoading,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (state.isLoadingPreview) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("刷新列表", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            // Compact grid fill mode — image or video tab when that media's grid is on.
            if (mediaGridActive) {
                val gridTarget = if (state.target == WallpaperTarget.LOCK) {
                    WallpaperTarget.LOCK
                } else {
                    WallpaperTarget.HOME
                }
                val need = ImageGrid.cellCount(
                    if (videoGridActive) videoGridSizeForTarget else imageGridSizeForTarget
                )
                val manualSelected = if (videoGridActive) videoGridManual else imageGridManual
                val cellsCount = if (videoGridActive) {
                    videoGridCellsForTarget.size
                } else {
                    imageGridCellsForTarget.size
                }
                val autoSelected = !manualSelected
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "宫格填格",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                    FilterChip(
                        selected = autoSelected,
                        onClick = {
                            if (videoGridActive) viewModel.setVideoGridFillAuto(gridTarget)
                            else viewModel.setImageGridFillAuto(gridTarget)
                        },
                        enabled = tabsEnabled && state.target != WallpaperTarget.BOTH,
                        label = { Text("自动随机") }
                    )
                    FilterChip(
                        selected = manualSelected,
                        onClick = {
                            if (videoGridActive) viewModel.beginVideoGridManualDraft(gridTarget)
                            else viewModel.beginImageGridManualDraft(gridTarget)
                        },
                        enabled = tabsEnabled && state.target != WallpaperTarget.BOTH,
                        label = { Text("手动选择") }
                    )
                    if (manualSelected) {
                        Text(
                            "$cellsCount/$need",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                        Button(
                            onClick = {
                                if (videoGridActive) viewModel.confirmVideoGridManual(gridTarget)
                                else viewModel.confirmImageGridManual(gridTarget)
                            },
                            enabled = tabsEnabled && !state.isLoading,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("确认设置", maxLines = 1)
                        }
                    }
                }
            }
        }

        state.successMessage?.let {
            Text(it, color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 4.dp))
        }
        state.errorMessage?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 4.dp))
        }
    }

    previewItem?.let { item ->
        val overrides by viewModel.mediaDisplayOverrides.collectAsStateWithLifecycle()
        val uriKey = item.uri.toString()
        MediaPreviewDialog(
            item = item,
            onDismiss = { previewItem = null },
            onPrepareDelete = { toDelete, onResult ->
                viewModel.prepareDeleteSource(toDelete, onResult)
            },
            onSwitchAway = { toSwitch, onDone ->
                viewModel.switchAwayFromSource(toSwitch, onDone)
            },
            onDeleteSource = { toDelete, onDone ->
                viewModel.deleteSourceFile(toDelete) { ok, msg ->
                    onDone(ok, msg)
                    if (ok) previewItem = null
                }
            },
            onWriteReauthorize = { toAuth, tree, onDone ->
                viewModel.onFolderWriteReauthorized(toAuth, tree, onDone)
            },
            onSetWallpaper = { toSet ->
                viewModel.setWallpaperItem(toSet)
                previewItem = null
            },
            scaleOverride = overrides[uriKey]?.scaleMode,
            onScaleOverrideChange = { mode ->
                viewModel.setItemScaleMode(uriKey, mode)
            },
            rotateOverride = overrides[uriKey]?.rotateMode,
            onRotateOverrideChange = { mode ->
                viewModel.setItemRotateMode(uriKey, mode)
            },
            playOnceOverride = overrides[uriKey]?.playOnce,
            onPlayOnceOverrideChange = { mode ->
                viewModel.setItemPlayOnce(uriKey, mode)
            }
        )
    }

    state.pendingDisableGridForSingle?.let { pending ->
        DisableGridForSingleConfirmDialog(
            pendingItem = pending,
            onConfirm = { viewModel.confirmDisableGridAndSetSingle() },
            onDismiss = { viewModel.cancelDisableGridForSingle() }
        )
    }
}

@Composable
internal fun DisableGridForSingleConfirmDialog(
    pendingItem: WallpaperItem? = null,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val isVideo = pendingItem?.type == FolderType.VIDEO
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (isVideo) "关闭视频宫格并设为单视频？" else "关闭宫格并设为单张？")
        },
        text = {
            Text(
                if (isVideo) {
                    "当前目标屏已开启视频宫格。设为单视频将关闭对应屏的视频宫格，并按普通单视频流程应用。"
                } else {
                    "当前目标屏已开启图片宫格。设为单张壁纸将关闭对应屏的宫格功能，并按普通单图流程应用。"
                }
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("确认") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaThumbnail(
    item: WallpaperItem,
    isSelected: Boolean,
    isApplied: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDelete: (() -> Unit)? = null
) {
    val borderColor = when {
        isSelected -> MaterialTheme.colorScheme.primary
        isApplied -> MaterialTheme.colorScheme.tertiary
        else -> null
    }
    Box(
        modifier = Modifier
            .aspectRatio(9f / 16f)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF2A2A2A))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .then(
                if (borderColor != null) Modifier.border(2.dp, borderColor, RoundedCornerShape(8.dp))
                else Modifier
            )
    ) {
        val context = LocalContext.current
        AsyncImage(
            model = remember(item.uri, item.lastModified) {
                val cacheKey = "${item.uri}_${item.lastModified}"
                ImageRequest.Builder(context)
                    .data(item.uri)
                    .size(360, 640)
                    .scale(Scale.FILL)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .memoryCacheKey(MemoryCache.Key(cacheKey))
                    .diskCacheKey(cacheKey)
                    .build()
            },
            contentDescription = item.displayName,
            placeholder = remember { ColorPainter(Color(0xFF2A2A2A)) },
            error = remember { ColorPainter(Color(0xFF1A1A1A)) },
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        if (item.type == FolderType.VIDEO && !isSelected && !isApplied) {
            Icon(
                Icons.Default.PlayArrow,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).size(18.dp)
            )
        }
        if (isApplied) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 4.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Wallpaper,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(12.dp)
                )
                Spacer(Modifier.width(2.dp))
                Text(
                    "使用中",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (isSelected) {
            Icon(
                Icons.Default.CheckCircle,
                contentDescription = "已选中",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp)
            )
        }
        // Delete button — shown on Static tab thumbnails when not selected/applied
        if (onDelete != null && !isSelected) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(onClick = onDelete),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "移除",
                    tint = Color.White,
                    modifier = Modifier.size(12.dp)
                )
            }
        }
    }
}

@Composable
internal fun MediaPreviewDialog(
    item: WallpaperItem,
    onDismiss: () -> Unit,
    onPrepareDelete: (WallpaperItem, (DeleteSourcePrep) -> Unit) -> Unit,
    onSwitchAway: (WallpaperItem, (Boolean, String?) -> Unit) -> Unit,
    onDeleteSource: (WallpaperItem, (Boolean, String?) -> Unit) -> Unit,
    onSetWallpaper: ((WallpaperItem) -> Unit)? = null,
    onWriteReauthorize: ((WallpaperItem, Uri, (Boolean, String?, WallpaperItem?) -> Unit) -> Unit)? = null,
    /** null = follow global scale; otherwise fill|fit|stretch */
    scaleOverride: String? = null,
    onScaleOverrideChange: ((String?) -> Unit)? = null,
    /** null = follow global auto-rotate; otherwise off|90|180|270 (CW) */
    rotateOverride: String? = null,
    onRotateOverrideChange: ((String?) -> Unit)? = null,
    /** Video only: null = follow global play-once; true/false = force */
    playOnceOverride: Boolean? = null,
    onPlayOnceOverrideChange: ((Boolean?) -> Unit)? = null
) {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    val maxWidth = (config.screenWidthDp * 0.85f).dp
    val maxHeight = (config.screenHeightDp * 0.8f).dp
    val maxWidthPx = with(density) { maxWidth.roundToPx() }
    val maxHeightPx = with(density) { maxHeight.roundToPx() }
    var workingItem by remember(item.uri) { mutableStateOf(item) }
    var videoPlaying by remember { mutableStateOf(item.type == FolderType.VIDEO) }
    var imageAspectRatio by remember(item.uri) { mutableStateOf<Float?>(null) }
    var startSavedHint by remember { mutableStateOf<String?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showNeedSwitch by remember { mutableStateOf(false) }
    var showNeedWrite by remember { mutableStateOf(false) }
    var blockMessage by remember { mutableStateOf<String?>(null) }
    var switching by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var authorizing by remember { mutableStateOf(false) }

    fun handlePrep(prep: DeleteSourcePrep) {
        when (prep) {
            is DeleteSourcePrep.Blocked -> blockMessage = prep.message
            is DeleteSourcePrep.NeedWritePermission -> showNeedWrite = true
            is DeleteSourcePrep.NeedSwitchFirst -> showNeedSwitch = true
            is DeleteSourcePrep.ReadyToConfirm -> showDeleteConfirm = true
        }
    }

    val writeAuthLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { tree ->
        authorizing = false
        if (tree == null) return@rememberLauncherForActivityResult
        val reauth = onWriteReauthorize
        if (reauth == null) {
            blockMessage = "无法完成写入授权"
            return@rememberLauncherForActivityResult
        }
        reauth(workingItem, tree) { ok, err, remapped ->
            if (!ok) {
                blockMessage = err ?: "授权失败"
                return@reauth
            }
            val next = remapped ?: workingItem
            workingItem = next
            showNeedWrite = false
            onPrepareDelete(next) { handlePrep(it) }
        }
    }

    blockMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { blockMessage = null },
            title = null,
            text = {
                Text(
                    msg,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = { blockMessage = null }) { Text("知道了") }
            }
        )
    }

    if (showNeedWrite) {
        AlertDialog(
            onDismissRequest = { if (!authorizing) showNeedWrite = false },
            title = null,
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "删除源文件需要写入权限",
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "系统不能静默提权。请点选原来的文件夹重新授权即可，预设与时段方案不用重配。",
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !authorizing && onWriteReauthorize != null,
                    onClick = {
                        authorizing = true
                        val start = workingItem.folderUri.takeIf { it.isNotBlank() }
                            ?.let { runCatching { Uri.parse(it) }.getOrNull() }
                        writeAuthLauncher.launch(start)
                    }
                ) { Text(if (authorizing) "授权中…" else "去授权") }
            },
            dismissButton = {
                TextButton(enabled = !authorizing, onClick = { showNeedWrite = false }) {
                    Text("取消")
                }
            }
        )
    }

    if (showNeedSwitch) {
        AlertDialog(
            onDismissRequest = { if (!switching) showNeedSwitch = false },
            title = null,
            text = {
                Text(
                    "请先切换资源",
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !switching,
                    onClick = {
                        switching = true
                        onSwitchAway(workingItem) { ok, err ->
                            switching = false
                            showNeedSwitch = false
                            if (ok) {
                                showDeleteConfirm = true
                            } else {
                                blockMessage = err ?: "切换资源失败"
                            }
                        }
                    }
                ) {
                    Text(if (switching) "切换中…" else "切换资源")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !switching,
                    onClick = { showNeedSwitch = false }
                ) { Text("取消") }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = null,
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "删除源文件，非应用内路径，请慎重操作！",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "请再次确认",
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !deleting,
                    onClick = {
                        deleting = true
                        onDeleteSource(workingItem) { ok, msg ->
                            deleting = false
                            showDeleteConfirm = false
                            if (!ok) {
                                blockMessage = msg ?: "删除失败"
                            }
                        }
                    }
                ) {
                    Text(
                        if (deleting) "删除中…" else "删除",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(enabled = !deleting, onClick = { showDeleteConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }

    val showPlayOnce = workingItem.type == FolderType.VIDEO && onPlayOnceOverrideChange != null
    val showOverrides =
        onScaleOverrideChange != null || onRotateOverrideChange != null || showPlayOnce
    val dialogMaxHeight = (config.screenHeightDp * 0.92f).dp

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .then(
                    if (showOverrides) Modifier.height(dialogMaxHeight)
                    else Modifier.heightIn(max = dialogMaxHeight)
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
        // With override chips below, media must shrink (weight) so controls stay on-screen.
        val boxModifier = when {
            showOverrides -> Modifier
                .weight(1f)
                .fillMaxWidth()
            item.type == FolderType.VIDEO && videoPlaying ->
                Modifier.size(maxWidth, maxHeight)
            else ->
                Modifier.fillMaxWidth(0.85f).heightIn(max = maxHeight)
        }
        Box(
            modifier = boxModifier
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF1A1A1A)),
            contentAlignment = Alignment.Center
        ) {
            if (item.type == FolderType.VIDEO && videoPlaying) {
                Column(modifier = Modifier.fillMaxSize()) {
                    VideoPlayer(
                        uri = item.uri,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        onSetStartPoint = { positionMs, durationMs ->
                            VideoPlaybackPositions.set(
                                item.uri.toString(),
                                positionMs,
                                durationMs,
                                fromUser = true
                            )
                            val sec = positionMs / 1000
                            startSavedHint =
                                if (positionMs < 1_000L) "起点过近开头，已清除续播点（请拖到 ≥1 秒）"
                                else "已设起点 ${sec / 60}:${("%02d").format(sec % 60)}，壁纸将从此续播"
                        }
                    )
                    startSavedHint?.let { hint ->
                        Text(
                            hint,
                            color = Color(0xFFB8F2C8),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color.Black.copy(alpha = 0.75f))
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            } else {
                AsyncImage(
                    model = remember(item.uri, item.lastModified) {
                        val cacheKey = "${item.uri}_${item.lastModified}"
                        ImageRequest.Builder(context)
                            .data(item.uri)
                            .size(maxWidthPx, maxHeightPx)
                            .scale(Scale.FIT)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .memoryCacheKey(MemoryCache.Key(cacheKey))
                            .diskCacheKey(cacheKey)
                            .build()
                    },
                    contentDescription = item.displayName,
                    placeholder = remember { ColorPainter(Color(0xFF2A2A2A)) },
                    error = remember { ColorPainter(Color(0xFF1A1A1A)) },
                    onSuccess = { state ->
                        val s = state.painter.intrinsicSize
                        if (s.height > 0f) imageAspectRatio = s.width / s.height
                    },
                    contentScale = ContentScale.Fit,
                    modifier = imageAspectRatio?.let { ratio ->
                        Modifier.fillMaxWidth().aspectRatio(ratio)
                    } ?: Modifier.fillMaxWidth().defaultMinSize(minHeight = 200.dp)
                )
                if (item.type == FolderType.VIDEO) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.6f))
                            .clickable { videoPlaying = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = "播放",
                            tint = Color.White,
                            modifier = Modifier.size(40.dp)
                        )
                    }
                }
                Text(
                    item.displayName,
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.5f))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            // Delete (+ optional set wallpaper) bottom-start; close top-end
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .clickable(enabled = !deleting) {
                            onPrepareDelete(workingItem) { handlePrep(it) }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "删除源文件",
                        tint = Color(0xFFFF8A80),
                        modifier = Modifier.size(20.dp)
                    )
                }
                if (onSetWallpaper != null) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f))
                            .clickable {
                                onSetWallpaper(workingItem)
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Wallpaper,
                            contentDescription = "设为壁纸",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "关闭",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        if (showOverrides) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = (config.screenHeightDp * 0.4f).dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF1A1A1A))
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (onScaleOverrideChange != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "适应模式（仅此文件，优先于全局）",
                            color = Color.White.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.labelMedium
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                null to "全局",
                                "fill" to "填充",
                                "fit" to "适应",
                                "stretch" to "拉伸"
                            ).forEach { (value, label) ->
                                val selected = scaleOverride == value
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        if (!selected) onScaleOverrideChange(value)
                                    },
                                    label = {
                                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
                if (onRotateOverrideChange != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "旋转（仅此文件，顺时针；优先于全局）",
                            color = Color.White.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.labelMedium
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                null to "全局",
                                "off" to "关闭",
                                "90" to "90°",
                                "180" to "180°",
                                "270" to "270°"
                            ).forEach { (value, label) ->
                                val selected = rotateOverride == value
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        if (!selected) onRotateOverrideChange(value)
                                    },
                                    label = {
                                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
                if (showPlayOnce) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "播完切换（仅此视频，优先于全局）",
                            color = Color.White.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.labelMedium
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                null to "全局",
                                true to "开启",
                                false to "关闭"
                            ).forEach { (value, label) ->
                                val selected = playOnceOverride == value
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        if (!selected) onPlayOnceOverrideChange!!(value)
                                    },
                                    label = {
                                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
        } // Column
    } // Dialog
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun VideoPlayer(
    uri: android.net.Uri,
    modifier: Modifier = Modifier,
    onSetStartPoint: (positionMs: Long, durationMs: Long) -> Unit
) {
    val context = LocalContext.current
    val startMs = remember(uri) { VideoPlaybackPositions.get(uri.toString()) }
    val player = remember(uri) {
        ExoPlayer.Builder(context).build().also {
            it.setMediaItem(MediaItem.fromUri(uri), startMs.coerceAtLeast(0L))
            it.repeatMode = Player.REPEAT_MODE_ONE
            it.prepare()
            it.playWhenReady = true
        }
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    Column(modifier = modifier) {
        Button(
            onClick = {
                val pos = player.currentPosition
                val dur = player.duration
                onSetStartPoint(
                    pos,
                    if (dur == androidx.media3.common.C.TIME_UNSET) 0L else dur
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f)
            )
        ) {
            Text("设为起点（续播节点）")
        }
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = true
                }
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        )
    }
}

