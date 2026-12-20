package dev.mangahost.app.ui.kit

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable

/**
 * KernelSU-Style-UI-Kit 的 `isInDarkTheme()` 等价物。
 *
 * mangahost 的 `MangaHostTheme` 也是 `isSystemInDarkTheme()` 驱动（见 Theme.kt），
 * 这里直接转发即可（kit 的 AboutMiuix 用它选 `logoBlend` 的明暗两套 blend 色）。
 */
@Composable
fun isInDarkTheme(): Boolean = isSystemInDarkTheme()
