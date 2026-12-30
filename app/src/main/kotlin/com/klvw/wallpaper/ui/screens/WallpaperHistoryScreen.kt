package com.klvw.wallpaper.ui.screens

import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.size.Scale
import com.klvw.wallpaper.data.model.FolderType
import com.klvw.wallpaper.data.model.WallpaperItem
import com.klvw.wallpaper.data.prefs.WallpaperHistoryEntry
import com.klvw.wallpaper.data.prefs.WallpaperHistoryStore
import com.klvw.wallpaper.ui.theme.SurfaceGlass
import com.klvw.wallpaper.ui.viewmodel.DeleteSourcePrep
import com.klvw.wallpaper.ui.viewmodel.WallpaperViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class HistoryTypeTab { IMAGE, VIDEO }

@Composable
fun WallpaperHistorySettingsScreen(
    viewModel: WallpaperViewModel,
    onBack: () -> Unit
) {
    val entries by viewModel.wallpaperHistory.collectAsStateWithLifecycle()
    val uiState by viewModel.state.collectAsStateWithLifecycle()
    var previewEntry by remember { mutableStateOf<WallpaperHistoryEntry?>(null) }
    var blockMessage by remember { mutableStateOf<String?>(null) }
    var resultMessage by remember { mutableStateOf<String?>(null) }
    var resultIsError by remember { mutableStateOf(false) }
    var showNeedSwitch by remember { mutableStateOf(false) }
    var showNeedWrite by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<WallpaperHistoryEntry?>(null) }
    var pendingItem by remember { mutableStateOf<WallpaperItem?>(null) }
    var switching by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var authorizing by remember { mutableStateOf(false) }
    var typeTab by remember { mutableStateOf(HistoryTypeTab.IMAGE) }
    val timeFmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }
    val filteredEntries = remember(entries, typeTab) {
        entries.filter { e ->
            when (typeTab) {
                HistoryTypeTab.VIDEO -> e.type == "video"
                HistoryTypeTab.IMAGE -> e.type != "video" // image + static
            }
        }
    }

    fun showResult(ok: Boolean, msg: String?) {
        resultIsError = !ok
        resultMessage = msg ?: if (ok) "源文件已删除" else "删除失败"
    }

    fun handlePrep(prep: DeleteSourcePrep) {
        when (prep) {
            is DeleteSourcePrep.Blocked -> {
                pendingDelete = null
                pendingItem = null
                blockMessage = prep.message
            }
            is DeleteSourcePrep.NeedWritePermission -> {
                pendingItem = prep.item
                showNeedWrite = true
            }
            is DeleteSourcePrep.NeedSwitchFirst -> {
                pendingItem = prep.item
                showNeedSwitch = true
            }
            is DeleteSourcePrep.ReadyToConfirm -> {
                pendingItem = prep.item
                showDeleteConfirm = true
            }
        }
    }

    fun requestDelete(entry: WallpaperHistoryEntry) {
        // Grid history card trash drops the record only (sources stay until deleted per-cell).
        if (entry.isGrid) {
            viewModel.removeHistoryEntry(entry.id)
            if (previewEntry?.id == entry.id) previewEntry = null
            return
        }
        val item = entry.toWallpaperItem() ?: run {
            blockMessage = "无法解析该历史记录"
            return
        }
        pendingDelete = entry
        pendingItem = item
        viewModel.prepareDeleteSource(item, ::handlePrep)
    }

    val writeAuthLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { tree ->
        authorizing = false
        val item = pendingItem
        if (tree == null || item == null) return@rememberLauncherForActivityResult
        viewModel.onFolderWriteReauthorized(item, tree) { ok, err, remapped ->
            if (!ok) {
                blockMessage = err ?: "授权失败"
                return@onFolderWriteReauthorized
            }
            val next = remapped ?: item
            pendingItem = next
            showNeedWrite = false
            viewModel.prepareDeleteSource(next, ::handlePrep)
        }
    }

    // Surface wallpaper-tab messages while on this subpage (set wallpaper / delete).
    LaunchedEffect(uiState.successMessage, uiState.errorMessage) {
        uiState.successMessage?.let {
            resultIsError = false
            resultMessage = it
            viewModel.clearMessage()
        }
        uiState.errorMessage?.let {
            resultIsError = true
            resultMessage = it
            viewModel.clearMessage()
        }
    }

    blockMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { blockMessage = null },
            text = {
                Text(msg, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                TextButton(onClick = { blockMessage = null }) { Text("知道了") }
            }
        )
    }

    resultMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { resultMessage = null },
            text = {
                Text(
                    msg,
                    color = if (resultIsError) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = { resultMessage = null }) { Text("知道了") }
            }
        )
    }

    if (showNeedWrite) {
        AlertDialog(
            onDismissRequest = { if (!authorizing) showNeedWrite = false },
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
                    enabled = !authorizing && pendingItem != null,
                    onClick = {
                        authorizing = true
                        val start = pendingItem?.folderUri?.takeIf { it.isNotBlank() }
                            ?.let { runCatching { Uri.parse(it) }.getOrNull() }
                        writeAuthLauncher.launch(start)
                    }
                ) { Text(if (authorizing) "授权中…" else "去授权") }
            },
            dismissButton = {
                TextButton(enabled = !authorizing, onClick = {
                    showNeedWrite = false
                    pendingDelete = null
                    pendingItem = null
                }) { Text("取消") }
            }
        )
    }

    if (showNeedSwitch) {
        AlertDialog(
            onDismissRequest = { if (!switching) showNeedSwitch = false },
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
                    enabled = !switching && pendingItem != null,
                    onClick = {
                        val item = pendingItem ?: return@TextButton
                        switching = true
                        viewModel.switchAwayFromSource(item) { ok, err ->
                            switching = false
                            showNeedSwitch = false
                            if (ok) showDeleteConfirm = true
                            else {
                                pendingDelete = null
                                pendingItem = null
                                blockMessage = err ?: "切换资源失败"
                            }
                        }
                    }
                ) { Text(if (switching) "切换中…" else "切换资源") }
            },
            dismissButton = {
                TextButton(enabled = !switching, onClick = {
                    showNeedSwitch = false
                    pendingDelete = null
                    pendingItem = null
                }) { Text("取消") }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { if (!deleting) showDeleteConfirm = false },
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
                        val item = pendingItem
                        if (item == null) {
                            showDeleteConfirm = false
                            pendingDelete = null
                            return@TextButton
                        }
                        deleting = true
                        viewModel.deleteSourceFile(item) { ok, msg ->
                            viewModel.clearMessage()
                            deleting = false
                            showDeleteConfirm = false
                            pendingDelete = null
                            pendingItem = null
                            if (ok) previewEntry = null
                            showResult(ok, msg)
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
                TextButton(enabled = !deleting, onClick = {
                    showDeleteConfirm = false
                    pendingDelete = null
                    pendingItem = null
                }) { Text("取消") }
            }
        )
    }

    val mediaOverrides by viewModel.mediaDisplayOverrides.collectAsStateWithLifecycle()

    // Keep previewEntry in sync after cell removals.
    val livePreview = remember(entries, previewEntry?.id) {
        previewEntry?.id?.let { id -> entries.firstOrNull { it.id == id } }
    }
    LaunchedEffect(livePreview, previewEntry?.id) {
        when {
            previewEntry == null -> Unit
            livePreview == null -> previewEntry = null
            livePreview != previewEntry -> previewEntry = livePreview
        }
    }

    previewEntry?.let { entry ->
        if (entry.isGrid) {
            GridHistoryPreviewDialog(
                entry = entry,
                overrides = mediaOverrides,
                onDismiss = { previewEntry = null },
                onApplyGroup = {
                    viewModel.applyHistoryGridEntry(entry)
                    previewEntry = null
                },
                onSetSingle = { cell ->
                    val screen = if (entry.target == "lock") {
                        com.klvw.wallpaper.data.model.WallpaperTarget.LOCK
                    } else {
                        com.klvw.wallpaper.data.model.WallpaperTarget.HOME
                    }
                    viewModel.setTarget(screen)
                    viewModel.setWallpaperItem(cell)
                    previewEntry = null
                },
                onPrepareDelete = { toDelete, onResult ->
                    viewModel.prepareDeleteSource(toDelete, onResult)
                },
                onSwitchAway = { toSwitch, onDone ->
                    viewModel.switchAwayFromSource(toSwitch, onDone)
                },
                onDeleteSource = { toDelete, onDone ->
                    val cellUri = toDelete.uri.toString()
                    viewModel.deleteSourceFile(toDelete) { ok, msg ->
                        viewModel.clearMessage()
                        if (ok) {
                            viewModel.removeHistoryCell(entry.id, cellUri)
                        }
                        onDone(ok, msg)
                        if (ok) showResult(true, msg)
                    }
                },
                onWriteReauthorize = { toAuth, tree, onDone ->
                    viewModel.onFolderWriteReauthorized(toAuth, tree, onDone)
                },
                onScaleOverrideChange = { uri, mode ->
                    viewModel.setItemScaleMode(uri, mode)
                },
                onRotateOverrideChange = { uri, mode ->
                    viewModel.setItemRotateMode(uri, mode)
                }
            )
        } else {
            val item = entry.toWallpaperItem()
            if (item != null) {
                val uriKey = item.uri.toString()
                MediaPreviewDialog(
                    item = item,
                    onDismiss = { previewEntry = null },
                    onPrepareDelete = { toDelete, onResult ->
                        viewModel.prepareDeleteSource(toDelete, onResult)
                    },
                    onSwitchAway = { toSwitch, onDone ->
                        viewModel.switchAwayFromSource(toSwitch, onDone)
                    },
                    onDeleteSource = { toDelete, onDone ->
                        viewModel.deleteSourceFile(toDelete) { ok, msg ->
                            viewModel.clearMessage()
                            onDone(ok, msg)
                            if (ok) {
                                previewEntry = null
                                showResult(true, msg)
                            }
                        }
                    },
                    onSetWallpaper = { toSet ->
                        val screen = if (entry.target == "lock") {
                            com.klvw.wallpaper.data.model.WallpaperTarget.LOCK
                        } else {
                            com.klvw.wallpaper.data.model.WallpaperTarget.HOME
                        }
                        viewModel.setTarget(screen)
                        viewModel.setWallpaperItem(toSet)
                        previewEntry = null
                    },
                    onWriteReauthorize = { toAuth, tree, onDone ->
                        viewModel.onFolderWriteReauthorized(toAuth, tree, onDone)
                    },
                    scaleOverride = mediaOverrides[uriKey]?.scaleMode,
                    onScaleOverrideChange = { mode ->
                        viewModel.setItemScaleMode(uriKey, mode)
                    },
                    rotateOverride = mediaOverrides[uriKey]?.rotateMode,
                    onRotateOverrideChange = { mode ->
                        viewModel.setItemRotateMode(uriKey, mode)
                    },
                    playOnceOverride = mediaOverrides[uriKey]?.playOnce,
                    onPlayOnceOverrideChange = { mode ->
                        viewModel.setItemPlayOnce(uriKey, mode)
                    }
                )
            } else {
                previewEntry = null
            }
        }
    }

    uiState.pendingDisableGridForSingle?.let { pending ->
        DisableGridForSingleConfirmDialog(
            pendingItem = pending,
            onConfirm = { viewModel.confirmDisableGridAndSetSingle() },
            onDismiss = { viewModel.cancelDisableGridForSingle() }
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onBack)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(8.dp))
            Text("壁纸历史", style = MaterialTheme.typography.titleMedium)
        }
        Text(
            buildString {
                append("最近 ${WallpaperHistoryStore.MAX_ENTRIES} 次设壁纸记录（解锁/定时/手动/随机），时间倒序。可快捷删除源文件。")
                if (uiState.folderHideMode) {
                    append(" 隐藏模式开启时，隐私标记文件夹的记录会一并隐藏。")
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(SurfaceGlass)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(
                HistoryTypeTab.IMAGE to "图片",
                HistoryTypeTab.VIDEO to "视频"
            ).forEach { (tab, label) ->
                val selected = typeTab == tab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.primaryContainer
                            else Color.Transparent
                        )
                        .clickable(enabled = !selected) { typeTab = tab }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }

        if (filteredEntries.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Default.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (entries.isEmpty()) "暂无历史记录"
                        else if (typeTab == HistoryTypeTab.VIDEO) "暂无视频历史"
                        else "暂无图片历史",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 110.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                contentPadding = PaddingValues(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filteredEntries, key = { it.id }) { entry ->
                    HistoryCard(
                        entry = entry,
                        timeText = timeFmt.format(Date(entry.timestamp)),
                        onOpen = { previewEntry = entry },
                        onDelete = { requestDelete(entry) }
                    )
                }
                item { Spacer(Modifier.height(80.dp)) }
            }
        }
    }
}

@Composable
private fun HistoryCard(
    entry: WallpaperHistoryEntry,
    timeText: String,
    onOpen: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val thumbUri = remember(entry.fileUri, entry.cellUris) {
        val raw = entry.cellUris.firstOrNull()?.takeIf { it.isNotBlank() } ?: entry.fileUri
        runCatching { Uri.parse(raw) }.getOrNull()
    }
    val screenLabel = if (entry.target == "lock") "锁屏" else "桌面"
    val typeLabel = when {
        entry.isGrid -> "宫格${entry.cellUris.size}"
        entry.type == "video" -> "视频"
        entry.type == "static" -> "静态"
        else -> "图片"
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(9f / 16f)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF2A2A2A))
                .clickable(onClick = onOpen)
        ) {
            if (thumbUri != null) {
                AsyncImage(
                    model = remember(thumbUri) {
                        val cacheKey = "hist_${thumbUri}"
                        ImageRequest.Builder(context)
                            .data(thumbUri)
                            .size(360, 640)
                            .scale(Scale.FILL)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .memoryCacheKey(MemoryCache.Key(cacheKey))
                            .diskCacheKey(cacheKey)
                            .build()
                    },
                    contentDescription = entry.displayName,
                    placeholder = remember { ColorPainter(Color(0xFF2A2A2A)) },
                    error = remember { ColorPainter(Color(0xFF1A1A1A)) },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (entry.type == "video") {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(4.dp)
                        .size(18.dp)
                )
            }
            if (entry.isGrid) {
                Text(
                    "${entry.cellUris.size}格",
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(onClick = onDelete),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = if (entry.isGrid) "删除历史" else "删除源文件",
                    tint = Color(0xFFFF8A80),
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        Text(
            entry.displayName.ifBlank { "未命名" },
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            "$screenLabel · $typeLabel",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            entry.folderLabel.ifBlank { "文件夹" },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            timeText,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GridHistoryPreviewDialog(
    entry: WallpaperHistoryEntry,
    overrides: Map<String, com.klvw.wallpaper.data.prefs.MediaDisplayOverride>,
    onDismiss: () -> Unit,
    onApplyGroup: () -> Unit,
    onSetSingle: (WallpaperItem) -> Unit,
    onPrepareDelete: (WallpaperItem, (DeleteSourcePrep) -> Unit) -> Unit,
    onSwitchAway: (WallpaperItem, (Boolean, String?) -> Unit) -> Unit,
    onDeleteSource: (WallpaperItem, (Boolean, String?) -> Unit) -> Unit,
    onWriteReauthorize: (WallpaperItem, Uri, (Boolean, String?, WallpaperItem?) -> Unit) -> Unit,
    onScaleOverrideChange: (String, String?) -> Unit,
    onRotateOverrideChange: (String, String?) -> Unit
) {
    val cells = remember(entry.cellUris, entry.id) {
        entry.cellUris.mapIndexedNotNull { i, _ -> entry.cellAsWallpaperItem(i) }
    }
    if (cells.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val pagerState = rememberPagerState(pageCount = { cells.size })
    val page = pagerState.currentPage.coerceIn(0, cells.lastIndex)
    var workingCells by remember(entry.id) { mutableStateOf(cells) }
    LaunchedEffect(cells) { workingCells = cells }
    val current = workingCells.getOrNull(page) ?: workingCells.first()
    val uriKey = current.uri.toString()
    val scaleOverride = overrides[uriKey]?.scaleMode
    val rotateOverride = overrides[uriKey]?.rotateMode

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
        onWriteReauthorize(current, tree) { ok, err, remapped ->
            if (!ok) {
                blockMessage = err ?: "授权失败"
                return@onWriteReauthorize
            }
            val next = remapped ?: current
            workingCells = workingCells.map {
                if (it.uri == current.uri) next else it
            }
            showNeedWrite = false
            onPrepareDelete(next) { handlePrep(it) }
        }
    }

    blockMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { blockMessage = null },
            text = { Text(msg, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(onClick = { blockMessage = null }) { Text("知道了") }
            }
        )
    }
    if (showNeedWrite) {
        AlertDialog(
            onDismissRequest = { if (!authorizing) showNeedWrite = false },
            text = {
                Text(
                    "删除源文件需要写入权限。请点选原来的文件夹重新授权。",
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !authorizing,
                    onClick = {
                        authorizing = true
                        val start = current.folderUri.takeIf { it.isNotBlank() }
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
            text = {
                Text(
                    "当前格正在作为壁纸使用，请先切换后再删。",
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !switching,
                    onClick = {
                        switching = true
                        onSwitchAway(current) { ok, msg ->
                            switching = false
                            if (ok) {
                                showNeedSwitch = false
                                onPrepareDelete(current) { handlePrep(it) }
                            } else {
                                blockMessage = msg ?: "切换失败"
                            }
                        }
                    }
                ) { Text(if (switching) "切换中…" else "先切换") }
            },
            dismissButton = {
                TextButton(enabled = !switching, onClick = { showNeedSwitch = false }) {
                    Text("取消")
                }
            }
        )
    }
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { if (!deleting) showDeleteConfirm = false },
            text = {
                Text(
                    "删除当前格源文件，并从未组历史中移除该格。",
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !deleting,
                    onClick = {
                        deleting = true
                        onDeleteSource(current) { ok, _ ->
                            deleting = false
                            showDeleteConfirm = false
                            if (!ok) return@onDeleteSource
                            // Entry sync via livePreview; dismiss if emptied.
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

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val context = LocalContext.current
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surface)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "宫格预览 ${page + 1}/${workingCells.size}",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onDismiss) { Text("关闭") }
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF1A1A1A))
            ) { p ->
                val cell = workingCells.getOrNull(p) ?: return@HorizontalPager
                val isVideoCell = entry.type == "video" || cell.type == FolderType.VIDEO
                // Only the active page plays; offscreen pages keep a still frame (saves decoders).
                if (isVideoCell && p == pagerState.currentPage) {
                    HistoryGridVideoPlayer(
                        uri = cell.uri,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(modifier = Modifier.fillMaxSize()) {
                        AsyncImage(
                            model = remember(cell.uri) {
                                ImageRequest.Builder(context)
                                    .data(cell.uri)
                                    .size(720, 1280)
                                    .scale(Scale.FIT)
                                    .memoryCachePolicy(CachePolicy.ENABLED)
                                    .diskCachePolicy(CachePolicy.ENABLED)
                                    .build()
                            },
                            contentDescription = cell.displayName,
                            placeholder = remember { ColorPainter(Color(0xFF2A2A2A)) },
                            error = remember { ColorPainter(Color(0xFF1A1A1A)) },
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (isVideoCell) {
                            Icon(
                                Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .size(48.dp)
                            )
                        }
                    }
                }
            }

            Text(
                current.displayName,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("适应模式（仅此格）", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(null to "全局", "fill" to "填充", "fit" to "适应", "stretch" to "拉伸")
                        .forEach { (value, label) ->
                            FilterChip(
                                selected = scaleOverride == value,
                                onClick = {
                                    if (scaleOverride != value) onScaleOverrideChange(uriKey, value)
                                },
                                label = { Text(label) }
                            )
                        }
                }
                Text("旋转（仅此格）", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(null to "全局", "off" to "关", "90" to "90°", "180" to "180°", "270" to "270°")
                        .forEach { (value, label) ->
                            FilterChip(
                                selected = rotateOverride == value,
                                onClick = {
                                    if (rotateOverride != value) onRotateOverrideChange(uriKey, value)
                                },
                                label = { Text(label) }
                            )
                        }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { onPrepareDelete(current) { handlePrep(it) } },
                    modifier = Modifier.weight(1f)
                ) { Text("删本格", maxLines = 1) }
                OutlinedButton(
                    onClick = { onSetSingle(current) },
                    modifier = Modifier.weight(1f)
                ) { Text("设单张", maxLines = 1) }
                Button(
                    onClick = onApplyGroup,
                    modifier = Modifier.weight(1f)
                ) { Text("应用本组", maxLines = 1) }
            }
        }
    }
}

/** Lightweight looping preview for one history-grid video cell (matches picker player). */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun HistoryGridVideoPlayer(
    uri: Uri,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val player = remember(uri) {
        ExoPlayer.Builder(context).build().also {
            it.setMediaItem(MediaItem.fromUri(uri), 0L)
            it.repeatMode = Player.REPEAT_MODE_ONE
            it.prepare()
            it.playWhenReady = true
        }
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                this.player = player
                useController = true
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
        },
        update = { it.player = player },
        modifier = modifier
    )
}
