package dev.mangahost.app.core

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle
import dev.mangahost.app.core.HostOrchestrator.SourceMode

/**
 * 应用设置（外观）：主题模式 / 取色来源 / 调色板 / 颜色规范。
 *
 * 全部用 Compose `mutableStateOf` 暴露，读取处自动重组；
 * 写入时同步落盘到 SharedPreferences（重启保留）。
 */
object AppSettings {
    private const val PREFS = "mangahost_settings"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_MONET = "monet_enabled"
    private const val KEY_PALETTE = "palette_style"
    private const val KEY_SPEC = "color_spec"
    private const val KEY_REPO = "selected_repo"
    private const val KEY_SOURCE = "source_mode"

    /** 深浅模式（与是否跟随壁纸取色正交）。 */
    enum class ThemeMode(val label: String) {
        SYSTEM("跟随系统"),
        LIGHT("浅色"),
        DARK("深色"),
    }

    var themeMode by mutableStateOf(ThemeMode.SYSTEM)
    /** true = 莫奈取色（跟随系统壁纸）；false = 用默认品牌色。 */
    var monetEnabled by mutableStateOf(true)
    var paletteStyle by mutableStateOf(ThemePaletteStyle.TonalSpot)
    var colorSpec by mutableStateOf(ThemeColorSpec.Spec2025)
    /** 选中的上游仓库（bandcomic 下 8 个）。 */
    var selectedRepoId by mutableStateOf(Repositories.DEFAULT.id)
    /** 源模式：官方源 / 镜像源。 */
    var sourceMode by mutableStateOf(SourceMode.OFFICIAL)

    private var prefs: android.content.SharedPreferences? = null

    fun init(ctx: Context) {
        if (prefs != null) return
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = sp
        themeMode = runCatching { ThemeMode.valueOf(sp.getString(KEY_THEME_MODE, null) ?: "") }
            .getOrDefault(ThemeMode.SYSTEM)
        monetEnabled = sp.getBoolean(KEY_MONET, true)
        paletteStyle = runCatching { ThemePaletteStyle.valueOf(sp.getString(KEY_PALETTE, null) ?: "") }
            .getOrDefault(ThemePaletteStyle.TonalSpot)
        colorSpec = runCatching { ThemeColorSpec.valueOf(sp.getString(KEY_SPEC, null) ?: "") }
            .getOrDefault(ThemeColorSpec.Spec2025)
        selectedRepoId = sp.getString(KEY_REPO, null)?.takeIf { id -> Repositories.ALL.any { it.id == id } }
            ?: Repositories.DEFAULT.id
        sourceMode = runCatching { SourceMode.valueOf(sp.getString(KEY_SOURCE, null) ?: "") }
            .getOrDefault(SourceMode.OFFICIAL)
    }

    fun setThemeMode(mode: ThemeMode) {
        themeMode = mode
        prefs?.edit()?.putString(KEY_THEME_MODE, mode.name)?.apply()
    }

    fun setMonet(enabled: Boolean) {
        monetEnabled = enabled
        prefs?.edit()?.putBoolean(KEY_MONET, enabled)?.apply()
    }

    fun setPalette(style: ThemePaletteStyle) {
        paletteStyle = style
        prefs?.edit()?.putString(KEY_PALETTE, style.name)?.apply()
    }

    fun setColorSpec(spec: ThemeColorSpec) {
        colorSpec = spec
        prefs?.edit()?.putString(KEY_SPEC, spec.name)?.apply()
    }

    /** 按设置换算成 miuix 的 ColorSchemeMode。 */
    fun colorSchemeMode(): ColorSchemeMode = if (monetEnabled) {
        when (themeMode) {
            ThemeMode.SYSTEM -> ColorSchemeMode.MonetSystem
            ThemeMode.LIGHT -> ColorSchemeMode.MonetLight
            ThemeMode.DARK -> ColorSchemeMode.MonetDark
        }
    } else {
        when (themeMode) {
            ThemeMode.SYSTEM -> ColorSchemeMode.System
            ThemeMode.LIGHT -> ColorSchemeMode.Light
            ThemeMode.DARK -> ColorSchemeMode.Dark
        }
    }

    fun setSelectedRepo(repoId: String) {
        selectedRepoId = repoId
        prefs?.edit()?.putString(KEY_REPO, repoId)?.apply()
    }

    fun setSourceMode(mode: SourceMode) {
        sourceMode = mode
        prefs?.edit()?.putString(KEY_SOURCE, mode.name)?.apply()
    }

    /** 调色板中文名（设置页下拉用）。 */
    fun paletteLabel(style: ThemePaletteStyle): String = when (style) {
        ThemePaletteStyle.TonalSpot -> "色调点缀"
        ThemePaletteStyle.Neutral -> "中性"
        ThemePaletteStyle.Vibrant -> "鲜艳"
        ThemePaletteStyle.Expressive -> "表现力"
        ThemePaletteStyle.Rainbow -> "彩虹"
        ThemePaletteStyle.FruitSalad -> "水果沙拉"
        ThemePaletteStyle.Monochrome -> "单色"
        ThemePaletteStyle.Fidelity -> "保真"
        ThemePaletteStyle.Content -> "内容"
    }

    fun specLabel(spec: ThemeColorSpec): String = when (spec) {
        ThemeColorSpec.Spec2021 -> "2021 规范"
        ThemeColorSpec.Spec2025 -> "2025 规范"
    }
}
