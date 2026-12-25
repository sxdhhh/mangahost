package dev.mangahost.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mangahost.app.core.AppLog
import dev.mangahost.app.core.UpdateCenter
import dev.mangahost.app.ui.appearance.AppearancePage
import dev.mangahost.app.ui.glass.FloatingBottomBar
import dev.mangahost.app.ui.glass.FloatingBottomBarDefaults
import dev.mangahost.app.ui.glass.FloatingBottomBarMode
import dev.mangahost.app.ui.glass.GlassBackend
import dev.mangahost.app.ui.glass.LocalPageBackdrop
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ContactsBook
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.Home
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.icon.extended.Update
import top.yukonga.miuix.kmp.nav.core.NavBackStack
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.rememberNavBackStack
import top.yukonga.miuix.kmp.nav.gesture.PredictiveBackHandler
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.transition.NavTransitions
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 底部 Tab 栏的三项（主页 / 漫画 / 设置）。 */
enum class MainTab(val title: String) {
    HOME("主页"),
    MANGA("漫画"),
    SYNC("同步"),
    SETTINGS("设置"),
}

/** 底栏本体实高（FloatingBottomBar 内部 64.dp；2026-12-20 用户要求「悬浮 tab 栏调大点」56→64）。 */
private val BottomBarHeight: Dp = 64.dp
/** 底栏自身外边距（PraxisBottomBar 内部 bottom padding 12.dp）。 */
private val BottomBarBreath: Dp = 12.dp
/** 底栏再上抬一点（用户要求「向上移动一点」：8dp → 16dp）。 */
private val BottomBarLift: Dp = 16.dp

/**
 * 应用壳：**miuix `NavDisplay` 栈**（子页进入/返回有转场动画 + 预测性返回）
 * ＋ Tab 壳（`HorizontalPager` 切页动画 + 渐变模糊顶栏 + 液态玻璃底栏）。
 *
 * ## 子页转场为什么用 `NavDisplay` 而不是 `if (showAbout)`（本轮修复）
 *
 * 上一版子页是布尔 `if (showAbout) AboutPage() else 壳`：切进去是**瞬时替换**，
 * 没有任何动画（用户报「进入关于页没有切页动画」）。Praxis 的同款问题用
 * miuix-nav 的 `NavDisplay(backStack, transition = NavTransition)` 解决：
 * 转场只由**栈深**驱动，`push` 时播进入动画、`pop` 时播返回动画，
 * 而且预测性返回手势（跟手）也是 NavDisplay 内置的。
 *
 * 所以这里是 Praxis 1:1 的最小骨架：
 *  - `@Serializable sealed interface MangaRoute : NavKey`（见 MangaNav.kt）
 *  - `rememberNavBackStack<MangaRoute>(MangaRoute.Root)`
 *  - `NavDisplay(backStack, onBack = { nav.pop() }, transition = NavTransitions.MiuixDefault)`
 *    + `entry<MangaRoute.Root/About/Appearance>`
 *  - `MangaNavigator`（push 判栈顶幂等 / pop 100ms 防抖 / 栈底不弹）照抄 Praxis `Navigator`。
 *
 * ## Tab 切页动画（Praxis `MainShellPage` + `MainPagerState` 同款）
 *
 * `HorizontalPager` 驱动三 Tab（`userScrollEnabled`、`overscrollEffect = null`、
 * `beyondViewportPageCount = 1`）；底栏点击 → `MainPagerState.animateToPage`
 * （选中态先亮、`MutatePriority.UserInput`、距离累加补齐、`100*distance+100`）。
 *
 * ## 层级纪律（Praxis 的教训）
 *
 *  - 内容（含 Pager）包在 `AppScaffold` 的 `layerBackdrop` 里；底栏在 `bottomBar` 槽，
 *    在采样源**之外**（否则玻璃采到自己 → 一圈重影）；
 *  - `LocalBottomBarInset` 只经 `AppScaffold` 换成 `LocalScrollBottomLimit` 进滚动容器的
 *    `contentPadding.bottom`，**不进内容区 PaddingValues**：内容从玻璃下穿过；
 *  - 顶部 `LocalTopBarInset` 由滚动容器当 `contentPadding.top` 消费。
 */
@Composable
fun MangahostShell() {
    val backStack = rememberNavBackStack<MangaRoute>(MangaRoute.Root)
    val navigator = remember(backStack) { MangaNavigator(backStack) }
    val navTransition = AppTransitions.of(dev.mangahost.app.core.AppSettings.predictiveBackAnimation)

    // ── 卡片 → 详情 共享元素转场：**一个 Animatable 驱动全部四层** ──
    // 见 CoverTransition 注释：容器 / 封面 / 背景 / 内容都读同一个 p，不会两套动画各跑各的。
    val scope = rememberCoroutineScope()
    val coverAnim = remember { androidx.compose.animation.core.Animatable(0f) }
    // 直接绑定（不是 LaunchedEffect）：动画第一帧就要能读到进度，不能等副作用跑完
    CoverTransition.bind(coverAnim)

    val topRoute = backStack.lastOrNull()
    val onDetail = topRoute is MangaRoute.MangaDetail

    // 进入详情：p 0 → 1。
    // 两个必须的护栏：
    //  1) 只有「锚点就是这条详情」才播 —— 否则从阅读页返回详情会再播一遍展开动画；
    //  2) 从下载页等地方直接进详情（没点过卡片）→ anchor 为 null，直接给 p=1（不做动画）。
    val detailRoute = topRoute as? MangaRoute.MangaDetail
    // 已经展开过的漫画：详情 → 阅读 → 返回详情时不能重播展开动画
    var expandedFor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(detailRoute) {
        val a = CoverTransition.anchor
        if (detailRoute == null) return@LaunchedEffect
        val fresh = a != null && a.comicId == detailRoute.comicId && expandedFor != detailRoute.comicId
        if (fresh) {
            expandedFor = detailRoute.comicId
            coverAnim.snapTo(0f)
            coverAnim.animateTo(
                1f,
                androidx.compose.animation.core.tween(
                    CoverTransition.ENTER_MS,
                    easing = CoverTransition.EnterEasing,
                ),
            )
        } else {
            // 不是从卡片进来的，或已经展开过（阅读页返回）：直接到位
            coverAnim.snapTo(1f)
        }
    }

    // 返回：先把 p 收回 0（封面缩回卡片），再真正出栈。
    // dismissing 标记挡「动画过程中连按返回」—— 否则会连开两个协程、pop 两次。
    var dismissing by remember { mutableStateOf(false) }
    val dismissDetail: () -> Unit = dismiss@{
        if (dismissing) return@dismiss
        if (coverAnim.value > 0.01f) {
            dismissing = true
            scope.launch {
                try {
                    coverAnim.animateTo(
                        0f,
                        androidx.compose.animation.core.tween(
                            CoverTransition.REVERSE_MS,
                            easing = CoverTransition.ReverseEasing,
                        ),
                    )
                    CoverTransition.clear()
                    expandedFor = null
                    navigator.pop()
                } finally {
                    dismissing = false
                }
            }
        } else {
            CoverTransition.clear()
            expandedFor = null
            navigator.pop()
        }
    }

    androidx.compose.animation.SharedTransitionLayout {
    androidx.compose.runtime.CompositionLocalProvider(LocalSharedScope provides this) {
    Box(
        Modifier
            .fillMaxSize()
            // 窗口真实像素尺寸：给锚点夹回可见区用（原始卡片滚出屏幕时的回退）
            .onGloballyPositioned { c ->
                CoverTransition.windowSize = androidx.compose.ui.geometry.Size(
                    c.size.width.toFloat(),
                    c.size.height.toFloat(),
                )
            },
    ) {
    NavDisplay(
        backStack = backStack,
        modifier = Modifier.fillMaxSize(),
        onBack = { if (onDetail) dismissDetail() else navigator.pop() },
        transition = navTransition,
        // 压暗由 CoverTransition 自己算（跟随卡片展开进度），NavDisplay 的 dim 置 0
        effects = NavDisplayEffects(dimAmount = 0f),
    ) {
        entry<MangaRoute.Root> {
            // 背景层：模糊 + 暗化 + 轻微缩小，随 p 联动（只作用于首页，不模糊详情）
            CoverBackdrop { RootShell(navigator = navigator) }
        }
        entry<MangaRoute.About> {
            AboutPage(onBack = { navigator.pop() })
        }
        entry<MangaRoute.Appearance> {
            AppearancePage(onBack = { navigator.pop() })
        }
        entry<MangaRoute.AstroBox> {
            AstroBoxPage(onBack = { navigator.pop() })
        }
        entry<MangaRoute.Sources> {
            SourcesPage(onBack = { navigator.pop() })
        }
        entry<MangaRoute.Log> {
            LogPage(onBack = { navigator.pop() })
        }
        entry<MangaRoute.MangaDetail>(transition = AppTransitions.DetailNone) { route ->
            MangaDetailPage(
                comicId = route.comicId,
                sourceKey = route.sourceKey,
                title = route.title,
                coverUrl = route.coverUrl,
                onBack = dismissDetail,
                onRead = { chapter, chapterTitle ->
                    navigator.push(MangaRoute.MangaReader(route.comicId, route.sourceKey, chapter, chapterTitle))
                },
                onUploadToWatch = { navigator.push(MangaRoute.Upload(listOf(route.comicId))) },
            )
        }
        entry<MangaRoute.MangaReader> { route ->
            MangaReaderPage(
                comicId = route.comicId,
                sourceKey = route.sourceKey,
                chapter = route.chapter,
                title = route.title,
                onBack = { navigator.pop() },
                onSendToWatch = { navigator.push(MangaRoute.Upload(listOf(route.comicId))) },
            )
        }
        entry<MangaRoute.Upload> { route ->
            UploadPage(comicIds = route.comicIds, onBack = { navigator.pop() })
        }
        entry<MangaRoute.Debug> {
            DebugPage(onBack = { navigator.pop() })
        }
        entry<MangaRoute.Downloads> {
            DownloadsPage(
                onBack = { navigator.pop() },
                onUploadToWatch = { ids ->
                    if (ids.isNotEmpty()) navigator.push(MangaRoute.Upload(ids))
                },
                onOpenDetail = { t ->
                    navigator.push(
                        MangaRoute.MangaDetail(
                            comicId = t.comicId,
                            sourceKey = t.sourceKey,
                            title = t.name,
                            coverUrl = t.coverUrl,
                        ),
                    )
                },
            )
        }
    }
    // 共享封面图片层：盖在整个 NavDisplay 之上（只在详情转场期间显示）
    SharedCoverLayer()
    }
    }
    }
}

/**
 * 根页（Tab 壳）：Pager + AppScaffold + 液态玻璃底栏 + 更新弹窗。
 *
 * 返回键第二级（Praxis `MainScreenBackHandler` 思路）：
 * 栈里只有根页、且不在主页 Tab 时，返回带着动画回主页；主页不拦截（系统退出 App）。
 */
@Composable
private fun RootShell(navigator: MangaNavigator) {
    val pagerState = rememberPagerState(
        initialPage = MainTab.HOME.ordinal,
        pageCount = { MainTab.entries.size },
    )
    val mainPagerState = rememberMainPagerState(pagerState)
    val currentPage = pagerState.currentPage
    val selectedTab = MainTab.entries.getOrElse(mainPagerState.selectedPage) { MainTab.HOME }
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomBarSlot: Dp = BottomBarHeight + BottomBarBreath + BottomBarLift + navBarBottom

    // 手势横滑后同步选中态（isNavigating 期间同步会被拽回去）。
    LaunchedEffect(currentPage) { mainPagerState.syncPage() }

    // ---- 更新 / 公告弹窗（跨 Tab 共用；关闭动画用数据+show 两层） ----
    var updateVisible by remember { mutableStateOf(false) }
    var announcementVisible by remember { mutableStateOf(false) }
    var updateRelease by remember { mutableStateOf<UpdateCenter.ReleaseInfo?>(null) }
    var announcement by remember { mutableStateOf<UpdateCenter.Announcement?>(null) }
    LaunchedEffect(Unit) {
        val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            UpdateCenter.check()
        }
        when (result) {
            is UpdateCenter.Result.Available -> {
                if (result.updateAvailable && result.release != null) {
                    updateRelease = result.release
                    updateVisible = true
                }
                val a = result.announcement
                if (a != null && UpdateCenter.shouldShowAnnouncement(a)) {
                    announcement = a
                    announcementVisible = true
                }
            }
            is UpdateCenter.Result.Failed -> AppLog.w("UI", "更新检查失败：${result.message}")
            else -> {}
        }
    }

    // 返回键第二级：只剩根页且不在主页 Tab → 带动画回主页（主页不拦截 → 系统退出）。
    PredictiveBackHandler(
        enabled = navigator.backStackSize() == 1 && selectedTab != MainTab.HOME,
        onProgress = { events -> events.collect { } },
        onCommit = { mainPagerState.animateToPage(MainTab.HOME.ordinal) },
        onCancel = { },
    )

    CompositionLocalProvider(LocalBottomBarInset provides bottomBarSlot) {
        AppScaffold(
            title = selectedTab.title,
            modifier = Modifier.fillMaxSize(),
            topBarActions = {
                // 下载入口在「漫画」Tab 的顶栏（用户：下载不是在主页，是在漫画页）
                if (selectedTab == MainTab.MANGA) {
                    IconButton(onClick = { navigator.push(MangaRoute.Downloads) }) {
                        Icon(
                            imageVector = MiuixIcons.Download,
                            contentDescription = "下载",
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                }
            },
            bottomBar = {
                val backdrop = LocalPageBackdrop.current
                val mode = when {
                    backdrop == null -> FloatingBottomBarMode.None
                    GlassBackend.noGlassAtAll -> FloatingBottomBarMode.None
                    GlassBackend.useLowPipeline -> FloatingBottomBarMode.Blur
                    else -> FloatingBottomBarMode.LiquidGlass
                }
                val barModifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = navBarBottom + BottomBarLift)
                if (backdrop == null) {
                    FallbackBottomBar(
                        tab = selectedTab,
                        onSelect = { mainPagerState.animateToPage(it.ordinal) },
                        modifier = barModifier,
                    )
                } else {
                    FloatingBottomBar(
                        items = MainTab.entries,
                        selectedIndex = { mainPagerState.selectedPage },
                        onSelected = { index -> mainPagerState.animateToPage(index) },
                        backdrop = backdrop,
                        modifier = barModifier,
                        mode = mode,
                        colors = FloatingBottomBarDefaults.colors(
                            containerColor = MiuixTheme.colorScheme.surface,
                        ),
                        iconContent = { item, _ ->
                            Icon(
                                imageVector = item.icon(),
                                contentDescription = item.title,
                                modifier = Modifier.size(24.dp),
                            )
                        },
                        labelContent = { item, _ ->
                            MiuixText(
                                text = item.title,
                                style = MiuixTheme.textStyles.footnote1,
                            )
                        },
                    )
                }
            },
        ) { _ ->
            // Pager 在内容区（AppScaffold 的 layerBackdrop 采样源内）
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = true,
                overscrollEffect = null,
                beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                when (MainTab.entries.getOrElse(page) { MainTab.HOME }) {
                    MainTab.HOME -> HomePage()
                    MainTab.MANGA -> MangaScreen(
                        onGoHome = { mainPagerState.animateToPage(MainTab.HOME.ordinal) },
                        onOpenDetail = { item, sourceKey ->
                            navigator.push(
                                MangaRoute.MangaDetail(
                                    comicId = item.comicId,
                                    sourceKey = sourceKey,
                                    title = item.title,
                                    coverUrl = item.coverUrl,
                                ),
                            )
                        },
                    )
                    MainTab.SYNC -> SyncScreen()
                    MainTab.SETTINGS -> SettingsScreen(
                        onOpenAbout = { navigator.push(MangaRoute.About) },
                        onOpenAppearance = { navigator.push(MangaRoute.Appearance) },
                        onOpenAstroBox = { navigator.push(MangaRoute.AstroBox) },
                        onOpenSources = { navigator.push(MangaRoute.Sources) },
                        onOpenLog = { navigator.push(MangaRoute.Log) },
                        onOpenDebug = { navigator.push(MangaRoute.Debug) },
                    )
                }
            }
        }
    }

    // ---- 弹窗：更新 / 公告（miuix WindowDialog）----
    updateRelease?.let { rel ->
        UpdateDialog(
            release = rel,
            show = updateVisible,
            onDismiss = {
                if (updateVisible) updateVisible = false
                else updateRelease = null
            },
        )
    }
    if (updateRelease == null || !updateVisible) announcement?.let { a ->
        AnnouncementDialog(
            announcement = a,
            show = announcementVisible,
            onDismiss = {
                if (announcementVisible) {
                    announcementVisible = false
                } else {
                    UpdateCenter.acknowledgeAnnouncement(a)
                    announcement = null
                }
            },
            onSilence = {
                UpdateCenter.silenceAnnouncement(a)
                announcement = null
                announcementVisible = false
            },
        )
    }
}

/** 无采样源时的实色降级底栏（miuix `FloatingNavigationBar`，不碰 blur 类）。 */
@Composable
private fun FallbackBottomBar(
    tab: MainTab,
    onSelect: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    top.yukonga.miuix.kmp.basic.FloatingNavigationBar(
        modifier = modifier,
        color = MiuixTheme.colorScheme.surface,
        cornerRadius = 28.dp,
    ) {
        MainTab.entries.forEach { item ->
            top.yukonga.miuix.kmp.basic.FloatingNavigationBarItem(
                selected = item == tab,
                onClick = { onSelect(item) },
                icon = item.icon(),
                label = item.title,
            )
        }
    }
}

/** Tab → 图标（穷举无 else：新增 Tab 忘了给图标就是编译错误）。 */
private fun MainTab.icon(): androidx.compose.ui.graphics.vector.ImageVector = when (this) {
    MainTab.HOME -> MiuixIcons.Home
    MainTab.MANGA -> MiuixIcons.ContactsBook
    MainTab.SYNC -> MiuixIcons.Update
    MainTab.SETTINGS -> MiuixIcons.Settings
}
