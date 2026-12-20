package dev.mangahost.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mangahost.app.core.AppLog
import dev.mangahost.app.core.UpdateCenter
import dev.mangahost.app.ui.glass.FloatingBottomBar
import dev.mangahost.app.ui.glass.FloatingBottomBarDefaults
import dev.mangahost.app.ui.glass.FloatingBottomBarMode
import dev.mangahost.app.ui.glass.GlassBackend
import dev.mangahost.app.ui.glass.LocalPageBackdrop
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ContactsBook
import top.yukonga.miuix.kmp.icon.extended.Home
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.nav.gesture.PredictiveBackHandler
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 底部 Tab 栏的三项（主页 / 漫画 / 设置）。 */
enum class MainTab(val title: String) {
    HOME("主页"),
    MANGA("漫画"),
    SETTINGS("设置"),
}

/** 底栏本体实高（FloatingBottomBar 内部 64.dp）。 */
private val BottomBarHeight: Dp = 64.dp
/** 底栏自身外边距（PraxisBottomBar 内部 bottom padding 12.dp）。 */
private val BottomBarBreath: Dp = 12.dp

/**
 * 应用壳：Scaffold（Praxis 同款渐变模糊顶栏）+ 三个 Tab + 悬浮液态玻璃底栏。
 *
 * ## 液态玻璃底栏的层级纪律（Praxis 的教训）
 *
 *  - 底栏放 `AppScaffold` 的 `bottomBar` 槽：它在内容层的 `layerBackdrop` 采样源**之外**，
 *    不会被录进内容采样（否则玻璃采到自己 → 一圈重影）；
 *  - `LocalBottomBarInset` 只经 `AppScaffold` 换成 `LocalScrollBottomLimit` 进滚动容器
 *    的 `contentPadding.bottom`，**不进内容区 PaddingValues**；内容能从玻璃底栏下方穿过；
 *  - 顶部同理：`LocalTopBarInset` 由滚动容器当 `contentPadding.top` 消费，
 *    内容初始在顶栏下方、滚动时能穿过顶栏下方（否则渐变模糊采不到内容）。
 *
 * ## 预测性返回（miuix `PredictiveBackHandler`，与 zurück 链共存）
 *
 *  - About 子页：返回关闭 About；
 *  - 非主页 Tab（漫画 / 设置）：返回回到主页（Praxis `MainScreenBackHandler` 思路）；
 *  - 主页：不拦截 → 系统默认退出。
 */
@Composable
fun MangahostShell() {
    var tab by remember { mutableStateOf(MainTab.HOME) }
    var showAbout by remember { mutableStateOf(false) }
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomBarSlot: Dp = BottomBarHeight + BottomBarBreath + navBarBottom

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

    // ---- 预测性返回：二级页 / 非主页 Tab ----
    // ① About 子页：返回关闭 About。手势进度流向空消费（关页动画由 AboutPage 自己处理）。
    PredictiveBackHandler(
        enabled = showAbout,
        onProgress = { events -> events.collect { /* 不消费中途进度 */ } },
        onCommit = { showAbout = false },
        onCancel = { },
    )
    // ② 非主页 Tab：返回回到主页（主页不拦截，留给系统退出 App）。
    PredictiveBackHandler(
        enabled = !showAbout && tab != MainTab.HOME,
        onProgress = { events -> events.collect { /* 同上 */ } },
        onCommit = { tab = MainTab.HOME },
        onCancel = { },
    )

    CompositionLocalProvider(LocalBottomBarInset provides bottomBarSlot) {
        if (showAbout) {
            // AboutPage 自带 Scaffold + 返回箭头；全屏盖住壳（底栏自然被盖）。
            AboutPage(onBack = { showAbout = false })
        } else {
            AppScaffold(
                title = tab.title,
                modifier = Modifier.fillMaxSize(),
                bottomBar = {
                    val backdrop = LocalPageBackdrop.current
                    val mode = when {
                        backdrop == null -> FloatingBottomBarMode.None
                        GlassBackend.noGlassAtAll -> FloatingBottomBarMode.None
                        GlassBackend.useLowPipeline -> FloatingBottomBarMode.Blur
                        else -> FloatingBottomBarMode.LiquidGlass
                    }
                    if (backdrop == null) {
                        // 无采样源（低版本 / 未下发）：实色 miuix 底栏，不碰 blur 类。
                        FallbackBottomBar(
                            tab = tab,
                            onSelect = { tab = it },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = navBarBottom),
                        )
                    } else {
                        FloatingBottomBar(
                            items = MainTab.entries,
                            selectedIndex = { MainTab.entries.indexOf(tab).coerceAtLeast(0) },
                            onSelected = { index ->
                                MainTab.entries.getOrNull(index)?.let { tab = it }
                            },
                            backdrop = backdrop,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = navBarBottom),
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
                Box(Modifier.fillMaxSize()) {
                    when (tab) {
                        MainTab.HOME -> HomePage()
                        MainTab.MANGA -> MangaScreen()
                        MainTab.SETTINGS -> SettingsScreen(onOpenAbout = { showAbout = true })
                    }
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
    MainTab.SETTINGS -> MiuixIcons.Settings
}
