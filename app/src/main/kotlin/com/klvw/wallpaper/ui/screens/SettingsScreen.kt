package com.klvw.wallpaper.ui.screens

import android.app.Activity.RESULT_OK
import android.app.WallpaperManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import com.klvw.wallpaper.aer.AerLockStore
import com.klvw.wallpaper.aer.AerMountActivity
import com.klvw.wallpaper.aer.AerShell
import com.klvw.wallpaper.aer.ui.AerActivity
import com.klvw.wallpaper.tile.KLVWPopupViewModel
import com.klvw.wallpaper.tile.PopupItem
import com.klvw.wallpaper.tile.PujieWatchFacePreset
import com.klvw.wallpaper.wear.WatchPopupItem
import com.klvw.wallpaper.wear.toWatchJsonString
import com.klvw.wallpaper.tile.PujieWatchFacePreset.Companion.toJsonString
import com.klvw.wallpaper.data.model.ImageGrid
import com.klvw.wallpaper.data.model.VideoGridStagger
import com.klvw.wallpaper.data.model.VideoSharpnessMode
import com.klvw.wallpaper.data.model.WallpaperTarget
import com.klvw.wallpaper.ui.theme.SurfaceGlass
import com.klvw.wallpaper.ui.viewmodel.WallpaperViewModel

private enum class SettingsSubPage {
    None,
    Basics,
    DisplayControl,
    Timer,
    Preset,
    Schedule,
    FolderHide,
    Appearance,
    Advanced,
    Other,
    History,
    About
}

@Composable
fun SettingsScreen(viewModel: WallpaperViewModel, popupViewModel: KLVWPopupViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showSharpnessLogs by remember { mutableStateOf(false) }
    var subPage by remember { mutableStateOf(SettingsSubPage.None) }

    BackHandler(enabled = subPage != SettingsSubPage.None) { subPage = SettingsSubPage.None }

    if (showSharpnessLogs) {
        SharpnessLogDialog(
            viewModel = viewModel,
            onDismiss = { showSharpnessLogs = false }
        )
    }

    when (subPage) {
        SettingsSubPage.Basics -> {
            BasicsSettingsScreen(
                viewModel = viewModel,
                onOpenSharpnessLogs = { showSharpnessLogs = true },
                onBack = { subPage = SettingsSubPage.None }
            )
            return
        }
        SettingsSubPage.DisplayControl -> {
            DisplayControlSettingsScreen(
                popupViewModel = popupViewModel,
                onBack = { subPage = SettingsSubPage.None }
            )
            return
        }
        SettingsSubPage.Timer -> {
            TimerSettingsScreen(
                popupViewModel = popupViewModel,
                onBack = { subPage = SettingsSubPage.None }
            )
            return
        }
        SettingsSubPage.Preset -> {
            PresetSettingsScreen(
                viewModel = viewModel,
                onBack = { subPage = SettingsSubPage.None }
            )
            return
        }
        SettingsSubPage.Schedule -> {
            ScheduleSettingsScreen(
                viewModel = viewModel,
                onBack = { subPage = SettingsSubPage.None }
            )
            return
        }
        SettingsSubPage.FolderHide -> {
            FolderHideSettingsScreen(
                viewModel = viewModel,
                onBack = { subPage = SettingsSubPage.None }
            )
            return
        }
        SettingsSubPage.Appearance -> {
            AppearanceSettingsScreen(
                viewModel = viewModel,
                popupViewModel = popupViewModel,
                onBack = { subPage = SettingsSubPage.None }
            )
            return
        }
        SettingsSubPage.Advanced -> {
            AdvancedSettingsScreen(
                viewModel = viewModel,
                popupViewModel = popupViewModel,
                onBack = { subPage = SettingsSubPage.None }
            )
            return
        }
        SettingsSubPage.Other -> {
            OtherFeaturesSettingsScreen(
                popupViewModel = popupViewModel,
                onBack = { subPage = SettingsSubPage.None }
            )
            return
        }
        SettingsSubPage.History -> {
            WallpaperHistorySettingsScreen(
                viewModel = viewModel,
                onBack = { subPage = SettingsSubPage.None }
            )
            return
        }
        SettingsSubPage.About -> {
            AboutSettingsScreen(onBack = { subPage = SettingsSubPage.None })
            return
        }
        SettingsSubPage.None -> Unit
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(8.dp))

        CurrentSchemeBanner(viewModel = viewModel)

        SettingsGroupLabel("壁纸")
        SettingsSection(title = "入口") {
            SettingsNavEntry(
                icon = Icons.Default.Tune,
                title = "基础设置",
                subtitle = "适应模式、锐度、旋转、手势、视频播完切换与动态壁纸",
                onClick = { subPage = SettingsSubPage.Basics }
            )
        }

        SettingsGroupLabel("自动化")
        SettingsSection(title = "入口") {
            SettingsNavEntry(
                icon = Icons.Default.PhoneAndroid,
                title = "KLVW 显示控制",
                subtitle = "解锁轮换与相关选项",
                onClick = { subPage = SettingsSubPage.DisplayControl }
            )
            SettingsNavEntry(
                icon = Icons.Default.Timer,
                title = "壁纸定时器",
                subtitle = "桌面/锁屏定时、通知与全局关闭策略",
                onClick = { subPage = SettingsSubPage.Timer }
            )
            SettingsNavEntry(
                icon = Icons.Default.Star,
                title = "预设方案",
                subtitle = "最多三套互斥场景；可各加快捷磁贴",
                onClick = { subPage = SettingsSubPage.Preset }
            )
            SettingsNavEntry(
                icon = Icons.Default.Schedule,
                title = "时段方案",
                subtitle = "按时间窗口自动切换文件夹",
                onClick = { subPage = SettingsSubPage.Schedule }
            )
            if (!state.folderHideMode) {
                SettingsNavEntry(
                    icon = Icons.Default.VisibilityOff,
                    title = "文件夹隐藏",
                    subtitle = "隐藏隐私标记文件夹；开启后仅磁贴可关闭",
                    onClick = { subPage = SettingsSubPage.FolderHide }
                )
            }
        }

        SettingsGroupLabel("更多")
        SettingsSection(title = "入口") {
            SettingsNavEntry(
                icon = Icons.Default.History,
                title = "壁纸历史",
                subtitle = "最近设壁纸记录，可快捷删除源文件",
                onClick = { subPage = SettingsSubPage.History }
            )
            SettingsNavEntry(
                icon = Icons.Default.Palette,
                title = "外观设置",
                subtitle = "状态栏图标、弹层菜单与弹层外观",
                onClick = { subPage = SettingsSubPage.Appearance }
            )
            SettingsNavEntry(
                icon = Icons.Default.Build,
                title = "高级功能",
                subtitle = "性能、私密存储与显示控制权限",
                onClick = { subPage = SettingsSubPage.Advanced }
            )
            SettingsNavEntry(
                icon = Icons.Default.Extension,
                title = "其他功能",
                subtitle = "快捷设置磁贴、手表与表盘配置",
                onClick = { subPage = SettingsSubPage.Other }
            )
            SettingsNavEntry(
                icon = Icons.Default.Info,
                title = "关于",
                subtitle = "版本信息与 Tasker 插件说明",
                onClick = { subPage = SettingsSubPage.About }
            )
        }

        Spacer(Modifier.height(80.dp))
    }
}

@Composable
private fun SettingsNavEntry(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    SettingAction(
        icon = icon,
        title = title,
        subtitle = subtitle,
        onClick = onClick,
        trailing = {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    )
}

@Composable
private fun SettingsSubPageScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onBack)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(8.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
        content()
        Spacer(Modifier.height(80.dp))
    }
}

@Composable
private fun BasicsSettingsScreen(
    viewModel: WallpaperViewModel,
    onOpenSharpnessLogs: () -> Unit,
    onBack: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    SettingsSubPageScaffold(title = "基础设置", onBack = onBack) {
        SettingsSection(title = "壁纸显示") {
            WallpaperDisplaySection(
                viewModel = viewModel,
                onOpenSharpnessLogs = onOpenSharpnessLogs
            )
        }
        SettingsSection(title = "壁纸手势") {
            SettingToggle(
                icon = Icons.Default.TouchApp,
                title = "双击桌面切换壁纸",
                subtitle = "需已启用 KLVW 动态壁纸；按优先级取文件夹（预设→时段→当前指定→默认）。部分桌面可能拦截触摸。",
                checked = state.doubleTapEnabled,
                onCheckedChange = { viewModel.setDoubleTapEnabled(it) }
            )
        }
        SettingsSection(title = "图片宫格") {
            ImageGridSettingsSection(viewModel = viewModel)
        }
        SettingsSection(title = "视频宫格") {
            VideoGridSettingsSection(viewModel = viewModel)
        }
        SettingsSection(title = "视频播放") {
            SettingToggle(
                icon = Icons.Default.PlayArrow,
                title = "视频播完切换",
                subtitle = "开启后视频/视频宫格播到片尾再切下一条（或换整组）。同一源至少用满 10 秒：短片无缝循环垫满（到点可中途切），长片播完再切；未满时解锁/定时不切。双击优先。单文件预览可覆盖。",
                checked = state.videoPlayOnceEnabled,
                onCheckedChange = { viewModel.setVideoPlayOnceEnabled(it) }
            )
        }
        SettingsSection(title = "动态壁纸") {
            SettingAction(
                icon = Icons.Default.Tune,
                title = "启用动态壁纸",
                subtitle = "将 KLVW 设为动态壁纸服务",
                onClick = {
                    try {
                        val intent = Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)
                        context.startActivity(intent)
                    } catch (_: Exception) { }
                }
            )
        }
    }
}

@Composable
private fun DisplayControlSettingsScreen(
    popupViewModel: KLVWPopupViewModel,
    onBack: () -> Unit
) {
    SettingsSubPageScaffold(title = "KLVW 显示控制", onBack = onBack) {
        SettingsSection(title = "显示控制") {
            DisplayControlSection(popupViewModel = popupViewModel)
        }
    }
}

@Composable
private fun TimerSettingsScreen(
    popupViewModel: KLVWPopupViewModel,
    onBack: () -> Unit
) {
    SettingsSubPageScaffold(title = "壁纸定时器", onBack = onBack) {
        SettingsSection(title = "定时器") {
            TimerControlSettingsSection(popupViewModel = popupViewModel)
            TimerNotificationSection(popupViewModel = popupViewModel)
            TimerGlobalOffSection(popupViewModel = popupViewModel)
        }
    }
}

@Composable
private fun PresetSettingsScreen(
    viewModel: WallpaperViewModel,
    onBack: () -> Unit
) {
    SettingsSubPageScaffold(title = "预设方案", onBack = onBack) {
        SettingsSection(title = "预设") {
            PresetSettingsSection(viewModel = viewModel)
        }
    }
}

@Composable
private fun ScheduleSettingsScreen(
    viewModel: WallpaperViewModel,
    onBack: () -> Unit
) {
    SettingsSubPageScaffold(title = "时段方案", onBack = onBack) {
        SettingsSection(title = "时段") {
            ScheduleSettingsSection(viewModel = viewModel)
        }
    }
}

@Composable
private fun FolderHideSettingsScreen(
    viewModel: WallpaperViewModel,
    onBack: () -> Unit
) {
    SettingsSubPageScaffold(title = "文件夹隐藏", onBack = onBack) {
        SettingsSection(title = "隐藏") {
            FolderHideSettingsSection(viewModel = viewModel)
        }
    }
}

@Composable
private fun AboutSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val versionName = remember(context) {
        runCatching {
            context.packageManager
                .getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
                .versionName
        }.getOrNull().orEmpty().ifBlank { "?" }
    }
    SettingsSubPageScaffold(title = "关于", onBack = onBack) {
        SettingsSection(title = "应用信息") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(SurfaceGlass)
                    .padding(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.Info,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text("KLVW 壁纸", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        "版本 $versionName",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Samsung UI 8 · Android 16 · Vulkan GPU",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Tasker 插件：在 Tasker → 新建任务 → + → 插件 → KLVW Wallpaper 中添加动作",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = MaterialTheme.typography.bodySmall.lineHeight
                    )
                }
            }
        }
    }
}

@Composable
private fun AppearanceSettingsScreen(
    viewModel: WallpaperViewModel,
    popupViewModel: KLVWPopupViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SettingsSubPageScaffold(title = "外观设置", onBack = onBack) {
        SettingsSection(title = "状态栏图标") {
            StatusBarIconSection(
                forceIconColor = state.forceIconColor,
                onForceIconColor = { viewModel.setForceIconColor(it) }
            )
        }
        SettingsSection(title = "KLVW 弹层菜单") {
            KLVWPopupSection(popupViewModel = popupViewModel)
        }
        SettingsSection(title = "弹层外观") {
            PopupAppearanceSection(popupViewModel = popupViewModel)
        }
    }
}

@Composable
private fun AdvancedSettingsScreen(
    viewModel: WallpaperViewModel,
    popupViewModel: KLVWPopupViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    SettingsSubPageScaffold(title = "高级功能", onBack = onBack) {
        SettingsSection(title = "性能") {
            SettingToggle(
                icon = Icons.Default.Bolt,
                title = "Vulkan GPU 渲染",
                subtitle = "使用 Vulkan 进行硬件加速图片渲染",
                checked = state.useVulkan,
                onCheckedChange = { viewModel.setUseVulkan(it) }
            )
            HorizontalDivider(thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 4.dp))
            val imageLoader = SingletonImageLoader.get(context)
            var cacheCleared by remember { mutableStateOf(false) }
            SettingAction(
                icon = Icons.Default.DeleteSweep,
                title = "清除缩略图缓存",
                subtitle = if (cacheCleared) "缓存已清除" else "清除缩略图缓存，使替换后的文件显示最新内容",
                onClick = {
                    imageLoader.memoryCache?.clear()
                    imageLoader.diskCache?.clear()
                    cacheCleared = true
                }
            )
        }
        SettingsSection(title = "显示控制权限") {
            DisplayControlPermissionsSection()
        }
        SettingsSection(title = "Aer 私密存储") {
            AerStorageSection(popupViewModel)
        }
    }
}

/** Watch + Quick Set tile configs (preset / schedule / hide have their own settings pages). */
@Composable
private fun OtherFeaturesSettingsScreen(
    popupViewModel: KLVWPopupViewModel,
    onBack: () -> Unit
) {
    SettingsSubPageScaffold(title = "其他功能", onBack = onBack) {
        SettingsSection(title = "KLVW 快捷设置磁贴") {
            QuickSetTileSection(popupViewModel = popupViewModel)
        }
        SettingsSection(title = "Pujie 表盘") {
            PujieWatchFaceSection(popupViewModel = popupViewModel)
        }
        SettingsSection(title = "KLVW 手表") {
            KLVWWatchSection(popupViewModel = popupViewModel)
        }
    }
}

@Composable
private fun StatusBarIconSection(
    forceIconColor: String,
    onForceIconColor: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("图标颜色", style = MaterialTheme.typography.bodyMedium)
            Text("强制覆盖状态栏图标明暗", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("auto" to "自动", "dark" to "深色", "light" to "浅色").forEach { (value, label) ->
                    FilterChip(
                        selected = forceIconColor == value,
                        onClick = { onForceIconColor(value) },
                        label = { Text(label) }
                    )
                }
            }
        }
    }
}

@Composable
private fun KLVWPopupSection(popupViewModel: KLVWPopupViewModel) {
    val items by popupViewModel.popupItems.collectAsStateWithLifecycle()
    val imageFolders by popupViewModel.imageFolders.collectAsStateWithLifecycle()
    val videoFolders by popupViewModel.videoFolders.collectAsStateWithLifecycle()
    val staticImages by popupViewModel.staticImages.collectAsStateWithLifecycle()
    val popupLayout by popupViewModel.popupLayout.collectAsStateWithLifecycle()
    val popupGridColumns by popupViewModel.popupGridColumns.collectAsStateWithLifecycle()
    val popupWidthFraction by popupViewModel.popupWidthFraction.collectAsStateWithLifecycle()
    val popupAutoScale by popupViewModel.popupAutoScale.collectAsStateWithLifecycle()
    val popupItemSizeDp by popupViewModel.popupItemSizeDp.collectAsStateWithLifecycle()
    val popupScaleIconColor by popupViewModel.popupScaleIconColor.collectAsStateWithLifecycle()
    val popupScaleFolderSelect by popupViewModel.popupScaleFolderSelect.collectAsStateWithLifecycle()
    val popupScaleTimer by popupViewModel.popupScaleTimer.collectAsStateWithLifecycle()
    val popupScaleFolderSelectAll by popupViewModel.popupScaleFolderSelectAll.collectAsStateWithLifecycle()
    val popupScaleDisplayControl by popupViewModel.popupScaleDisplayControl.collectAsStateWithLifecycle()

    var editorItem by remember { mutableStateOf<PopupItem?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OverlayPermissionRow()
        HorizontalDivider(thickness = 0.5.dp)

        // ── Layout & auto-scale (inline) ─────────────────────────────────────
        Text("项目布局", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = popupLayout == "list",
                    onClick = { popupViewModel.setPopupLayout("list") },
                    label = { Text("列表") },
                    leadingIcon = { Icon(Icons.Default.ViewList, null, Modifier.size(16.dp)) }
                )
                FilterChip(
                    selected = popupLayout == "grid",
                    onClick = { popupViewModel.setPopupLayout("grid") },
                    label = { Text("网格") },
                    leadingIcon = { Icon(Icons.Default.GridView, null, Modifier.size(16.dp)) }
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Checkbox(
                    checked = popupAutoScale,
                    onCheckedChange = { popupViewModel.setPopupAutoScale(it) }
                )
                Text("自动缩放", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (popupLayout == "grid") {
            Text("列数", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (2..5).forEach { n ->
                    FilterChip(
                        selected = popupGridColumns == n,
                        onClick = { popupViewModel.setPopupGridColumns(n) },
                        label = { Text("$n") }
                    )
                }
            }
        }

        HorizontalDivider(thickness = 0.5.dp)

        // ── Size & Scaling ────────────────────────────────────────────────────
        Text("弹层宽度", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0.60f to "窄", 0.78f to "中", 0.92f to "宽").forEach { (frac, lbl) ->
                FilterChip(
                    selected = kotlin.math.abs(popupWidthFraction - frac) < 0.02f,
                    onClick = { popupViewModel.setPopupWidthFraction(frac) },
                    label = { Text(lbl) }
                )
            }
        }
        if (!popupAutoScale) {
            Text("手动项目尺寸", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(40 to "XS", 56 to "S", 72 to "M", 88 to "L", 104 to "XL").forEach { (sz, lbl) ->
                    FilterChip(
                        selected = popupItemSizeDp == sz,
                        onClick = { popupViewModel.setPopupItemSizeDp(sz) },
                        label = { Text(lbl) }
                    )
                }
            }
        }

        Text("将宽度应用到子弹层", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Checkbox(checked = popupScaleIconColor, onCheckedChange = { popupViewModel.setPopupScaleIconColor(it) })
            Text("图标颜色选择器", style = MaterialTheme.typography.bodySmall)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Checkbox(checked = popupScaleFolderSelect, onCheckedChange = { popupViewModel.setPopupScaleFolderSelect(it) })
            Text("文件夹选择器", style = MaterialTheme.typography.bodySmall)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Checkbox(checked = popupScaleTimer, onCheckedChange = { popupViewModel.setPopupScaleTimer(it) })
            Text("定时弹层", style = MaterialTheme.typography.bodySmall)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Checkbox(checked = popupScaleFolderSelectAll, onCheckedChange = { popupViewModel.setPopupScaleFolderSelectAll(it) })
            Text("全部文件夹弹层", style = MaterialTheme.typography.bodySmall)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Checkbox(checked = popupScaleDisplayControl, onCheckedChange = { popupViewModel.setPopupScaleDisplayControl(it) })
            Text("显示控制弹层", style = MaterialTheme.typography.bodySmall)
        }

        HorizontalDivider(thickness = 0.5.dp)

        if (items.isEmpty()) {
            Text(
                "还没有弹层项目。点「添加项目」开始配置弹层菜单。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            items.forEachIndexed { index, item ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.label, style = MaterialTheme.typography.bodyMedium)
                        Text(item.actionSubtitle(), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    // Move up
                    if (index > 0) {
                        IconButton(onClick = {
                            val mutable = items.toMutableList()
                            mutable.add(index - 1, mutable.removeAt(index))
                            popupViewModel.saveItems(mutable)
                        }) { Icon(Icons.Default.KeyboardArrowUp, contentDescription = "上移",
                            modifier = Modifier.size(20.dp)) }
                    } else {
                        Spacer(Modifier.size(48.dp))
                    }
                    // Move down
                    if (index < items.lastIndex) {
                        IconButton(onClick = {
                            val mutable = items.toMutableList()
                            mutable.add(index + 1, mutable.removeAt(index))
                            popupViewModel.saveItems(mutable)
                        }) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "下移",
                            modifier = Modifier.size(20.dp)) }
                    } else {
                        Spacer(Modifier.size(48.dp))
                    }
                    // Edit
                    IconButton(onClick = { editorItem = item; showEditor = true }) {
                        Icon(Icons.Default.Edit, contentDescription = "编辑", modifier = Modifier.size(20.dp))
                    }
                    // Delete
                    IconButton(onClick = { popupViewModel.saveItems(items.filter { it.id != item.id }) }) {
                        Icon(Icons.Default.Delete, contentDescription = "删除", modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.error)
                    }
                }
                if (index < items.lastIndex) HorizontalDivider(thickness = 0.5.dp)
            }
        }

        Button(
            onClick = { editorItem = null; showEditor = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("添加项目")
        }
    }

    if (showEditor) {
        PopupItemEditorDialog(
            existingItem = editorItem,
            imageFolders = imageFolders,
            videoFolders = videoFolders,
            staticImages = staticImages,
            onSave = { saved ->
                val mutable = items.toMutableList()
                val existingIndex = mutable.indexOfFirst { it.id == saved.id }
                if (existingIndex >= 0) mutable[existingIndex] = saved else mutable.add(saved)
                popupViewModel.saveItems(mutable)
                showEditor = false
            },
            onDismiss = { showEditor = false }
        )
    }
}

@Composable
private fun QuickSetTileSection(popupViewModel: KLVWPopupViewModel) {
    val homeAction by popupViewModel.quickSetHomeAction.collectAsStateWithLifecycle()
    val lockAction by popupViewModel.quickSetLockAction.collectAsStateWithLifecycle()
    val homeStaticUri by popupViewModel.quickSetHomeStaticUri.collectAsStateWithLifecycle()
    val lockStaticUri by popupViewModel.quickSetLockStaticUri.collectAsStateWithLifecycle()
    val staticImages by popupViewModel.staticImages.collectAsStateWithLifecycle()
    val watchPresetId by popupViewModel.quickSetWatchPresetId.collectAsStateWithLifecycle()
    val pujiePresets by popupViewModel.pujieWatchFaces.collectAsStateWithLifecycle()

    val actions = listOf(
        "random_image" to "随机图片",
        "random_video" to "随机视频",
        "static_image" to "静态图"
    )
    val isKillSwitch = homeAction == "static_image" && lockAction == "static_image"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "配置点按「KLVW 快捷设置」磁贴时的行为。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Home action
        Text("桌面", style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            actions.forEach { (value, label) ->
                FilterChip(
                    selected = homeAction == value,
                    onClick = { popupViewModel.setQuickSetHomeAction(value) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }
        if (homeAction == "static_image") {
            if (staticImages.isEmpty()) {
                Text(
                    "还没有保存静态图。请先在「KLVW 弹层菜单」中添加「静态图」动作。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                staticImages.forEach { img ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = homeStaticUri == img.uri.toString(),
                            onClick = { popupViewModel.setQuickSetHomeStaticUri(img.uri.toString()) }
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(img.displayName, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        HorizontalDivider(thickness = 0.5.dp)

        // Lock action
        Text("锁屏", style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            actions.forEach { (value, label) ->
                FilterChip(
                    selected = lockAction == value,
                    onClick = { popupViewModel.setQuickSetLockAction(value) },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }
        if (lockAction == "static_image") {
            if (staticImages.isEmpty()) {
                Text(
                    "还没有保存静态图。请先在「KLVW 弹层菜单」中添加「静态图」动作。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                staticImages.forEach { img ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = lockStaticUri == img.uri.toString(),
                            onClick = { popupViewModel.setQuickSetLockStaticUri(img.uri.toString()) }
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(img.displayName, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        HorizontalDivider(thickness = 0.5.dp)

        // Watch action
        Text("表盘", style = MaterialTheme.typography.labelMedium)
        if (pujiePresets.isEmpty()) {
            Text(
                "还没有保存 Pujie 表盘。请在下方「Pujie 表盘」区域添加。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(
                    selected = watchPresetId == null,
                    onClick = { popupViewModel.setQuickSetWatchPresetId(null) }
                )
                Spacer(Modifier.width(4.dp))
                Text("无（跳过表盘）", style = MaterialTheme.typography.bodySmall)
            }
            pujiePresets.forEach { preset ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = watchPresetId == preset.id,
                        onClick = { popupViewModel.setQuickSetWatchPresetId(preset.id) }
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(preset.displayName, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        if (isKillSwitch) {
            HorizontalDivider(thickness = 0.5.dp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    "桌面与锁屏都设为静态图时，此磁贴会变成总开关：点一下应用静态壁纸并停用全部 KLVW 壁纸功能；长按可重新启用。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }

        Text(
            "随机图片/视频时，磁贴会使用弹层「文件夹选择」里设置的默认文件夹。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun PopupItem.actionSubtitle(): String {
    val targetLabel = target.replaceFirstChar { it.uppercase() }
    return when (actionType) {
        "random_image"   -> "$targetLabel · Random Image"
        "random_video"   -> "$targetLabel · Random Video"
        "static_image"   -> "$targetLabel · Static Image"
        "restore"        -> "$targetLabel · Restore Previous"
        "icon_color"     -> "Icon Color · ${iconColor.replaceFirstChar { it.uppercase() }}"
        "folder_select"  -> "$targetLabel · Set ${mediaType.replaceFirstChar { it.uppercase() }} Folder"
        else             -> actionType
    }
}

@Composable
private fun OverlayPermissionRow() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                granted = Settings.canDrawOverlays(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            if (granted) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
        )
        Column(modifier = Modifier.weight(1f)) {
            Text("显示在最上层", style = MaterialTheme.typography.bodyMedium)
            Text(
                if (granted) "Granted — popup can overlay other apps"
                else "Not granted — popup may not show over other apps",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (!granted) {
            TextButton(onClick = {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                )
            }) { Text("授权") }
        }
    }
}

// ── Popup Appearance ──────────────────────────────────────────────────────────

private fun colorToHex(color: Color): String = "#%08X".format(color.toArgb())
private fun hexToColor(hex: String): Color? = try { Color(android.graphics.Color.parseColor(hex)) } catch (_: Exception) { null }

@Composable
private fun PujieWatchFaceSection(popupViewModel: KLVWPopupViewModel) {
    val context = LocalContext.current
    val presets by popupViewModel.pujieWatchFaces.collectAsStateWithLifecycle()

    val pujieInstalled = remember {
        try { context.packageManager.getPackageInfo("com.pujie.watchfaces", 0); true }
        catch (_: Exception) { false }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val bundle = result.data?.getBundleExtra("com.twofortyfouram.locale.intent.extra.BUNDLE")
                ?: return@rememberLauncherForActivityResult
            val watchFaceName = bundle.getString("watchface")
                ?: return@rememberLauncherForActivityResult
            val receiverClass = bundle.getString("net.dinglisch.android.tasker.extras.ACTION_RUNNER_CLASS")
                ?: "com.pujie.wristwear.pujieblack.tasker.EditPresetActivity\$TaskerWatchFaceReceiver"
            val inputClass = bundle.getString("net.dinglisch.android.tasker.extras.ACTION_INPUT_CLASS") ?: ""
            val newPreset = PujieWatchFacePreset(
                displayName = watchFaceName,
                watchFaceName = watchFaceName,
                receiverClass = receiverClass,
                inputClass = inputClass
            )
            popupViewModel.savePujieWatchFaces(presets + newPreset)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!pujieInstalled) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Warning, contentDescription = null,
                    modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                Text(
                    "未找到 Pujie 表盘应用",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        } else {
            if (presets.isEmpty()) {
                Text(
                    "还没有添加表盘。点「添加表盘」进行配置。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                presets.forEachIndexed { index, preset ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Watch, contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            preset.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { popupViewModel.savePujieWatchFaces(presets.toMutableList().also { it.removeAt(index) }) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "移除",
                                tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, modifier = Modifier.padding(vertical = 2.dp))
            }
            OutlinedButton(
                onClick = {
                    launcher.launch(
                        Intent("com.twofortyfouram.locale.intent.action.EDIT_SETTING").apply {
                            setClassName("com.pujie.watchfaces",
                                "com.pujie.wristwear.pujieblack.tasker.EditPresetActivity")
                            // Required by joaomgcd's TaskerPluginLibrary: signals a Tasker-compatible host
                            putExtra("com.twofortyfouram.locale.intent.extra.BUNDLE", Bundle())
                        }
                    )
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("添加表盘", style = MaterialTheme.typography.labelMedium)
            }
            Text(
                "在弹层菜单中添加「Pujie 表盘」项目后，可从弹层访问这些表盘。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DisplayControlPermissionsSection() {
    val context = LocalContext.current
    var phoneStateGranted by remember { mutableStateOf(false) }
    var usageAccessGranted by remember { mutableStateOf(false) }
    var deviceAdminActive by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                phoneStateGranted = androidx.core.content.ContextCompat.checkSelfPermission(
                    context, android.Manifest.permission.READ_PHONE_STATE
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED

                val appOps = context.getSystemService(android.app.AppOpsManager::class.java)
                usageAccessGranted = appOps.checkOpNoThrow(
                    android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), context.packageName
                ) == android.app.AppOpsManager.MODE_ALLOWED

                val dpm = context.getSystemService(android.app.admin.DevicePolicyManager::class.java)
                val adminComponent = android.content.ComponentName(context, com.klvw.wallpaper.tile.KLVWDeviceAdminReceiver::class.java)
                deviceAdminActive = dpm.isAdminActive(adminComponent)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val phoneStateRequest = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted -> phoneStateGranted = granted }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "解锁轮换等显示控制功能需要这些权限；不影响壁纸页与定时本身。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        listOf(
            Triple("Phone State", phoneStateGranted) { phoneStateRequest.launch(android.Manifest.permission.READ_PHONE_STATE) },
            Triple("Usage Access", usageAccessGranted) {
                context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
            Triple("Device Admin", deviceAdminActive) {
                val adminComponent = android.content.ComponentName(context, com.klvw.wallpaper.tile.KLVWDeviceAdminReceiver::class.java)
                context.startActivity(
                    Intent(android.app.admin.DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                        putExtra(android.app.admin.DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent)
                        putExtra(
                            android.app.admin.DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                            "Required for KLVW Display Control to read device lock state."
                        )
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
        ).forEach { (label, granted, grant) ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    if (granted) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                if (!granted) {
                    TextButton(onClick = grant) { Text("授权") }
                }
            }
        }
    }
}

@Composable
private fun DisplayControlSection(popupViewModel: KLVWPopupViewModel) {
    val homeUnlock by popupViewModel.displayControlHome.collectAsStateWithLifecycle()
    val lockUnlock by popupViewModel.displayControlLock.collectAsStateWithLifecycle()
    val resetHomeTimer by popupViewModel.displayControlResetHomeTimer.collectAsStateWithLifecycle()
    val resetLockTimer by popupViewModel.displayControlResetLockTimer.collectAsStateWithLifecycle()
    val anyHomeEnabled = homeUnlock
    val anyLockEnabled = lockUnlock

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("解锁时 — 轮换壁纸", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            "按屏幕开关；解锁时自动跟随当前桌面/锁屏是图片还是视频，再按优先级取文件夹（预设＞时段＞指定＞默认）。权限请到「高级功能」授权。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        listOf(
            Triple("home", "桌面解锁轮换", homeUnlock),
            Triple("lock", "锁屏解锁轮换", lockUnlock)
        ).forEach { (key, label, enabled) ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(
                    checked = enabled,
                    onCheckedChange = { popupViewModel.setDisplayControl(key, it) },
                    modifier = Modifier.height(24.dp)
                )
            }
        }

        if (anyHomeEnabled || anyLockEnabled) {
            HorizontalDivider()
            Text("解锁时重置定时", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (anyHomeEnabled) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Checkbox(checked = resetHomeTimer, onCheckedChange = { popupViewModel.setDisplayControlResetHomeTimer(it) })
                    Text("解锁时重置桌面定时", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (anyLockEnabled) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Checkbox(checked = resetLockTimer, onCheckedChange = { popupViewModel.setDisplayControlResetLockTimer(it) })
                    Text("解锁时重置锁屏定时", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun PopupAppearanceSection(popupViewModel: KLVWPopupViewModel) {
    val bgHex by popupViewModel.popupBgColor.collectAsStateWithLifecycle()
    val primaryHex by popupViewModel.popupPrimaryTextColor.collectAsStateWithLifecycle()
    val secondaryHex by popupViewModel.popupSecondaryTextColor.collectAsStateWithLifecycle()
    val timerHighlightHex by popupViewModel.popupTimerHighlightColor.collectAsStateWithLifecycle()
    val timerBorderHex by popupViewModel.popupTimerBorderColor.collectAsStateWithLifecycle()

    val themeSurface = MaterialTheme.colorScheme.surface
    val themeOnSurface = MaterialTheme.colorScheme.onSurface
    val themeOnSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val themePrimary = MaterialTheme.colorScheme.primary

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            "自定义弹层颜色。保持「默认」则跟随系统主题。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(4.dp))
        ColorPickerRow(
            label = "背景色",
            storedHex = bgHex,
            defaultColor = themeSurface.copy(alpha = 0.95f),
            onColorChange = { popupViewModel.setPopupBgColor(it) }
        )
        HorizontalDivider(thickness = 0.5.dp)
        ColorPickerRow(
            label = "主文字颜色",
            storedHex = primaryHex,
            defaultColor = themeOnSurface,
            onColorChange = { popupViewModel.setPopupPrimaryTextColor(it) }
        )
        HorizontalDivider(thickness = 0.5.dp)
        ColorPickerRow(
            label = "次文字颜色",
            storedHex = secondaryHex,
            defaultColor = themeOnSurfaceVariant,
            onColorChange = { popupViewModel.setPopupSecondaryTextColor(it) }
        )
        HorizontalDivider(thickness = 0.5.dp)
        ColorPickerRow(
            label = "定时间隔高亮色",
            storedHex = timerHighlightHex,
            defaultColor = themePrimary.copy(alpha = 0.35f),
            onColorChange = { popupViewModel.setPopupTimerHighlightColor(it) }
        )
        HorizontalDivider(thickness = 0.5.dp)
        ColorPickerRow(
            label = "定时分区边框色",
            storedHex = timerBorderHex,
            defaultColor = Color.White.copy(alpha = 0.15f),
            onColorChange = { popupViewModel.setPopupTimerBorderColor(it) }
        )
    }
}

@Composable
private fun ColorPickerRow(
    label: String,
    storedHex: String?,
    defaultColor: Color,
    onColorChange: (String?) -> Unit
) {
    val resolvedColor = storedHex?.let { hexToColor(it) } ?: defaultColor
    var expanded by remember { mutableStateOf(false) }

    var alpha by remember { mutableFloatStateOf(resolvedColor.alpha * 255f) }
    var red   by remember { mutableFloatStateOf(resolvedColor.red   * 255f) }
    var green by remember { mutableFloatStateOf(resolvedColor.green * 255f) }
    var blue  by remember { mutableFloatStateOf(resolvedColor.blue  * 255f) }

    LaunchedEffect(storedHex) {
        val c = storedHex?.let { hexToColor(it) } ?: defaultColor
        alpha = c.alpha * 255f
        red   = c.red   * 255f
        green = c.green * 255f
        blue  = c.blue  * 255f
    }

    val previewColor = Color(red / 255f, green / 255f, blue / 255f, alpha / 255f)

    fun commitColor() {
        onColorChange(colorToHex(Color(red / 255f, green / 255f, blue / 255f, alpha / 255f)))
    }

    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                    .background(previewColor)
            )
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            if (storedHex != null) {
                TextButton(
                    onClick = { onColorChange(null) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) { Text("默认", style = MaterialTheme.typography.labelSmall) }
            }
            IconButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                @Composable
                fun SliderRow(ch: String, value: Float, onValueChange: (Float) -> Unit) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(ch, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(16.dp))
                        Slider(
                            value = value,
                            onValueChange = onValueChange,
                            onValueChangeFinished = { commitColor() },
                            valueRange = 0f..255f,
                            modifier = Modifier.weight(1f)
                        )
                        Text(value.toInt().toString(), style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(28.dp))
                    }
                }
                SliderRow("A", alpha) { alpha = it }
                SliderRow("R", red)   { red   = it }
                SliderRow("G", green) { green = it }
                SliderRow("B", blue)  { blue  = it }
            }
        }
    }
}

@Composable
private fun TimerNotificationSection(popupViewModel: KLVWPopupViewModel) {
    val enabled by popupViewModel.timerUnlockNotification.collectAsStateWithLifecycle()
    val onlyWhenRunning by popupViewModel.timerNotificationOnlyWhenRunning.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Timer, contentDescription = null, modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("解锁时显示定时状态", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "解锁时显示通知，提示各定时器剩余时间。" +
                    "Expand it to pause or reset individual timers.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = enabled,
                onCheckedChange = { popupViewModel.setTimerUnlockNotification(it) },
                modifier = Modifier.height(24.dp)
            )
        }
        if (enabled) {
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 34.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("仅在运行时显示", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "全部定时器暂停时隐藏通知。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = onlyWhenRunning,
                    onCheckedChange = { popupViewModel.setTimerNotificationOnlyWhenRunning(it) },
                    modifier = Modifier.height(24.dp)
                )
            }
        }
    }
}

@Composable
private fun TimerGlobalOffSection(popupViewModel: KLVWPopupViewModel) {
    val pauseOnGlobalOff by popupViewModel.pauseTimersOnGlobalOff.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.PauseCircle, contentDescription = null, modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("全局关闭时暂停定时", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "按下「全局关闭」快捷设置按钮时，所有运行中的定时器会暂停。" +
                    "automatically. Resume them from the timer notification.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = pauseOnGlobalOff,
                onCheckedChange = { popupViewModel.setPauseTimersOnGlobalOff(it) },
                modifier = Modifier.height(24.dp)
            )
        }
    }
}

private val SETTINGS_TIMER_INTERVALS = listOf(5, 10, 15, 30, 45, 60, 120, 240, 480, 1440)

private fun settingsMinuteLabel(min: Int): String =
    if (min < 60) "${min} 分钟" else "${min / 60} 小时"

private fun settingsFormatCountdown(remainingMs: Long): String {
    if (remainingMs <= 0L) return "即将切换"
    val totalSec = remainingMs / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return when {
        h > 0 -> "%d:%02d:%02d".format(h, m, s)
        else -> "%d:%02d".format(m, s)
    }
}

private data class SettingsTimerRow(
    val key: String,
    val label: String,
    val enabled: Boolean,
    val intervalMin: Int
)

@Composable
private fun TimerControlSettingsSection(popupViewModel: KLVWPopupViewModel) {
    val homeEnabled by popupViewModel.homeTimerEnabled.collectAsStateWithLifecycle()
    val homeInterval by popupViewModel.homeTimerIntervalMin.collectAsStateWithLifecycle()
    val lockEnabled by popupViewModel.lockTimerEnabled.collectAsStateWithLifecycle()
    val lockInterval by popupViewModel.lockTimerIntervalMin.collectAsStateWithLifecycle()
    val homePol by popupViewModel.homeTimerPauseOnLock.collectAsStateWithLifecycle()
    val lockPol by popupViewModel.lockTimerPauseOnLock.collectAsStateWithLifecycle()
    val timerPaused by popupViewModel.timerPaused.collectAsStateWithLifecycle()
    val nextFireTimes by popupViewModel.timerNextFireTimes.collectAsStateWithLifecycle()

    val timers = listOf(
        SettingsTimerRow("home", "桌面定时", homeEnabled, homeInterval),
        SettingsTimerRow("lock", "锁屏定时", lockEnabled, lockInterval)
    )
    val pauseOnLock = mapOf(
        "home" to homePol,
        "lock" to lockPol
    )

    val activeTimers = timers.filter { it.enabled }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Only tick while at least one timer is on (countdown UI).
    LaunchedEffect(activeTimers.isNotEmpty()) {
        if (activeTimers.isEmpty()) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(1000)
            now = System.currentTimeMillis()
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
            "按屏幕开关定时；触发时自动跟随当前是图片还是视频，再按优先级取文件夹（预设＞时段＞指定＞默认）。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.45f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("运行状态", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (activeTimers.isEmpty()) {
                Text(
                    "当前没有开启的定时器",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                activeTimers.forEach { row ->
                    val paused = timerPaused[row.key] == true
                    val fireAt = nextFireTimes[row.key]
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(row.label, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f))
                        when {
                            paused -> Text(
                                "已暂停",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            fireAt != null -> Text(
                                "${settingsFormatCountdown(fireAt - now)} 后",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }

        timers.forEach { row ->
            val paused = timerPaused[row.key] == true
            val listState = rememberLazyListState()
            val selectedIndex = SETTINGS_TIMER_INTERVALS.indexOf(row.intervalMin).coerceAtLeast(0)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                    Text(row.label, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f))
                    if (row.enabled && paused) {
                        Text(
                            "已暂停",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                    }
                    if (row.enabled) {
                        IconButton(
                            onClick = {
                                if (paused) popupViewModel.resumeTimer(row.key)
                                else popupViewModel.pauseTimer(row.key)
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                if (paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                contentDescription = if (paused) "继续" else "暂停",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                Switch(
                        checked = row.enabled,
                        onCheckedChange = { popupViewModel.setTimerEnabled(row.key, it) },
                    modifier = Modifier.height(24.dp)
                )
            }
                if (row.enabled) {
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val density = LocalDensity.current
                        val viewportPx = with(density) { maxWidth.toPx() }
                        val chipHalfPx = with(density) { 36.dp.toPx() }
                        LaunchedEffect(selectedIndex) {
                            listState.animateScrollToItem(
                                selectedIndex,
                                scrollOffset = -(viewportPx / 2 - chipHalfPx).toInt()
                            )
                        }
                        LazyRow(
                            state = listState,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(horizontal = 2.dp)
                        ) {
                            lazyItems(SETTINGS_TIMER_INTERVALS) { min ->
                                FilterChip(
                                    selected = row.intervalMin == min,
                                    onClick = { popupViewModel.setTimerInterval(row.key, min) },
                                    label = {
                                        Text(
                                            settingsMinuteLabel(min),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "锁屏时暂停",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = pauseOnLock[row.key] == true,
                            onCheckedChange = { popupViewModel.setTimerPauseOnLock(row.key, it) },
                            modifier = Modifier.height(20.dp)
                        )
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun ImageGridSettingsSection(viewModel: WallpaperViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            "桌面 / 锁屏各自开关。开启后，对该屏解析到的图片文件夹做 N 格拼装；定时器、解锁、双击换整组。视频不受影响。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        MediaGridScreenRow(
            title = "桌面宫格",
            mode = state.homeImageGridMode,
            size = state.homeImageGridSize,
            onMode = { viewModel.setImageGridMode(WallpaperTarget.HOME, it) },
            onSize = { viewModel.setImageGridSize(WallpaperTarget.HOME, it) }
        )
        HorizontalDivider(thickness = 0.5.dp)
        MediaGridScreenRow(
            title = "锁屏宫格",
            mode = state.lockImageGridMode,
            size = state.lockImageGridSize,
            onMode = { viewModel.setImageGridMode(WallpaperTarget.LOCK, it) },
            onSize = { viewModel.setImageGridSize(WallpaperTarget.LOCK, it) }
        )
    }
}

@Composable
private fun VideoGridSettingsSection(viewModel: WallpaperViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            "桌面 / 锁屏各自开关。开启后从该屏视频文件夹选出 N 格同屏播放（每格按格子尺寸限缓冲，减轻多路解码压力）；定时器、解锁、立即更换、双击（桌面）换整组。解码/内存不足时会回退为单路视频。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        MediaGridScreenRow(
            title = "桌面视频宫格",
            mode = state.homeVideoGridMode,
            size = state.homeVideoGridSize,
            onMode = { viewModel.setVideoGridMode(WallpaperTarget.HOME, it) },
            onSize = { viewModel.setVideoGridSize(WallpaperTarget.HOME, it) }
        )
        HorizontalDivider(thickness = 0.5.dp)
        MediaGridScreenRow(
            title = "锁屏视频宫格",
            mode = state.lockVideoGridMode,
            size = state.lockVideoGridSize,
            onMode = { viewModel.setVideoGridMode(WallpaperTarget.LOCK, it) },
            onSize = { viewModel.setVideoGridSize(WallpaperTarget.LOCK, it) }
        )
        HorizontalDivider(thickness = 0.5.dp)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("解码错峰", style = MaterialTheme.typography.bodyMedium)
            Text(
                "桌面与锁屏共用。多格依次启动/换片的间隔，缩短峰值解码压力；双开时不会自动加大错峰。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                VideoGridStagger.OPTIONS_MS.forEach { ms ->
                    FilterChip(
                        selected = state.videoGridStaggerMs == ms,
                        onClick = { viewModel.setVideoGridStaggerMs(ms) },
                        label = { Text(VideoGridStagger.labelZh(ms)) }
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaGridScreenRow(
    title: String,
    mode: String,
    size: Int,
    onMode: (String) -> Unit,
    onSize: (Int) -> Unit
) {
    val enabled = ImageGrid.isEnabled(mode)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Switch(
                checked = enabled,
                onCheckedChange = { on ->
                    onMode(if (on) ImageGrid.MODE_AUTO else ImageGrid.MODE_OFF)
                },
                modifier = Modifier.height(24.dp)
            )
        }
        if (enabled) {
            Text("格数", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(4 to "4格(2×2)", 6 to "6格(2×3)", 8 to "8格(2×4)").forEach { (value, label) ->
                    FilterChip(
                        selected = size == value,
                        onClick = { onSize(value) },
                        label = { Text(label) }
                    )
                }
            }
        }
    }
}

@Composable
private fun WallpaperDisplaySection(
    viewModel: WallpaperViewModel,
    onOpenSharpnessLogs: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("适应模式", style = MaterialTheme.typography.bodyMedium)
            Text(
                "图片与视频均生效。填充：裁切铺满；适应：完整显示可留黑边；拉伸：强制铺满（视频近似为填充）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "fill" to "填充",
                    "fit" to "适应",
                    "stretch" to "拉伸"
                ).forEach { (value, label) ->
                    FilterChip(
                        selected = state.wallpaperScaleMode == value,
                        onClick = { viewModel.setWallpaperScaleMode(value) },
                        label = { Text(label) }
                    )
                }
            }
        }

        HorizontalDivider(thickness = 0.5.dp)

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("视频清晰度", style = MaterialTheme.typography.bodyMedium)
            Text(
                "省电：跟随系统小缓冲；标准：按片源解码；高清：尽量更大解码缓冲。均不强制 setFixedSize。切换后需重新应用或等壁纸重载。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VideoSharpnessMode.entries.forEach { mode ->
                    FilterChip(
                        selected = state.videoSharpnessMode == mode.prefValue,
                        onClick = { viewModel.setVideoSharpnessMode(mode.prefValue) },
                        label = { Text(mode.labelZh) }
                    )
                }
            }
            TextButton(onClick = onOpenSharpnessLogs) {
                Icon(Icons.Default.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("清晰度诊断日志")
            }
        }

        HorizontalDivider(thickness = 0.5.dp)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("自动旋转适配", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "方向与屏幕不一致时自动旋转 90°（图片与视频均支持）。可再选顺时针或逆时针。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = state.rotateMismatchEnabled,
                onCheckedChange = { viewModel.setRotateMismatchEnabled(it) },
                modifier = Modifier.height(24.dp)
            )
        }

        if (state.rotateMismatchEnabled) {
            Text("旋转方向", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.rotateMismatchCw,
                    onClick = { viewModel.setRotateMismatchCw(true) },
                    label = { Text("顺时针") }
                )
                FilterChip(
                    selected = !state.rotateMismatchCw,
                    onClick = { viewModel.setRotateMismatchCw(false) },
                    label = { Text("逆时针") }
                )
            }
        }
    }
}

@Composable
private fun SettingsGroupLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
    )
}

@Composable
private fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        content()
    }
}

@Composable
private fun SettingToggle(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (trailing != null) trailing()
        else TextButton(onClick = onClick) { Text("打开") }
    }
}

// ── KLVW Watch ────────────────────────────────────────────────────────────────

@Composable
private fun KLVWWatchSection(popupViewModel: KLVWPopupViewModel) {
    val watchJson by popupViewModel.watchItemsJson.collectAsStateWithLifecycle()
    val imageFolders by popupViewModel.imageFolders.collectAsStateWithLifecycle()
    val videoFolders by popupViewModel.videoFolders.collectAsStateWithLifecycle()
    val globalOffVibrate by popupViewModel.watchGlobalOffVibrate.collectAsStateWithLifecycle()
    var items by remember(watchJson) {
        mutableStateOf(WatchPopupItem.listFromJson(watchJson))
    }
    var showEditor by remember { mutableStateOf(false) }
    var editingItem by remember { mutableStateOf<WatchPopupItem?>(null) }
    var showSideload by remember { mutableStateOf(false) }

    fun save(updated: List<WatchPopupItem>) {
        items = updated
        popupViewModel.saveWatchItems(updated.toWatchJsonString())
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "为 Galaxy Watch 配置动作。手表应用打开时会拉取此列表。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "还没有手表项目。点「添加手表项目」开始。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items.forEachIndexed { index, item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = when (item.actionType) {
                            "random_image" -> Icons.Default.Shuffle
                            "random_video" -> Icons.Default.VideoLibrary
                            "restore"      -> Icons.Default.Restore
                            "global_off"   -> Icons.Default.PowerSettingsNew
                            "timers"       -> Icons.Default.Timer
                            else           -> Icons.Default.TouchApp
                        },
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = if (item.actionType == "global_off")
                            MaterialTheme.colorScheme.error
                        else
                            MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.label, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            buildString {
                                append(item.actionType.replace("_", " "))
                                if (item.target.isNotBlank() &&
                                    item.actionType != "global_off" &&
                                    item.actionType != "restore" &&
                                    item.actionType != "timers")
                                    append(" · ${item.target}")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { save(items.toMutableList().also { it.add(index - 1, it.removeAt(index)) }) },
                        enabled = index > 0) {
                        Icon(Icons.Default.KeyboardArrowUp, null, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { save(items.toMutableList().also { it.add(index + 1, it.removeAt(index)) }) },
                        enabled = index < items.lastIndex) {
                        Icon(Icons.Default.KeyboardArrowDown, null, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { editingItem = item; showEditor = true }) {
                        Icon(Icons.Default.Edit, null, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { save(items.filter { it.id != item.id }) }) {
                        Icon(Icons.Default.Delete, null, modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("全局关闭时震动", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "从手表触发「全局关闭」时震动手机",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = globalOffVibrate,
                onCheckedChange = { popupViewModel.setWatchGlobalOffVibrate(it) }
            )
        }

        Button(
            onClick = { editingItem = null; showEditor = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("添加手表项目")
        }

        WatchSideloadCard(expanded = showSideload, onToggle = { showSideload = !showSideload })
    }

    if (showEditor) {
        WatchItemEditorDialog(
            initial    = editingItem,
            imageFolders = imageFolders.map { it.uri },
            videoFolders = videoFolders.map { it.uri },
            onSave = { newItem ->
                save(
                    if (editingItem != null) items.map { if (it.id == editingItem!!.id) newItem else it }
                    else items + newItem
                )
                showEditor = false
                editingItem = null
            },
            onDismiss = { showEditor = false; editingItem = null }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WatchItemEditorDialog(
    initial: WatchPopupItem?,
    imageFolders: List<String>,
    videoFolders: List<String>,
    onSave: (WatchPopupItem) -> Unit,
    onDismiss: () -> Unit
) {
    var label      by remember(initial) { mutableStateOf(initial?.label ?: "") }
    var actionType by remember(initial) { mutableStateOf(initial?.actionType ?: "random_image") }
    var target     by remember(initial) { mutableStateOf(initial?.target ?: "home") }
    var folderUri  by remember(initial) { mutableStateOf(initial?.folderUri ?: "") }
    var labelError by remember { mutableStateOf(false) }

    val watchActions = listOf("random_image", "random_video", "restore", "global_off", "timers")
    val actionLabels = mapOf(
        "random_image" to "随机图片",
        "random_video" to "随机视频",
        "restore"      to "Restore",
        "global_off"   to "Global Off",
        "timers"       to "Timers"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial != null) "Edit Watch Item" else "添加手表项目") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it; labelError = false },
                    label = { Text("标签") },
                    isError = labelError,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("动作类型", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    watchActions.forEach { type ->
                        FilterChip(
                            selected = actionType == type,
                            onClick  = {
                                actionType = type
                                if (type == "restore" || type == "global_off" || type == "timers") {
                                    target    = "home"
                                    folderUri = ""
                                }
                            },
                            label = { Text(actionLabels[type] ?: type) }
                        )
                    }
                }

                if (actionType == "random_image" || actionType == "random_video") {
                    Text("应用到", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("home", "lock", "both").forEach { t ->
                            FilterChip(
                                selected = target == t,
                                onClick  = { target = t },
                                label    = { Text(t.replaceFirstChar { it.uppercase() }) }
                            )
                        }
                    }

                    val folders = if (actionType == "random_image") imageFolders else videoFolders
                    if (folders.isNotEmpty()) {
                        Text("来源文件夹（可选）", style = MaterialTheme.typography.labelMedium)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilterChip(
                                selected = folderUri.isBlank(),
                                onClick  = { folderUri = "" },
                                label    = { Text("默认文件夹") }
                            )
                            folders.forEach { uri ->
                                val name = Uri.parse(uri).lastPathSegment?.substringAfterLast(':') ?: uri
                                FilterChip(
                                    selected = folderUri == uri,
                                    onClick  = { folderUri = uri },
                                    label    = { Text(name, maxLines = 1) }
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (label.isBlank()) { labelError = true; return@TextButton }
                onSave(
                    WatchPopupItem(
                        id         = initial?.id ?: java.util.UUID.randomUUID().toString(),
                        label      = label.trim(),
                        actionType = actionType,
                        target     = target,
                        folderUri  = folderUri
                    )
                )
            }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun WatchSideloadCard(expanded: Boolean, onToggle: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Watch, null, modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Text("安装手表应用", modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium)
            Icon(
                if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HorizontalDivider()
                Spacer(Modifier.height(4.dp))
                Text("将 KLVW Watch 侧载到 Galaxy Watch：",
                    style = MaterialTheme.typography.bodySmall)
                Text("1. 手表：设置 → 开发者选项 → 无线调试 → 开启",
                    style = MaterialTheme.typography.bodySmall)
                Text("2. 电脑：用 ADB 配对并连接",
                    style = MaterialTheme.typography.bodySmall)
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(
                        "   adb pair <ip>:<pairing-port>\n   adb connect <ip>:<port>",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                    )
                }
                Text("3. 安装手表 APK：",
                    style = MaterialTheme.typography.bodySmall)
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(
                        "   adb install -r wear/build/outputs/apk/debug/wear-debug.apk",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                    )
                }
                Text("4. 在手表应用列表中打开「KLVW Watch」。",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun AerStorageSection(popupViewModel: KLVWPopupViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var isMounted by remember { mutableStateOf(AerLockStore.isMounted) }
    val aerUnmountOnLock by popupViewModel.aerUnmountOnLock.collectAsStateWithLifecycle()
    val aerAutoUnmountMinutes by popupViewModel.aerAutoUnmountMinutes.collectAsStateWithLifecycle()
    var showAutoUnmountDialog by remember { mutableStateOf(false) }
    var autoUnmountInput by remember { mutableStateOf("") }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) isMounted = AerLockStore.isMounted
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                if (isMounted) Icons.Default.LockOpen else Icons.Default.Lock,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = if (isMounted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(modifier = Modifier.weight(1f)) {
                Text("状态", style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (isMounted) "Mounted — external apps can see files" else "Unmounted — private from external apps",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (isMounted) {
                OutlinedButton(onClick = {
                    AerLockStore.unmount(context)
                    isMounted = false
                }) { Text("卸载") }
            } else {
                Button(onClick = {
                    context.startActivity(Intent(context, AerMountActivity::class.java))
                }) { Text("挂载") }
            }
        }
        HorizontalDivider(thickness = 0.5.dp)
        SettingToggle(
            icon = Icons.Default.ScreenLockPortrait,
            title = "设备锁屏时卸载",
            subtitle = "熄屏时自动卸载 Aer（外部应用不可见）",
            checked = aerUnmountOnLock,
            onCheckedChange = { popupViewModel.setAerUnmountOnLock(it) }
        )
        HorizontalDivider(thickness = 0.5.dp)
        SettingAction(
            icon = Icons.Default.Timer,
            title = "超时后卸载",
            subtitle = if (aerAutoUnmountMinutes > 0)
                "Automatically locks after $aerAutoUnmountMinutes minute${if (aerAutoUnmountMinutes != 1) "s" else ""}"
            else
                "Disabled — tap to set a timeout",
            onClick = {
                autoUnmountInput = if (aerAutoUnmountMinutes > 0) aerAutoUnmountMinutes.toString() else ""
                showAutoUnmountDialog = true
            }
        )
        HorizontalDivider(thickness = 0.5.dp)
        SettingAction(
            icon = Icons.Default.FolderOpen,
            title = "在文件应用中打开",
            subtitle = "在系统文件管理器中浏览与播放",
            onClick = { AerShell.open(context) }
        )
        HorizontalDivider(thickness = 0.5.dp)
        SettingAction(
            icon = Icons.Default.FolderSpecial,
            title = "管理 Aer 存储",
            subtitle = "导入文件，并可把图片设为壁纸",
            onClick = { context.startActivity(Intent(context, AerActivity::class.java)) }
        )
        HorizontalDivider(thickness = 0.5.dp)
        Text(
            "Aer 文件保存在应用私有存储。可在「文件应用」中用系统文件管理器浏览，并用默认播放器播放视频。用「管理」导入媒体。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = MaterialTheme.typography.bodySmall.lineHeight
        )
    }

    if (showAutoUnmountDialog) {
        AlertDialog(
            onDismissRequest = { showAutoUnmountDialog = false },
            title = { Text("超时后卸载") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "输入超时分钟数（0 或留空表示关闭）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = autoUnmountInput,
                        onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 4) autoUnmountInput = it },
                        label = { Text("分钟") },
                        singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val minutes = autoUnmountInput.toIntOrNull() ?: 0
                    popupViewModel.setAerAutoUnmountMinutes(minutes)
                    showAutoUnmountDialog = false
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showAutoUnmountDialog = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun CurrentSchemeBanner(viewModel: WallpaperViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val groupsJson by viewModel.scheduleGroupsJson.collectAsStateWithLifecycle()
    val activeId by viewModel.scheduleActiveGroupId.collectAsStateWithLifecycle()
    val groups = remember(groupsJson) {
        com.klvw.wallpaper.data.model.ScheduleGroup.listFromJson(groupsJson)
    }
    val activeGroupName = groups.find { it.id == activeId }?.name
    val hasTabbar = listOf(
        state.activeHomeImageFolderUri,
        state.activeHomeVideoFolderUri,
        state.activeLockImageFolderUri,
        state.activeLockVideoFolderUri
    ).any { !it.isNullOrBlank() }

    // Button-state only: each layer has its own store; no mixing.
    val (title, detail) = when {
        state.presetEnabled -> {
            val cfg = state.presetSlots[state.presetActiveSlot]
            val home = if (cfg?.homeIsVideo == true) "视频" else "图片"
            val lock = if (cfg?.lockIsVideo == true) "视频" else "图片"
            val homeSrc = if (cfg?.homeSource == "folder") "文件夹" else "文件"
            val lockSrc = if (cfg?.lockSource == "folder") "文件夹" else "文件"
            "当前方案：预设${state.presetActiveSlot}" to
                "读预设仓 · 桌面 $home/$homeSrc · 锁屏 $lock/$lockSrc"
        }
        state.scheduleEnabled -> {
            val name = activeGroupName?.let { "「$it」" } ?: "（未选分组）"
            "当前方案：时段" to "读时段仓 · 分组 $name"
        }
        hasTabbar -> {
            "当前方案：壁纸页指定" to "读指定仓（桌面/锁屏 × 图/视频分开存）"
        }
        else -> {
            "当前方案：默认文件夹" to "读默认仓（文件夹管理中的桌面/锁屏默认）"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "优先级：预设开 ＞ 时段开 ＞ 壁纸页指定 ＞ 默认（分仓，不串写）",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun FolderHideSettingsSection(viewModel: WallpaperViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "开启后，带隐私标记的文件夹会从壁纸页、文件夹管理、弹层等列表中消失。开启后本区隐藏，只能用磁贴关闭。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
        )
        SettingToggle(
            icon = Icons.Default.VisibilityOff,
            title = "启用文件夹隐藏",
            subtitle = "与快捷设置磁贴同步",
            checked = state.folderHideMode,
            onCheckedChange = { viewModel.setFolderHideMode(it) }
        )
        OutlinedButton(
            onClick = {
                requestAddFolderHideTile(context) { msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
        ) {
            Icon(Icons.Default.AddToHomeScreen, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("添加「文件夹隐藏」磁贴")
        }
    }
}

private fun requestAddFolderHideTile(context: android.content.Context, onMsg: (String) -> Unit) {
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
        onMsg("请下拉快捷设置 → 编辑，手动添加「文件夹隐藏」")
        return
    }
    try {
        val sbm = context.getSystemService(android.app.StatusBarManager::class.java) ?: run {
            onMsg("无法打开磁贴添加面板")
            return
        }
        val component = android.content.ComponentName(
            context,
            com.klvw.wallpaper.tile.FolderHideTileService::class.java
        )
        val icon = android.graphics.drawable.Icon.createWithResource(
            context,
            com.klvw.wallpaper.R.drawable.ic_qs_folder_hide
        )
        val executor = java.util.concurrent.Executor { it.run() }
        sbm.requestAddTileService(
            component,
            context.getString(com.klvw.wallpaper.R.string.folder_hide_tile_label),
            icon,
            executor
        ) { result ->
            val msg = when (result) {
                android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                    "已添加文件夹隐藏磁贴"
                android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                    "磁贴已在快捷设置中"
                android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED ->
                    "未添加（可稍后在系统编辑页添加）"
                else -> "请在系统快捷设置编辑页中添加「文件夹隐藏」"
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post { onMsg(msg) }
        }
    } catch (_: Exception) {
        onMsg("请下拉快捷设置 → 编辑，手动添加「文件夹隐藏」")
    }
}
