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
import dev.mangahost.app.core.HostOrchestrator
import dev.mangahost.app.core.Repositories
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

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
        // ── 启动 ──────────────────────────────────────────────
        item { SmallTitle("启动") }
        item {
            Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                OverlayDropdownPreference(
                    items = Repositories.ALL.map { it.title },
                    selectedIndex = Repositories.ALL.indexOfFirst { it.id == AppSettings.selectedRepoId }
                        .coerceAtLeast(0),
                    title = "上游仓库",
                    summary = "选哪个仓库就启哪个服务",
                    onSelectedIndexChange = { index ->
                        Repositories.ALL.getOrNull(index)?.let { AppSettings.setSelectedRepo(it.id) }
                    },
                )
                OverlayDropdownPreference(
                    items = HostOrchestrator.SourceMode.entries.map { it.label },
                    selectedIndex = HostOrchestrator.SourceMode.entries.indexOf(AppSettings.sourceMode)
                        .coerceAtLeast(0),
                    title = "源",
                    summary = "上游仓库从官方源或镜像源拉取",
                    onSelectedIndexChange = { index ->
                        HostOrchestrator.SourceMode.entries.getOrNull(index)
                            ?.let { AppSettings.setSourceMode(it) }
                    },
                )
            }
        }

        // ── 外观 ──────────────────────────────────────────────
        item { SmallTitle("外观") }
        item {
            Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                val modes = AppSettings.ThemeMode.entries
                OverlayDropdownPreference(
                    items = modes.map { it.label },
                    selectedIndex = modes.indexOf(AppSettings.themeMode).coerceAtLeast(0),
                    title = "主题模式",
                    summary = "跟随系统 / 浅色 / 深色",
                    onSelectedIndexChange = { index ->
                        modes.getOrNull(index)?.let { AppSettings.setThemeMode(it) }
                    },
                )
                SwitchPreference(
                    checked = AppSettings.monetEnabled,
                    onCheckedChange = { AppSettings.setMonet(it) },
                    title = "跟随壁纸取色（莫奈）",
                    summary = "关闭后使用默认品牌色",
                )
                val palettes = ThemePaletteStyle.entries
                OverlayDropdownPreference(
                    items = palettes.map { AppSettings.paletteLabel(it) },
                    selectedIndex = palettes.indexOf(AppSettings.paletteStyle).coerceAtLeast(0),
                    title = "调色板",
                    summary = "莫奈取色的配色风格",
                    onSelectedIndexChange = { index ->
                        palettes.getOrNull(index)?.let { AppSettings.setPalette(it) }
                    },
                )
                val specs = ThemeColorSpec.entries
                OverlayDropdownPreference(
                    items = specs.map { AppSettings.specLabel(it) },
                    selectedIndex = specs.indexOf(AppSettings.colorSpec).coerceAtLeast(0),
                    title = "颜色规范",
                    summary = "Material 色彩规范版本",
                    onSelectedIndexChange = { index ->
                        specs.getOrNull(index)?.let { AppSettings.setColorSpec(it) }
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
