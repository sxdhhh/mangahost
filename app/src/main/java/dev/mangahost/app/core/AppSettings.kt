package dev.mangahost.app.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

/**
 * 应用设置（外观 / 启动选项）：主题模式、莫奈取色、调色板、颜色规范、
 * 选中的上游仓库与源模式。
 *
 * 采用「backing Compose state + 自定义 setter」：外部直接赋值属性
 * （`AppSettings.themeMode = ...`）就完成「改状态 + 落盘」；
 * getter 读的是 `mutableStateOf`，所以读取处自动重组。
 *
 * （不要额外手写 `setXxx` 函数：会与 Kotlin 属性的 JVM setter 同名冲突
 *   `Platform declaration clash`。）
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

    private var prefs: SharedPreferences? = null
    private var themeModeState by mutableStateOf(ThemeMode.SYSTEM)
    private var monetState by mutableStateOf(true)
    private var paletteState by mutableStateOf(ThemePaletteStyle.TonalSpot)
    private var specState by mutableStateOf(ThemeColorSpec.Spec2025)
    private var repoState by mutableStateOf(Repositories.DEFAULT.id)
    private var sourceState by mutableStateOf(HostOrchestrator.SourceMode.OFFICIAL)

    /** 主题模式（跟随系统 / 浅色 / 深色）。 */
    var themeMode: ThemeMode
        get() = themeModeState
        set(value) {
            themeModeState = value
            prefs?.edit()?.putString(KEY_THEME_MODE, value.name)?.apply()
        }

    /** true = 莫奈取色（跟随系统壁纸）；false = 用默认品牌色。 */
    var monetEnabled: Boolean
        get() = monetState
        set(value) {
            monetState = value
            prefs?.edit()?.putBoolean(KEY_MONET, value)?.apply()
        }

    var paletteStyle: ThemePaletteStyle
        get() = paletteState
        set(value) {
            paletteState = value
            prefs?.edit()?.putString(KEY_PALETTE, value.name)?.apply()
        }

    var colorSpec: ThemeColorSpec
        get() = specState
        set(value) {
            specState = value
            prefs?.edit()?.putString(KEY_SPEC, value.name)?.apply()
        }

    /** 选中的上游仓库（bandcomic 下 8 个）。 */
    var selectedRepoId: String
        get() = repoState
        set(value) {
            repoState = value
            prefs?.edit()?.putString(KEY_REPO, value)?.apply()
        }

    /** 源模式：官方源 / 镜像源。 */
    var sourceMode: HostOrchestrator.SourceMode
        get() = sourceState
        set(value) {
            sourceState = value
            prefs?.edit()?.putString(KEY_SOURCE, value.name)?.apply()
        }

    fun init(ctx: Context) {
        if (prefs != null) return
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = sp
        themeModeState = runCatching { ThemeMode.valueOf(sp.getString(KEY_THEME_MODE, null) ?: "") }
            .getOrDefault(ThemeMode.SYSTEM)
        monetState = sp.getBoolean(KEY_MONET, true)
        paletteState = runCatching { ThemePaletteStyle.valueOf(sp.getString(KEY_PALETTE, null) ?: "") }
            .getOrDefault(ThemePaletteStyle.TonalSpot)
        specState = runCatching { ThemeColorSpec.valueOf(sp.getString(KEY_SPEC, null) ?: "") }
            .getOrDefault(ThemeColorSpec.Spec2025)
        repoState = sp.getString(KEY_REPO, null)
            ?.takeIf { id -> Repositories.ALL.any { it.id == id } }
            ?: Repositories.DEFAULT.id
        sourceState = runCatching { HostOrchestrator.SourceMode.valueOf(sp.getString(KEY_SOURCE, null) ?: "") }
            .getOrDefault(HostOrchestrator.SourceMode.OFFICIAL)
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
