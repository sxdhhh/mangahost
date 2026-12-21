package dev.mangahost.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import top.yukonga.miuix.kmp.utils.overScrollVertical
import androidx.compose.ui.unit.dp
import dev.mangahost.app.core.AppSettings
import dev.mangahost.app.core.ImageCache
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 设置 Tab（外观 / 关于 / 启动选项；参考 Praxis 的设置页分组结构）。
 *
 * 结构：`SmallTitle` + `Card` + miuix 偏好组件（`ArrowPreference` /
 * `SwitchPreference` / `OverlayDropdownPreference`）。
 * 滚动容器：根 `LazyColumn` 铺 `surface` 底色，`contentPadding.top = LocalTopBarInset`
 * （内容初始在顶栏下方、滚动时可穿过），`contentPadding.bottom = 24dp + LocalScrollBottomLimit
 * （底栏浮层不占内容区、只加滚动限位）。
 */
@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    onOpenAbout: () -> Unit = {},
    onOpenAppearance: () -> Unit = {},
    onOpenAstroBox: () -> Unit = {},
    onOpenSources: () -> Unit = {},
    onOpenLog: () -> Unit = {},
    onOpenDebug: () -> Unit = {},
) {
    val topInset = LocalTopBarInset.current
    val bottomLimit = LocalScrollBottomLimit.current
    val listState = rememberLazyListState()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .overScrollVertical()
            .background(MiuixTheme.colorScheme.surface),
        state = listState,
        contentPadding = PaddingValues(
            top = topInset,
            bottom = 24.dp + bottomLimit,
        ),
    ) {
        // ── 外观 ──────────────────────────────────────────────
        item { SmallTitle("外观") }
        item {
            Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                ArrowPreference(
                    title = "外观",
                    summary = "主题、取色与调色板",
                    onClick = onOpenAppearance,
                )
            }
        }
        // ── 同步 ──────────────────────────────────────────────
        item { SmallTitle("同步") }
        item {
            Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                ArrowPreference(
                    title = "连接 AstroBox",
                    summary = "本地 API 配对、设备查看与安装自签 RPK",
                    onClick = onOpenAstroBox,
                )
            }
        }
        // ── 调试 ──────────────────────────────────────────────
        item { SmallTitle("调试") }
        item {
            Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                ArrowPreference(
                    title = "调试",
                    summary = "设备信息、闪退测试、开发操作",
                    onClick = onOpenDebug,
                )
            }
        }
        // ── 日志 ──────────────────────────────────────────────
        item { SmallTitle("源") }
        item {
            Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                ArrowPreference(
                    title = "源列表",
                    summary = "内置源更新状态与已部署源管理",
                    onClick = onOpenSources,
                )
            }
        }
        item { SmallTitle("日志") }
        item {
            Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                ArrowPreference(
                    title = "日志",
                    summary = "运行日志与诊断（server / 同步 / astrabox / appcall）",
                    onClick = onOpenLog,
                )
            }
        }
        // ── 漫画图片缓存 ──────────────────────────────────────
        item { SmallTitle("漫画图片缓存") }
        item {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            var sizeText by remember { mutableStateOf(formatSize(ImageCache.diskSize(ctx))) }
            var clarity by remember { mutableStateOf(AppSettings.imageClarity) }
            LaunchedEffect(Unit) {
                ImageCache.janitor(ctx)
                sizeText = formatSize(ImageCache.diskSize(ctx))
            }
            Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                ArrowPreference(
                    title = "清理图片缓存",
                    summary = "当前 $sizeText",
                    onClick = {
                        ImageCache.clearDisk(ctx)
                        sizeText = formatSize(ImageCache.diskSize(ctx))
                    },
                )
                OverlayDropdownPreference(
                    items = AppSettings.ImageClarity.entries.map { it.label },
                    selectedIndex = clarity.ordinal,
                    title = "图片清晰度",
                    summary = clarity.label,
                    onSelectedIndexChange = { idx ->
                        clarity = AppSettings.ImageClarity.entries[idx]
                        AppSettings.imageClarity = clarity
                    },
                )
            }
        }
        // ── 关于 ──────────────────────────────────────────────
        item { SmallTitle("关于") }
        item {
            Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                ArrowPreference(
                    title = "关于 MangaHost",
                    summary = "版本、作者、仓库与交流群",
                    onClick = onOpenAbout,
                )
            }
        }
    }
}

/** 字节 → 「320 MB」。 */
private fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024L -> "${bytes / (1024 * 1024)} MB"
    bytes >= 1024L -> "${bytes / 1024} KB"
    else -> "$bytes B"
}
