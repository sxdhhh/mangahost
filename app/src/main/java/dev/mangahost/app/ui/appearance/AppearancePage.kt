package dev.mangahost.app.ui.appearance

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mangahost.app.core.AppSettings
import dev.mangahost.app.ui.AppScaffold
import dev.mangahost.app.ui.LiquidSwitchRow
import dev.mangahost.app.ui.LocalScrollBottomLimit
import dev.mangahost.app.ui.LocalTopBarInset
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.OverlaySpinnerPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 外观设置页 —— **结构 1:1 照 Praxis `AppearanceScreen.kt`**（含 3 个必须照抄的版式细节）。
 *
 * 分组：
 *  - 「miuix 界面」：主题模式 / 跟随壁纸取色（LiquidToggle 开关）/ 仅自定义时展开调色板 + 颜色规范 + Hint；
 *  - 「主题色」（独立 item，AnimatedVisibility 包住）：色卡网格 [SeedColorGrid]；
 *  - 「预测性返回」：返回动画档位 + Hint。
 *
 * 必须照抄的版式：
 *  1. `AnimatedVisibility` 的时长/缓动：进 `fadeIn(300)+expandVertically(400)`，
 *     出 `fadeOut(250)+shrinkVertically(350)`，全用 `FastOutSlowInEasing`（默认 Linear 会显得弹）；
 *  2. 色卡放在独立的 `item { AnimatedVisibility { Column { SmallTitle; Card } } }`，
 *     不混进上一张 Card（色卡很高，会撑爆卡片圆角）；
 *  3. `OverlaySpinnerPreference` 而不是 `WindowSpinnerPreference`（开新 Window 会抢焦点），
 *     且 `renderInRootScaffold = true`（否则浮层被 LazyColumn clip 裁掉）。
 */
@Composable
fun AppearancePage(onBack: () -> Unit) {
    AppScaffold(
        title = "外观",
        onBack = onBack,
        modifier = Modifier.fillMaxSize(),
    ) { _ ->
        AppearanceContent()
    }
}

@Composable
private fun AppearanceContent() {
    val topInset = LocalTopBarInset.current
    val bottomLimit = LocalScrollBottomLimit.current
    val followWallpaper = AppSettings.colorSource == AppSettings.ColorSource.WALLPAPER
    val dark = when (AppSettings.themeMode) {
        AppSettings.ThemeMode.DARK -> true
        AppSettings.ThemeMode.LIGHT -> false
        AppSettings.ThemeMode.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MiuixTheme.colorScheme.surface),
        contentPadding = PaddingValues(top = topInset, bottom = 24.dp + bottomLimit),
    ) {
        item { Spacer(Modifier.height(12.dp)) }
        // ── 「miuix 界面」────────────────────────────────────────
        item { SmallTitle("miuix 界面") }
        item {
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                SpinnerRow(
                    title = "主题模式",
                    current = AppSettings.themeMode,
                    options = AppSettings.ThemeMode.entries.toList(),
                    labelOf = { it.label },
                    onSelect = { AppSettings.themeMode = it },
                )
                // 「跟随壁纸取色」是开关而不是两个选项：
                // miuix 的 ThemeController 在 keyColor == null 时读壁纸，传了 seed 就永远不读。
                // 所以这个开关实际决定 keyColor 是否为 null。
                LiquidSwitchRow(
                    title = "跟随壁纸取色",
                    summary = "关闭后使用下方选定的品牌色",
                    checked = followWallpaper,
                    onCheckedChange = { follow ->
                        AppSettings.colorSource = if (follow) {
                            AppSettings.ColorSource.WALLPAPER
                        } else {
                            AppSettings.ColorSource.CUSTOM
                        }
                    },
                )
                // ── 仅自定义取色时可见 ────────────────────────────
                AnimatedVisibility(
                    visible = !followWallpaper,
                    enter = fadeIn(tween(300, easing = FastOutSlowInEasing)) +
                        expandVertically(tween(400, easing = FastOutSlowInEasing)),
                    exit = fadeOut(tween(250, easing = FastOutSlowInEasing)) +
                        shrinkVertically(tween(350, easing = FastOutSlowInEasing)),
                ) {
                    Column {
                        SpinnerRow(
                            title = "调色板",
                            current = AppSettings.paletteStyle,
                            options = top.yukonga.miuix.kmp.theme.ThemePaletteStyle.entries.toList(),
                            labelOf = { AppSettings.paletteLabel(it) },
                            onSelect = { AppSettings.paletteStyle = it },
                        )
                        SpinnerRow(
                            title = "颜色规范",
                            current = AppSettings.colorSpec,
                            options = top.yukonga.miuix.kmp.theme.ThemeColorSpec.entries.toList(),
                            labelOf = { AppSettings.specLabel(it) },
                            onSelect = { AppSettings.colorSpec = it },
                        )
                        Hint(
                            "颜色规范仅对色调点缀 / 中性 / 鲜艳 / 表现力四种调色板生效，" +
                                "其余调色板会自动回落到 2021 规范。",
                        )
                    }
                }
            }
        }
        // ── 主题色：色卡网格（独立 item）────────────────────────
        item {
            AnimatedVisibility(
                visible = !followWallpaper,
                enter = fadeIn(tween(300, easing = FastOutSlowInEasing)) +
                    expandVertically(tween(400, easing = FastOutSlowInEasing)),
                exit = fadeOut(tween(250, easing = FastOutSlowInEasing)) +
                    shrinkVertically(tween(350, easing = FastOutSlowInEasing)),
            ) {
                Column {
                    SmallTitle("主题色")
                    Card(
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 12.dp),
                    ) {
                        SeedColorGrid(
                            selectedArgb = AppSettings.seedColorArgb,
                            dark = dark,
                            onSelect = { AppSettings.seedColorArgb = it },
                        )
                    }
                }
            }
        }
        // ── 预测性返回 ────────────────────────────────────────
        item { SmallTitle("预测性返回") }
        item {
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                SpinnerRow(
                    title = "返回动画",
                    current = AppSettings.predictiveBackAnimation,
                    options = AppSettings.PredictiveBackAnimation.entries.toList(),
                    labelOf = { it.label },
                    onSelect = { AppSettings.predictiveBackAnimation = it },
                )
                Hint("AOSP / miuix 默认：横向滑动；缩放移出 / 经典缩放：新页缩放淡入，下层缩小平移并压暗蒙版。")
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

/**
 * 一行「标题 + 当前值 + 可点展开」的选择器（Praxis `SpinnerRow` 同款）。
 *
 * `OverlaySpinnerPreference` 收 `DropdownItem` 列表 + 索引，调用方手里是枚举：
 * 包一层后「枚举 ↔ 索引」映射与越界兜底只写一次（`indexOf` 返回 -1 会显示空下拉）。
 */
@Composable
private fun <T> SpinnerRow(
    title: String,
    current: T,
    options: List<T>,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
) {
    val items = remember(options) { options.map { DropdownItem(title = labelOf(it)) } }
    val selectedIndex = remember(current, options) {
        options.indexOf(current).coerceAtLeast(0)
    }
    OverlaySpinnerPreference(
        items = items,
        selectedIndex = selectedIndex,
        title = title,
        renderInRootScaffold = true,
        onSelectedIndexChange = { newIndex ->
            options.getOrNull(newIndex)?.takeIf { it != current }?.let(onSelect)
        },
    )
}

/** 一行说明文字（Praxis `Hint` 同款：card 末尾，footnote1 + 次要色）。 */
@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp, top = 4.dp),
    )
}
