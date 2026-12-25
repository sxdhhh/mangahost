package dev.mangahost.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode as ComposeBlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import dev.mangahost.app.ui.glass.GlassBackend
import dev.mangahost.app.ui.glass.LocalPageBackdrop
import dev.mangahost.app.ui.glass.low.LowFrostedTopBar
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.ProgressiveBlur
import top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.progressiveTextureBlur
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Scaffold

/**
 * 顶栏渐变模糊**向下额外覆盖**的高度（Praxis AppScaffold 同款）。
 *
 * 模糊层用 `matchParentSize` 撑满顶栏 Box，所以模糊带有多高取决于顶栏 Box 多高；
 * 在顶栏下面撑一段本值的 Spacer，让 Box 变高、模糊层随之向下延伸，
 * `ProgressiveBlur.Top.copy(curve = 2.2f)` 的渐变带整体拉长，过渡更柔。
 *
 * 纪律：这**不是**内容下移。Scaffold 的 innerPadding.top 会跟着变大，
 * 这里把它减回去，内容初始位置与改动前完全一致。
 */
private val BlurOverhang = 28.dp

/**
 * 底栏（悬浮液态玻璃）的**滚动限位**高度。
 *
 * 由 AppShell 下发：底栏显示时为「底栏高 + 呼吸 + 手势条」，否则 0。
 * 只用于滚动容器的底部限位（LazyColumn contentPadding.bottom / Column 底部 spacer），
 * **绝不进内容区的 PaddingValues**：底栏是浮层，内容本就该从它下面穿过，
 * 这样玻璃才有东西可以折射（Praxis 的教训）。
 */
val LocalBottomBarInset = staticCompositionLocalOf { Dp.Unspecified }

/**
 * 顶栏高度（含 statusBars）。由 AppScaffold 下发，供滚动容器作为**顶部 contentPadding** 消费，
 * 目的：内容初始位置落在顶栏下方，但滚动时能穿过顶栏下方，使 `progressiveTextureBlur`
 * 采到真实内容形成渐变模糊。
 */
val LocalTopBarInset = staticCompositionLocalOf { 0.dp }

/**
 * 滚动容器应追加的**底部限位**。与 LocalBottomBarInset 数值相同、语义不同：
 * 前者是「当前底栏多高」，本值是「滚动终点该抬多少」。
 */
val LocalScrollBottomLimit = staticCompositionLocalOf { 0.dp }

/**
 * 全应用统一页面骨架（Praxis AppScaffold 移植）。
 *
 * @param title 顶栏标题
 * @param onBack 返回键动作；null 表示不显示返回键（主 Tab 根页）
 * @param bottomInset 内容区底部额外留白，默认 24dp（底栏浮层不占布局）
 * @param bottomBar 悬浮底栏层（画在内容之上、采样源之外，不会被录进 backdrop）
 * @param topBarActions 顶栏右侧动作槽
 * @param overlay 覆盖层（画在底栏之上，同样在采样源之外）
 * @param content 内容区，参数为 PaddingValues(top=0, bottom=navBars+bottomInset)
 */
@Composable
fun AppScaffold(
    title: String,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 24.dp,
    bottomBar: (@Composable BoxScope.() -> Unit)? = null,
    topBarActions: (@Composable RowScope.() -> Unit)? = null,
    overlay: (@Composable BoxScope.() -> Unit)? = null,
    /** 容器底色；null = 主题 surface。详情页传 Color.Transparent，把底色交给 CoverContainerBackground。 */
    containerColor: Color? = null,
    /** 顶栏透明度（详情页转场时随进度淡入）；null = 1。 */
    topBarAlpha: (() -> Float)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    val surfaceColor = containerColor ?: MiuixTheme.colorScheme.surface
    // 低版本（API < 33）：miuix-blur 不可用，走毛玻璃降级顶栏（不采样、不模糊）。
    if (GlassBackend.useLowPipeline || !isRuntimeShaderSupported()) {
        LowScaffold(
            title = title,
            onBack = onBack,
            modifier = modifier,
            bottomInset = bottomInset,
            surfaceColor = surfaceColor,
            bottomBar = bottomBar,
            topBarActions = topBarActions,
            overlay = overlay,
            topBarAlpha = topBarAlpha,
            content = content,
        )
        return
    }
    // 采样源：先铺与 Scaffold 容器同色的打底，再记录页面内容。
    val backdrop = rememberLayerBackdrop {
        if (surfaceColor.alpha > 0f) drawRect(surfaceColor)
        drawContent()
    }
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = surfaceColor,
        topBar = {
            BlurredTopBar(
                backdrop = backdrop,
                title = title,
                onBack = onBack,
                actions = topBarActions,
                alphaProvider = topBarAlpha,
            )
        },
    ) { innerPadding ->
        val barInset = LocalBottomBarInset.current
        val barExtra = if (barInset.isSpecified) barInset else 0.dp
        val topBarInset = (innerPadding.calculateTopPadding() - BlurOverhang).coerceAtLeast(0.dp)
        CompositionLocalProvider(
            LocalScrollBottomLimit provides barExtra,
            LocalTopBarInset provides topBarInset,
            // 把内容层的采样源下发给浮层（底栏）：浮层自己建 backdrop 采到的是它自己，
            // 折射出来只是一块半透明实色，没有内容穿过。
            LocalPageBackdrop provides backdrop,
        ) {
            // 外层 Box 不在 layerBackdrop 里：底栏挂在这里，就不会被录进采样源。
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .layerBackdrop(backdrop),
                ) {
                    content(
                        PaddingValues(
                            // 容器不吃顶栏高度 —— 交给滚动容器，内容才能滚到顶栏下方。
                            top = 0.dp,
                            bottom = innerPadding.calculateBottomPadding() + bottomInset,
                        )
                    )
                }
                // 底栏画在内容之上、采样源之外。
                bottomBar?.invoke(this)
                // 覆盖层画在底栏之上。
                overlay?.invoke(this)
            }
        }
    }
}

/** 低版本（无 miuix-blur）页面骨架：毛玻璃顶栏 + 无采样源。 */
@Composable
private fun LowScaffold(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier,
    bottomInset: Dp,
    surfaceColor: Color,
    bottomBar: (@Composable BoxScope.() -> Unit)? = null,
    topBarActions: (@Composable RowScope.() -> Unit)? = null,
    overlay: (@Composable BoxScope.() -> Unit)? = null,
    topBarAlpha: (() -> Float)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = surfaceColor,
        topBar = {
            Box(modifier = if (topBarAlpha != null) {
                Modifier.graphicsLayer {
                    val v = topBarAlpha().coerceIn(0f, 1f)
                    alpha = v
                }
            } else Modifier) {
            LowFrostedTopBar(
                title = title,
                onBack = onBack,
                surfaceColor = surfaceColor,
                actions = topBarActions,
            )
            }
        },
    ) { innerPadding ->
        val topBarInset = innerPadding.calculateTopPadding()
        CompositionLocalProvider(
            LocalTopBarInset provides topBarInset,
            LocalScrollBottomLimit provides 0.dp,
        ) {
            Box(Modifier.fillMaxSize()) {
                content(
                    PaddingValues(
                        top = 0.dp,
                        bottom = innerPadding.calculateBottomPadding() + bottomInset,
                    )
                )
                bottomBar?.invoke(this)
                overlay?.invoke(this)
            }
        }
    }
}

/**
 * miuix 渐变模糊顶栏（Praxis 同款）。
 *
 * 结构：Box 内先铺一层 matchParentSize 的 progressiveTextureBlur（纯背景，无内容），
 * 再把 SmallTopAppBar 叠在上面并设 color = Transparent，让模糊层透出来。
 */
@Composable
private fun BlurredTopBar(
    backdrop: LayerBackdrop,
    title: String,
    onBack: (() -> Unit)?,
    actions: (@Composable RowScope.() -> Unit)?,
    alphaProvider: (() -> Float)? = null,
) {
    val blurSupported = isRuntimeShaderSupported()
    val colors = BlurDefaults.blurColors(
        blendColors = listOf(
            BlendColorEntry(color = MiuixTheme.colorScheme.surface.copy(alpha = 0.30f)),
        ),
    )
    Box(
        modifier = if (alphaProvider != null) {
            Modifier.graphicsLayer { alpha = alphaProvider().coerceIn(0f, 1f) }
        } else Modifier,
    ) {
        if (blurSupported) {
            Box(
                Modifier
                    .matchParentSize()
                    .progressiveTextureBlur(
                        backdrop = backdrop,
                        shape = RectangleShape,
                        blurRadius = 10f,
                        gradient = ProgressiveBlur.Top.copy(curve = 2.2f),
                        colors = colors,
                    )
            )
        }
        Column {
            SmallTopAppBar(
                title = title,
                modifier = Modifier.fillMaxWidth(),
                color = if (blurSupported) Color.Transparent else MiuixTheme.colorScheme.surface,
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = MiuixIcons.Back,
                                contentDescription = "返回",
                            )
                        }
                    }
                },
                actions = { if (actions != null) actions() },
            )
            if (blurSupported) {
                Spacer(Modifier.height(BlurOverhang))
            }
        }
    }
}
