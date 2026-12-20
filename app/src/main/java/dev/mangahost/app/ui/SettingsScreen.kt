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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mangahost.app.core.AppSettings
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.preference.ArrowPreference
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
    onOpenLog: () -> Unit = {},
) {
    val topInset = LocalTopBarInset.current
    val bottomLimit = LocalScrollBottomLimit.current
    val listState = rememberLazyListState()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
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
        // ── 日志 ──────────────────────────────────────────────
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
