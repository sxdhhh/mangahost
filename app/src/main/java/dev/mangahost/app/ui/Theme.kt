package dev.mangahost.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

/**
 * 主题根 —— 与 apixiaoyuan 的 AppMiuixTheme 同思路（莫奈取色），
 * 同时供 Material3 与 miuix 两边读色。
 */
@Composable
fun MangaHostTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    seedColor: Color = Color(0xFF6750A4),
    content: @Composable () -> Unit,
) {
    // Material3 侧：简单深/浅色板（避免 material-kolor 的 rememberDynamicColorScheme 签名差异）
    MaterialTheme(
        colorScheme = if (darkTheme) darkColorScheme(
            primary = seedColor,
            onPrimary = Color.White,
            surface = Color(0xFF111318),
            onSurface = Color(0xFFE2E2E9),
            background = Color(0xFF111318),
            onBackground = Color(0xFFE2E2E9),
        ) else lightColorScheme(primary = seedColor),
    ) {
        // miuix 侧：Monet 取色（与 Material3 同种子色）
        val controller = remember(seedColor, darkTheme) {
            ThemeController(
                colorSchemeMode = ColorSchemeMode.MonetSystem,
                keyColor = seedColor,
                colorSpec = ThemeColorSpec.Spec2025,
                paletteStyle = ThemePaletteStyle.TonalSpot,
                isDark = darkTheme,
            )
        }
        MiuixTheme(controller = controller, content = content)
    }
}