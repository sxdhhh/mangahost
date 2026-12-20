package dev.mangahost.app.ui

import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mangahost.app.BuildConfig
import dev.mangahost.app.R
import dev.mangahost.app.core.UpdateCenter
import dev.mangahost.app.ui.kit.BgEffectBackground
import dev.mangahost.app.ui.kit.ColorBlendToken
import dev.mangahost.app.ui.kit.isInDarkTheme
import dev.mangahost.app.ui.kit.rememberBlurBackdrop
import kotlinx.coroutines.flow.onEach
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurBlendMode
import top.yukonga.miuix.kmp.blur.BlurColors
import top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import androidx.compose.ui.graphics.BlendMode as ComposeBlendMode

/**
 * 关于页 —— **直接抄 KernelSU-Style-UI-Kit 的 `AboutMiuix.kt`**（2026-12-20 用户要求）。
 *
 * 来源：`/root/repos/KernelSU-Style-UI-Kit/app/src/main/java/com/example/kernelsustyleuikit/ui/screen/about/AboutMiuix.kt`
 * （449 行）。这里保留了原版的整套结构与数值：
 *  - `Scaffold` + `SmallTopAppBar`（返回箭头在 RTL 下 scaleX 翻转）
 *  - 顶栏色随 `scrollProgress`（0..1，来自 LazyColumn 第一项偏移）切换：
 *    未到底 `Color.Transparent`、到底 `colorScheme.surface`，模糊激活时透明
 *  - `BgEffectBackground(dynamicBackground = true)` 流动渐变背景（`ui/kit/BgEffectBackground.kt` 自 kit 拷贝）
 *  - 大 logo：`Image(R.drawable.ic_launcher_foreground)` + `textureBlur`（`burnColors = logoBlend`，
 *    浅色 `#cc4a4a4a ColorBurn / #ff4f4f4f LinearLight / #ff1af200 Lab`，深色 `#e6a1a1a1 ColorDodge / #4de6e6e6 LinearLight / #ff1af500 Lab`）
 *  - 滚动时三段（icon / 应用名 / 版本）按各自进度淡出 + 缩 0.95，进度用 `snapshotFlow` 计算
 *  - `logoSpacer` 占位高度公式：`logoHeightDp + 52 + logoPadding.top - scrollPadding.top + 126`
 *  - 底部 Card（`ArrowPreference` 行）列出关于链接；`navigationBars + captionBar` 底距
 *
 * 与 kit 的差异（只有这两处，都是应用相关）：
 *  1. `state.links` 由本应用提供：GitHub 仓库 / 交流群 977837130 / 作者 sxd
 *  2. `enableBlur` 恒 true（mangahost 没有「模糊开关」设置，默认开启）
 */
@Composable
fun AboutPage(onBack: () -> Unit) {
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    val links = remember {
        listOf(
            LinkInfo("查看源码（GitHub）", "https://github.com/${UpdateCenter.OWNER}/${UpdateCenter.REPO}"),
            LinkInfo("交流群 977837130（QQ）", "https://qm.qq.com/q/977837130"),
            LinkInfo("作者：sxd", "https://github.com/${UpdateCenter.OWNER}"),
        )
    }
    AboutScreenMiuix(
        title = "关于",
        appName = "MangaHost",
        versionName = BuildConfig.VERSION_NAME,
        links = links,
        onBack = onBack,
        onOpenLink = { uriHandler.openUri(it) },
    )
}

/** kit 的 `LinkInfo` 等价物（只 list 用，避免依赖 kit 的 about 包）。 */
data class LinkInfo(val fullText: String, val url: String)

@Composable
private fun AboutScreenMiuix(
    title: String,
    appName: String,
    versionName: String,
    links: List<LinkInfo>,
    onBack: () -> Unit,
    onOpenLink: (String) -> Unit,
) {
    val topAppBarScrollBehavior = MiuixScrollBehavior()
    val lazyListState = rememberLazyListState()
    var logoHeightPx by remember { mutableIntStateOf(0) }
    val scrollProgress by remember {
        derivedStateOf {
            if (logoHeightPx <= 0) {
                0f
            } else {
                val index = lazyListState.firstVisibleItemIndex
                val offset = lazyListState.firstVisibleItemScrollOffset
                if (index > 0) 1f else (offset.toFloat() / logoHeightPx).coerceIn(0f, 1f)
            }
        }
    }
    val enableBlur = true
    val barBlurBackdrop = rememberBlurBackdrop(enableBlur)
    val blurActive = barBlurBackdrop != null && scrollProgress == 1f
    val barColor = if (blurActive) {
        Color.Transparent
    } else {
        if (scrollProgress == 1f) colorScheme.surface else Color.Transparent
    }

    Scaffold(
        topBar = {
            top.yukonga.miuix.kmp.basic.SmallTopAppBar(
                title = title,
                scrollBehavior = topAppBarScrollBehavior,
                color = barColor,
                titleColor = colorScheme.onSurface.copy(
                    alpha = ((scrollProgress - 0.35f) / 0.65f).coerceIn(0f, 1f),
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        val layoutDirection = LocalLayoutDirection.current
                        Icon(
                            modifier = Modifier.graphicsLayer {
                                if (layoutDirection == LayoutDirection.Rtl) scaleX = -1f
                            },
                            imageVector = MiuixIcons.Back,
                            contentDescription = null,
                            tint = colorScheme.onBackground,
                        )
                    }
                },
            )
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        Box(
            modifier = if (barBlurBackdrop != null) Modifier.layerBackdrop(barBlurBackdrop) else Modifier,
        ) {
            AboutContent(
                appName = appName,
                versionName = versionName,
                links = links,
                innerPadding = innerPadding,
                topAppBarScrollBehavior = topAppBarScrollBehavior,
                lazyListState = lazyListState,
                scrollProgress = scrollProgress,
                onLogoHeightChanged = { logoHeightPx = it },
                enableBlur = enableBlur,
                onOpenLink = onOpenLink,
            )
        }
    }
}

@Composable
private fun AboutContent(
    appName: String,
    versionName: String,
    links: List<LinkInfo>,
    innerPadding: PaddingValues,
    topAppBarScrollBehavior: ScrollBehavior,
    lazyListState: LazyListState,
    scrollProgress: Float,
    onLogoHeightChanged: (Int) -> Unit,
    enableBlur: Boolean,
    onOpenLink: (String) -> Unit,
) {
    val layoutDirection = LocalLayoutDirection.current
    val density = LocalDensity.current
    val backdrop = rememberLayerBackdrop()
    val isInDark = isInDarkTheme()
    val blendColors = remember(isInDark) {
        if (isInDark) ColorBlendToken.Overlay_Thin_Light
        else ColorBlendToken.Pured_Regular_Light
    }
    val logoBlend = remember(isInDark) {
        if (isInDark) {
            listOf(
                BlendColorEntry(Color(0xe6a1a1a1), BlurBlendMode.ColorDodge),
                BlendColorEntry(Color(0x4de6e6e6), BlurBlendMode.LinearLight),
                BlendColorEntry(Color(0xff1af500), BlurBlendMode.Lab),
            )
        } else {
            listOf(
                BlendColorEntry(Color(0xcc4a4a4a), BlurBlendMode.ColorBurn),
                BlendColorEntry(Color(0xff4f4f4f), BlurBlendMode.LinearLight),
                BlendColorEntry(Color(0xff1af200), BlurBlendMode.Lab),
            )
        }
    }
    // Logo parallax/fade tracking
    var logoHeightDp by remember { mutableStateOf(300.dp) }
    var iconProgress by remember { mutableFloatStateOf(0f) }
    var projectNameProgress by remember { mutableFloatStateOf(0f) }
    var versionCodeProgress by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(lazyListState) {
        snapshotFlow { lazyListState.firstVisibleItemScrollOffset }
            .onEach { _ ->
                if (lazyListState.firstVisibleItemIndex > 0) {
                    iconProgress = 1f
                    projectNameProgress = 1f
                    versionCodeProgress = 1f
                    return@onEach
                }
                iconProgress = ((scrollProgress - 0.05f) / 0.15f).coerceIn(0f, 1f)
                projectNameProgress = ((scrollProgress - 0.20f) / 0.15f).coerceIn(0f, 1f)
                versionCodeProgress = ((scrollProgress - 0.35f) / 0.15f).coerceIn(0f, 1f)
            }
            .collect { }
    }

    val scrollPadding = topAppBarScrollBehavior.state.heightOffset.let { WindowInsets.systemBars.asPaddingValues() }
    val logoPadding = WindowInsets.systemBars.asPaddingValues()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (enableBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && isRuntimeShaderSupported()) {
                    Modifier
                } else Modifier,
            ),
    ) {
        BgEffectBackground(
            dynamicBackground = true,
            modifier = Modifier.fillMaxSize(),
            isFullSize = true,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(56.dp))
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(100.dp)
                        .clipToBounds()
                        .graphicsLayer {
                            alpha = 1 - iconProgress
                            scaleX = 1 - (iconProgress * 0.05f)
                            scaleY = 1 - (iconProgress * 0.05f)
                        },
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_launcher_foreground),
                        contentDescription = null,
                        modifier = Modifier
                            .requiredSize(245.dp)
                            .then(
                                if (enableBlur) {
                                    Modifier.textureBlur(
                                        backdrop = backdrop,
                                        shape = RoundedCornerShape(0.dp),
                                        blurRadius = 150f,
                                        colors = BlurColors(blendColors = logoBlend),
                                        contentBlendMode = ComposeBlendMode.DstIn,
                                        enabled = true,
                                    )
                                } else Modifier,
                            ),
                    )
                }
                Text(
                    modifier = Modifier
                        .padding(top = 12.dp, bottom = 5.dp)
                        .graphicsLayer {
                            alpha = 1 - projectNameProgress
                            scaleX = 1 - (projectNameProgress * 0.05f)
                            scaleY = 1 - (projectNameProgress * 0.05f)
                        }
                        .then(
                            if (enableBlur) {
                                Modifier.textureBlur(
                                    backdrop = backdrop,
                                    shape = RoundedCornerShape(0.dp),
                                    blurRadius = 150f,
                                    colors = BlurColors(blendColors = logoBlend),
                                    contentBlendMode = ComposeBlendMode.DstIn,
                                    enabled = true,
                                )
                            } else Modifier,
                        ),
                    text = appName,
                    color = colorScheme.onBackground,
                    fontWeight = FontWeight.Bold,
                    fontSize = 35.sp,
                )
                Text(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            alpha = 1 - versionCodeProgress
                            scaleX = 1 - (versionCodeProgress * 0.05f)
                            scaleY = 1 - (versionCodeProgress * 0.05f)
                        },
                    color = colorScheme.onSurfaceVariantSummary,
                    text = versionName,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
            }

            LazyColumn(
                state = lazyListState,
                modifier = Modifier
                    .fillMaxSize()
                    .scrollEndHaptic()
                    .overScrollVertical()
                    .nestedScroll(topAppBarScrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(
                    top = scrollPadding.calculateTopPadding(),
                    start = scrollPadding.calculateStartPadding(layoutDirection),
                    end = scrollPadding.calculateEndPadding(layoutDirection),
                ),
                overscrollEffect = null,
            ) {
                item(key = "logoSpacer") {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(
                                logoHeightDp + 52.dp + logoPadding.calculateTopPadding() - scrollPadding.calculateTopPadding() + 126.dp,
                            )
                            .onSizeChanged { onLogoHeightChanged(it.height) },
                    )
                }
                item(key = "about") {
                    Column(
                        modifier = Modifier
                            .fillParentMaxHeight()
                            .padding(bottom = innerPadding.calculateBottomPadding() + 12.dp),
                    ) {
                        Card(
                            modifier = Modifier
                                .padding(horizontal = 12.dp)
                                .then(
                                    if (enableBlur) {
                                        Modifier.textureBlur(
                                            backdrop = backdrop,
                                            shape = RoundedCornerShape(16.dp),
                                            blurRadius = 60f,
                                            colors = BlurColors(blendColors = blendColors),
                                            enabled = true,
                                        )
                                    } else Modifier,
                                ),
                            colors = CardDefaults.defaultColors(
                                if (enableBlur) Color.Transparent else colorScheme.surfaceContainer,
                                Color.Transparent,
                            ),
                        ) {
                            links.forEach {
                                ArrowPreference(
                                    title = it.fullText,
                                    onClick = { onOpenLink(it.url) },
                                )
                            }
                        }
                        Spacer(
                            Modifier.height(
                                WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
                                    WindowInsets.captionBar.asPaddingValues().calculateBottomPadding(),
                            ),
                        )
                    }
                }
            }
        }
    }
}