package dev.mangahost.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import dev.mangahost.app.core.AppSettings
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle


/**
 * 主题根 —— **莫奈取色**（跟随系统壁纸），与 Praxis / apixiaoyuan 同思路。
 *
 * ## 2026-12-20 修（用户：「加一个莫奈取色」）
 *
 * 旧实现两处不是莫奈：
 *  1. `ThemeController(keyColor = seedColor)` —— miuix 的源码 `currentColors()` 里，
 *     `keyColor?.let { colorsFromSeed(...) } ?: platformDynamicColors(dark)`：
 *     **只要给了 keyColor 就永远不读系统壁纸色**。这就是「不是莫奈」。
 *     要真正跟随壁纸，必须 `keyColor = null` + `ColorSchemeMode.MonetSystem`。
 *  2. Material3 侧用的是硬编码 seedColor 的 `lightColorScheme()`/`darkColorScheme()`，
 *     完全没跟 miuix 取色（页面底色会比控件偏一档）。
 *
 * 现在：
 *  - `MiuixTheme` 放在**最外层**，`keyColor = null` + `MonetSystem` → 真正读系统壁纸；
 *  - M3 色板 `rememberM3FromMiuix()` 直接照抄 `MiuixTheme.colorScheme`（映射表
 *    与 Praxis `rememberM3FromMiuix` 一致），全站只有一份色彩来源。
 */
@Composable
fun MangaHostTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    // 设置页（外观）—— 对齐 Praxis ThemeSettings：
    //   mode（深浅）/ colorSource（跟随壁纸 or 自定义品牌色）/ seedColorArgb（品牌色）/
    //   paletteStyle（调色板）/ colorSpec（颜色规范）。
    val mode = AppSettings.themeMode
    val colorSource = AppSettings.colorSource
    val seedArgb = AppSettings.seedColorArgb
    val palette = AppSettings.paletteStyle
    val spec = AppSettings.colorSpec
    val dark = when (mode) {
        AppSettings.ThemeMode.SYSTEM -> darkTheme
        AppSettings.ThemeMode.LIGHT -> false
        AppSettings.ThemeMode.DARK -> true
    }
    // 取色源：跟随壁纸必须 keyColor = null（否则 miuix 永远不读壁纸，见 KDoc）；
    // 自定义品牌色才传 seed（Praxis `keyColorOrNull` 同款）。
    val keyColor = if (colorSource == AppSettings.ColorSource.CUSTOM) Color(seedArgb) else null
    val controller = remember(dark, mode, colorSource, seedArgb, palette, spec) {
        ThemeController(
            colorSchemeMode = AppSettings.colorSchemeMode(),
            keyColor = keyColor,
            colorSpec = spec,
            paletteStyle = palette,
            isDark = dark,
        )
    }
    // 切主题（settings 变化 → 新 controller）不能销毁子树状态（滚动位置/焦点/动画）：
    // 用 `movableContentOf` 包成可搬移的组合单元（Praxis `PraxisTheme` 同款）。
    val preservedContent = remember {
        androidx.compose.runtime.movableContentOf<@Composable () -> Unit> { targetContent -> targetContent() }
    }
    // ★ MiuixTheme 在外，MaterialTheme 在内：M3 才读得到 miuix 的色
    MiuixTheme(controller = controller) {
        MaterialTheme(colorScheme = rememberM3FromMiuix(dark)) {
            preservedContent(content)
        }
    }
}

/**
 * M3 语义色 = **直接取 miuix 的颜色**（Praxis `rememberM3FromMiuix` 同款映射）。
 *
 * 关键映射（miuix 没有的角色取语义最近者）：
 *  - `tertiary` → `tertiaryContainer`（miuix 无 tertiary 基色）
 *  - `onSurfaceVariant` → `onSurfaceVariantSummary`（miuix 把 variant 文字拆两档）
 *  - `outlineVariant` → `dividerLine`；`scrim` → `windowDimming`
 *  - `surfaceContainer(Low/…/Highest)` → miuix 的四级容器（最低两级取 surface）
 */
@Composable
private fun rememberM3FromMiuix(isDark: Boolean): ColorScheme {
    val c = MiuixTheme.colorScheme
    return remember(isDark, c.primary, c.surface, c.background) {
        val base = if (isDark) darkColorScheme() else lightColorScheme()
        base.copy(
            primary = c.primary,
            onPrimary = c.onPrimary,
            primaryContainer = c.primaryContainer,
            onPrimaryContainer = c.onPrimaryContainer,
            inversePrimary = c.primaryVariant,
            secondary = c.secondary,
            onSecondary = c.onSecondary,
            secondaryContainer = c.secondaryContainer,
            onSecondaryContainer = c.onSecondaryContainer,
            tertiary = c.tertiaryContainer,
            onTertiary = c.onTertiaryContainer,
            tertiaryContainer = c.tertiaryContainer,
            onTertiaryContainer = c.onTertiaryContainer,
            background = c.background,
            onBackground = c.onBackground,
            surface = c.surface,
            onSurface = c.onSurface,
            surfaceVariant = c.surfaceVariant,
            onSurfaceVariant = c.onSurfaceVariantSummary,
            surfaceTint = c.primary,
            inverseSurface = c.onSurface,
            inverseOnSurface = c.surface,
            error = c.error,
            onError = c.onError,
            errorContainer = c.errorContainer,
            onErrorContainer = c.onErrorContainer,
            outline = c.outline,
            outlineVariant = c.dividerLine,
            scrim = c.windowDimming,
            surfaceContainerLowest = c.surface,
            surfaceContainerLow = c.surface,
            surfaceContainer = c.surfaceContainer,
            surfaceContainerHigh = c.surfaceContainerHigh,
            surfaceContainerHighest = c.surfaceContainerHighest,
            surfaceBright = c.surfaceContainerHighest,
            surfaceDim = c.surface,
        )
    }
}
