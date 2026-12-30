package com.klvw.wallpaper.ui.screens

import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddToHomeScreen
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.klvw.wallpaper.R
import com.klvw.wallpaper.data.db.FolderEntity
import com.klvw.wallpaper.preset.PresetSlotConfig
import com.klvw.wallpaper.tile.Preset2TileService
import com.klvw.wallpaper.tile.Preset3TileService
import com.klvw.wallpaper.tile.PresetTileService
import com.klvw.wallpaper.tile.presetSlotIconRes
import com.klvw.wallpaper.ui.viewmodel.WallpaperViewModel
import java.util.concurrent.Executor

@Composable
fun PresetSettingsSection(viewModel: WallpaperViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var editingSlot by remember { mutableIntStateOf(1) }
    var pickTarget by remember { mutableStateOf<String?>(null) } // "home" | "lock"

    val cfg = state.presetSlots[editingSlot] ?: PresetSlotConfig()
    val slotActive = state.presetEnabled && state.presetActiveSlot == editingSlot

    fun toast(msg: String) {
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val target = pickTarget
        pickTarget = null
        if (uri == null || target == null) return@rememberLauncherForActivityResult
        com.klvw.wallpaper.util.PermissionUtils.persistDocumentPermission(context, uri)
        when (target) {
            "home" -> viewModel.setPresetHome(
                editingSlot, uri.toString(), cfg.homeIsVideo, "file"
            )
            "lock" -> viewModel.setPresetLock(
                editingSlot, uri.toString(), cfg.lockIsVideo, "file"
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "最多三套预设，同时只能启用一套。启用后覆盖时段与普通模式；切换套不恢复历史，关闭才恢复。每屏可选「文件」或「文件夹」，并可单独设宫格开/关（优先于全局宫格设置）。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            PresetSlotConfig.SLOT_IDS.forEach { id ->
                val selected = editingSlot == id
                val activeMark = state.presetEnabled && state.presetActiveSlot == id
                FilterChip(
                    selected = selected,
                    onClick = { editingSlot = id },
                    label = {
                        Text(
                            if (activeMark) "预设$id·开" else "预设$id",
                            maxLines = 1
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("启用预设$editingSlot", style = MaterialTheme.typography.bodyMedium)
                Text(
                    when {
                        slotActive -> "已生效（覆盖时段与普通模式）"
                        state.presetEnabled -> "当前生效：预设${state.presetActiveSlot}"
                        else -> "未启用"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = slotActive,
                onCheckedChange = { on ->
                    if (on) {
                        viewModel.enablePreset(editingSlot) { err ->
                            if (err != null) toast(err)
                            else toast("预设$editingSlot 已启用")
                        }
                    } else {
                        viewModel.disablePreset { err ->
                            if (err != null) toast(err)
                            else toast("已关闭预设，已恢复历史配置")
                        }
                    }
                }
            )
        }

        OutlinedButton(
            onClick = {
                requestAddPresetTile(context, editingSlot) { msg -> toast(msg) }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.AddToHomeScreen, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("添加「KLVW 预设$editingSlot」磁贴")
        }
        Text(
            "也可在系统快捷设置编辑页中手动添加「KLVW 预设1/2/3」。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        HorizontalDivider(thickness = 0.5.dp)

        PresetScreenBlock(
            title = "桌面",
            isVideo = cfg.homeIsVideo,
            source = cfg.homeSource,
            uri = cfg.homeUri,
            gridEnabled = cfg.homeGridEnabled,
            folders = if (cfg.homeIsVideo) state.videoFolders else state.imageFolders,
            onSelectImage = { viewModel.setPresetHomeMedia(editingSlot, isVideo = false) },
            onSelectVideo = { viewModel.setPresetHomeMedia(editingSlot, isVideo = true) },
            onSourceFile = { viewModel.setPresetHomeSource(editingSlot, "file") },
            onSourceFolder = { viewModel.setPresetHomeSource(editingSlot, "folder") },
            onGridEnabled = { viewModel.setPresetHomeGridEnabled(editingSlot, it) },
            onPickFile = {
                pickTarget = "home"
                filePicker.launch(mimeFor(cfg.homeIsVideo))
            },
            onPickFolder = { folderUri ->
                viewModel.setPresetHome(editingSlot, folderUri, cfg.homeIsVideo, "folder")
            },
            onClear = {
                viewModel.setPresetHome(editingSlot, null, cfg.homeIsVideo, cfg.homeSource)
            }
        )

        HorizontalDivider(thickness = 0.5.dp)

        PresetScreenBlock(
            title = "锁屏",
            isVideo = cfg.lockIsVideo,
            source = cfg.lockSource,
            uri = cfg.lockUri,
            gridEnabled = cfg.lockGridEnabled,
            folders = if (cfg.lockIsVideo) state.videoFolders else state.imageFolders,
            onSelectImage = { viewModel.setPresetLockMedia(editingSlot, isVideo = false) },
            onSelectVideo = { viewModel.setPresetLockMedia(editingSlot, isVideo = true) },
            onSourceFile = { viewModel.setPresetLockSource(editingSlot, "file") },
            onSourceFolder = { viewModel.setPresetLockSource(editingSlot, "folder") },
            onGridEnabled = { viewModel.setPresetLockGridEnabled(editingSlot, it) },
            onPickFile = {
                pickTarget = "lock"
                filePicker.launch(mimeFor(cfg.lockIsVideo))
            },
            onPickFolder = { folderUri ->
                viewModel.setPresetLock(editingSlot, folderUri, cfg.lockIsVideo, "folder")
            },
            onClear = {
                viewModel.setPresetLock(editingSlot, null, cfg.lockIsVideo, cfg.lockSource)
            }
        )

        if (slotActive) {
            OutlinedButton(
                onClick = {
                    viewModel.enablePreset(editingSlot) { err ->
                        if (err != null) toast(err) else toast("已重新应用预设$editingSlot")
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("重新应用预设$editingSlot")
            }
        }
    }
}

private fun mimeFor(isVideo: Boolean): Array<String> =
    if (isVideo) arrayOf("video/*") else arrayOf("image/*")

private fun labelOfUri(uri: String): String =
    uri.substringAfterLast('/').substringAfterLast("%2F").ifBlank { "已选路径" }

private fun requestAddPresetTile(
    context: android.content.Context,
    slot: Int,
    onMsg: (String) -> Unit
) {
    val id = PresetSlotConfig.normalizeSlot(slot)
    val label = context.getString(
        when (id) {
            2 -> R.string.preset_tile_label_2
            3 -> R.string.preset_tile_label_3
            else -> R.string.preset_tile_label_1
        }
    )
    val iconRes = presetSlotIconRes(id)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        onMsg("请下拉快捷设置 → 编辑，手动添加「$label」")
        return
    }
    try {
        val sbm = context.getSystemService(StatusBarManager::class.java) ?: run {
            onMsg("无法打开磁贴添加面板")
            return
        }
        val component = ComponentName(
            context,
            when (id) {
                2 -> Preset2TileService::class.java
                3 -> Preset3TileService::class.java
                else -> PresetTileService::class.java
            }
        )
        val icon = Icon.createWithResource(context, iconRes)
        val executor = Executor { it.run() }
        sbm.requestAddTileService(
            component,
            label,
            icon,
            executor
        ) { result ->
            val msg = when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "已添加$label"
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "磁贴已在快捷设置中"
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> "未添加（可稍后在系统编辑页添加）"
                else -> "请在系统快捷设置编辑页中添加「$label」"
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post { onMsg(msg) }
        }
    } catch (_: Exception) {
        onMsg("请下拉快捷设置 → 编辑，手动添加「$label」")
    }
}

@Composable
private fun PresetScreenBlock(
    title: String,
    isVideo: Boolean,
    source: String,
    uri: String?,
    gridEnabled: Boolean?,
    folders: List<FolderEntity>,
    onSelectImage: () -> Unit,
    onSelectVideo: () -> Unit,
    onSourceFile: () -> Unit,
    onSourceFolder: () -> Unit,
    onGridEnabled: (Boolean?) -> Unit,
    onPickFile: () -> Unit,
    onPickFolder: (String) -> Unit,
    onClear: () -> Unit
) {
    val isFolder = source == "folder"
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !isVideo,
                onClick = onSelectImage,
                label = { Text("图片") }
            )
            FilterChip(
                selected = isVideo,
                onClick = onSelectVideo,
                label = { Text("视频") }
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !isFolder,
                onClick = onSourceFile,
                label = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.InsertDriveFile, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("文件")
                    }
                }
            )
            FilterChip(
                selected = isFolder,
                onClick = onSourceFolder,
                label = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.FolderOpen, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("文件夹")
                    }
                }
            )
        }
        Text(
            "宫格（优先于全局设置）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = gridEnabled == null,
                onClick = { onGridEnabled(null) },
                label = { Text("跟随全局") }
            )
            FilterChip(
                selected = gridEnabled == true,
                onClick = { onGridEnabled(true) },
                label = { Text("开") }
            )
            FilterChip(
                selected = gridEnabled == false,
                onClick = { onGridEnabled(false) },
                label = { Text("关") }
            )
        }

        if (!isFolder) {
            Text(
                "当前文件：${uri?.let { labelOfUri(it) } ?: "未选择"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPickFile) {
                    Icon(Icons.Default.InsertDriveFile, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("选择文件")
                }
                if (uri != null) {
                    TextButton(onClick = onClear) { Text("清除") }
                }
            }
        } else {
            Text(
                "从已添加的${if (isVideo) "视频" else "图片"}文件夹中选择：",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (folders.isEmpty()) {
                Text(
                    "还没有文件夹，请先在「文件夹」页添加。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            } else {
                folders.forEach { folder ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        RadioButton(
                            selected = uri == folder.uri,
                            onClick = { onPickFolder(folder.uri) }
                        )
                        Text(
                            folder.displayName.ifBlank { labelOfUri(folder.uri) },
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
            if (uri != null) {
                TextButton(onClick = onClear) { Text("清除文件夹") }
            }
        }
    }
}
