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
 * 应用设置（外观 / 启动选项）—— **结构对齐 Praxis `ThemeSettings`**：
 * 主题模式、取色源（`Wallpaper` = 跟随壁纸 / `Custom` = 自定义品牌色）、
 * 品牌色（ARGB）、调色板、颜色规范、预测性返回档位；另含选中的上游仓库与源模式。
 *
 * 采用「backing Compose state + 自定义 setter」：外部直接赋值属性
 * （`AppSettings.themeMode = ...`）就完成「改状态 + 落盘」；
 * getter 读的是 `mutableStateOf`，所以读取处自动重组。
 *
 * （不要额外手写 `setXxx` 函数：会与 Kotlin 属性的 JVM setter 同名冲突
 *   `Platform declaration clash`。）
 *
 * ## 取色源为什么是枚举不是布尔
 *
 * miuix `ThemeController.currentColors()` 在 Monet 分支是
 * `keyColor?.let { colorsFromSeed(...) } ?: platformDynamicColors(dark)`：
 * **只要传了 keyColor，就永远不读系统壁纸色**。所以「跟随壁纸」必须让
 * `keyColor == null`，而自定义色必须传 seed —— 两者是互斥的两种来源，
 * 用枚举表达才不会出现「既想跟随壁纸又传了 seed」的矛盾态。
 */
object AppSettings {
    private const val PREFS = "mangahost_settings"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_COLOR_SOURCE = "color_source"
    private const val KEY_SEED = "seed_color_argb"
    private const val KEY_MONET = "monet_enabled" // 旧键，仅用于迁移/兼容
    private const val KEY_PALETTE = "palette_style"
    private const val KEY_SPEC = "color_spec"
    private const val KEY_REPO = "selected_repo"
    private const val KEY_SOURCE = "source_mode"

    /** 默认种子色（Praxis `ThemeSettings.DEFAULT_SEED_ARGB`）。 */
    const val DEFAULT_SEED_ARGB: Long = 0xFF1B6EF3

    /** 深浅模式（与取色源正交）。 */
    enum class ThemeMode(val label: String) {
        SYSTEM("跟随系统"),
        LIGHT("浅色"),
        DARK("深色"),
    }

    /** 取色源：跟随壁纸（keyColor=null）/ 自定义品牌色（传 seed）。 */
    enum class ColorSource(val label: String) {
        WALLPAPER("跟随壁纸"),
        CUSTOM("自定义色"),
    }

    /** 漫画图片清晰度档位（磁盘缓存上限 1GB，不改质量只改请求宽）。 */
    enum class ImageClarity(val label: String, val widthPx: Int?) {
        ORIGINAL("原图", null),
        HD("高清 (1280)", 1280),
        MEDIUM("中 (720)", 720),
        LOW("省流 (480)", 480),
    }

    /** 预测性返回动画档位（先存值；转场行为后续接）。 */
    enum class PredictiveBackAnimation(val label: String) {
        AOSP("系统（AOSP）"),
        MIUIX("miuix 默认"),
        SCALE("缩放移出"),
        CLASSIC("经典缩放"),
    }

    private var prefs: SharedPreferences? = null
    private var themeModeState by mutableStateOf(ThemeMode.SYSTEM)
    private var colorSourceState by mutableStateOf(ColorSource.WALLPAPER)
    private var seedState by mutableStateOf(DEFAULT_SEED_ARGB)
    private var paletteState by mutableStateOf(ThemePaletteStyle.TonalSpot)
    private var specState by mutableStateOf(ThemeColorSpec.Spec2025)
    private var repoState by mutableStateOf(Repositories.DEFAULT.id)
    private var sourceState by mutableStateOf(HostOrchestrator.SourceMode.OFFICIAL)
    private var predictiveBackState by mutableStateOf(PredictiveBackAnimation.AOSP)
    private var imageClarityState by mutableStateOf(ImageClarity.HD)

    /** 主题模式（跟随系统 / 浅色 / 深色）。 */
    var themeMode: ThemeMode
        get() = themeModeState
        set(value) {
            themeModeState = value
            prefs?.edit()?.putString(KEY_THEME_MODE, value.name)?.apply()
        }

    /** 取色源：跟随壁纸 / 自定义品牌色。 */
    var colorSource: ColorSource
        get() = colorSourceState
        set(value) {
            colorSourceState = value
            prefs?.edit()?.putString(KEY_COLOR_SOURCE, value.name)?.apply()
        }

    /** 是否跟随壁纸取色（= colorSource == WALLPAPER 的派生布尔，供开关使用）。 */
    var monetEnabled: Boolean
        get() = colorSourceState == ColorSource.WALLPAPER
        set(value) {
            colorSource = if (value) ColorSource.WALLPAPER else ColorSource.CUSTOM
        }

    /** 自定义品牌色（0xAARRGGBB）。 */
    var seedColorArgb: Long
        get() = seedState
        set(value) {
            seedState = value
            prefs?.edit()?.putLong(KEY_SEED, value)?.apply()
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

    /** 漫画图片清晰度（原图 / 高清1280 / 中720 / 省流480）。 */
    var imageClarity: ImageClarity
        get() = imageClarityState
        set(value) {
            imageClarityState = value
            prefs?.edit()?.putString("image_clarity", value.name)?.apply()
        }

    var predictiveBackAnimation: PredictiveBackAnimation
        get() = predictiveBackState
        set(value) {
            predictiveBackState = value
            prefs?.edit()?.putString("predictive_back", value.name)?.apply()
        }

    fun init(ctx: Context) {
        if (prefs != null) return
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = sp
        themeModeState = runCatching { ThemeMode.valueOf(sp.getString(KEY_THEME_MODE, null) ?: "") }
            .getOrDefault(ThemeMode.SYSTEM)
        // 旧版本只有 monet_enabled 布尔：迁移到 colorSource
        val legacyMonet = sp.getBoolean(KEY_MONET, true)
        colorSourceState = runCatching { ColorSource.valueOf(sp.getString(KEY_COLOR_SOURCE, null) ?: "") }
            .getOrDefault(if (legacyMonet) ColorSource.WALLPAPER else ColorSource.CUSTOM)
        seedState = sp.getLong(KEY_SEED, DEFAULT_SEED_ARGB)
        paletteState = runCatching { ThemePaletteStyle.valueOf(sp.getString(KEY_PALETTE, null) ?: "") }
            .getOrDefault(ThemePaletteStyle.TonalSpot)
        specState = runCatching { ThemeColorSpec.valueOf(sp.getString(KEY_SPEC, null) ?: "") }
            .getOrDefault(ThemeColorSpec.Spec2025)
        repoState = sp.getString(KEY_REPO, null)
            ?.takeIf { id -> RepoCatalog.repos.any { it.id == id } }
            ?: Repositories.DEFAULT.id
        sourceState = runCatching { HostOrchestrator.SourceMode.valueOf(sp.getString(KEY_SOURCE, null) ?: "") }
            .getOrDefault(HostOrchestrator.SourceMode.OFFICIAL)
        predictiveBackState = runCatching { PredictiveBackAnimation.valueOf(sp.getString("predictive_back", null) ?: "") }
            .getOrDefault(PredictiveBackAnimation.AOSP)
        imageClarityState = runCatching { ImageClarity.valueOf(sp.getString("image_clarity", null) ?: "") }
            .getOrDefault(ImageClarity.HD)
    }

    /** 按设置换算成 miuix 的 ColorSchemeMode。 */
    fun colorSchemeMode(): ColorSchemeMode = when (themeMode) {
        ThemeMode.SYSTEM -> ColorSchemeMode.MonetSystem
        ThemeMode.LIGHT -> ColorSchemeMode.MonetLight
        ThemeMode.DARK -> ColorSchemeMode.MonetDark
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
