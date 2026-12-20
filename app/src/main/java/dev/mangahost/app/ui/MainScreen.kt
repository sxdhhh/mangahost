package dev.mangahost.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mangahost.app.core.AppLog
import dev.mangahost.app.core.HostOrchestrator
import dev.mangahost.app.core.RepoStore
import dev.mangahost.app.core.Repositories
import dev.mangahost.app.core.UpdateCenter
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.icon.extended.Pause
import top.yukonga.miuix.kmp.icon.extended.Play
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 主界面 —— 布局（按用户描述）：
 *   1) 仓库列表（bandcomic 8 个仓库，可勾选；显示「已拉取」状态）
 *   2) 官方源 / 镜像源 选项
 *   3) 一键起服务
 *   4) 状态（本机地址 / 隧道 URL）
 *   5) 日志框（双引擎丝滑滚动）
 */
@Composable
fun MainScreen(modifier: Modifier = Modifier) {
    // ★ 2026-12-20：关于页改成 KernelSU-Style-UI-Kit 的 AboutMiuix 全屏页面（用户要求）。
    //   原来右上角 Info 点开是 AboutDialog 弹窗；现在点开是整页 AboutPage（带流动渐变背景、
    //   渐变 logo、版本、links 卡片）。
    var showAbout by remember { mutableStateOf(false) }
    if (showAbout) {
        androidx.compose.material3.Surface(
            modifier = modifier.fillMaxSize(),
            color = MiuixTheme.colorScheme.surface,
        ) {
            AboutPage(onBack = { showAbout = false })
        }
        return
    }
    MainScreenContent(modifier = modifier, onShowAbout = { showAbout = true })
}

@Composable
private fun MainScreenContent(modifier: Modifier = Modifier, onShowAbout: () -> Unit) {
    val context = LocalContext.current

    var selectedRepo by remember { mutableStateOf(Repositories.DEFAULT.id) }
    var sourceMode by remember { mutableStateOf(HostOrchestrator.SourceMode.OFFICIAL) }
    var fetchedVersion by remember { mutableIntStateOf(0) }
    val fetched = remember(fetchedVersion) {
        Repositories.ALL.filter { RepoStore.isFetched(context, it.id) }
    }

    // ---- 关于 / 更新 / 公告 ----
    // ★ 2026-12-20 弹窗关闭动画：旧写法 `if (showAbout) AboutDialog(...)` 直接卸载
    //   Composable，miuix WindowDialog 的 hide 动画没机会播 →「只有展开有动画」。
    //   现在拆成「数据 + show 布尔」两层：关闭时先 show=false（播 hide），
    //   等 onDismissFinished 回调后才清数据 / 卸载。
    var updateVisible by remember { mutableStateOf(false) }
    var announcementVisible by remember { mutableStateOf(false) }
    var updateRelease by remember { mutableStateOf<UpdateCenter.ReleaseInfo?>(null) }
    var announcement by remember { mutableStateOf<UpdateCenter.Announcement?>(null) }

    // 启动自动检查（后台 IO，不卡首屏）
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 标题行：左标题 + 右上角「关于」图标（点击弹关于：版本/作者/仓库）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MiuixText(
                text = "漫画宿主",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Icon(
                imageVector = MiuixIcons.Regular.Info,
                contentDescription = "关于",
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier
                    .size(24.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onShowAbout() },
            )
        }

        // ---- 1) 仓库选择 ----
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.defaultColors()) {
            Column(
                Modifier
                    .padding(12.dp)
                    .heightIn(max = 240.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                MiuixText(
                    text = "仓库（bandcomic 作者的 8 个源，选哪个启哪个）",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurfaceContainer,
                )
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (r in Repositories.ALL) {
                        val isFetched = fetched.any { it.id == r.id }
                        val isSelected = selectedRepo == r.id
                        // 选中底色平滑过渡（原来瞬间硬切，没有反馈动画）
                        val rowBg by animateColorAsState(
                            targetValue = if (isSelected) MiuixTheme.colorScheme.primaryContainer else Color.Transparent,
                            animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                            label = "repoRowBg",
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(rowBg)
                                .clickable { selectedRepo = r.id }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = MiuixIcons.Regular.Ok,
                                            contentDescription = "已选择",
                                            modifier = Modifier.size(14.dp),
                                            tint = MiuixTheme.colorScheme.primary,
                                        )
                                        Spacer(Modifier.width(4.dp))
                                    }
                                    MiuixText(
                                        text = r.title,
                                        fontSize = 13.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isSelected) MiuixTheme.colorScheme.primary
                                        else MiuixTheme.colorScheme.onSurfaceContainer,
                                    )
                                }
                                MiuixText(
                                    text = r.language,
                                    fontSize = 10.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (isSelected) {
                                    MiuixText(
                                        text = "已选",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MiuixTheme.colorScheme.primary,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                if (isFetched) {
                                    Icon(
                                        imageVector = MiuixIcons.Regular.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(13.dp),
                                        tint = MiuixTheme.colorScheme.primary,
                                    )
                                    Spacer(Modifier.width(3.dp))
                                }
                                MiuixText(
                                    text = if (isFetched) "已拉取" else "未拉取",
                                    fontSize = 11.sp,
                                    color = if (isFetched) MiuixTheme.colorScheme.primary
                                    else MiuixTheme.colorScheme.onSurfaceContainerVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        // ---- 2) 源模式 ----
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.defaultColors()) {
            Column(Modifier.padding(12.dp)) {
                MiuixText(
                    text = "源",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurfaceContainer,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SourceChip("官方源", sourceMode == HostOrchestrator.SourceMode.OFFICIAL) {
                        sourceMode = HostOrchestrator.SourceMode.OFFICIAL
                    }
                    SourceChip("镜像源", sourceMode == HostOrchestrator.SourceMode.MIRROR) {
                        sourceMode = HostOrchestrator.SourceMode.MIRROR
                    }
                }
            }
        }

        // ---- 3) 启动 / 停止 ----
        val busy = HostOrchestrator.state is HostOrchestrator.State.Fetching ||
            HostOrchestrator.state is HostOrchestrator.State.Starting
        val running = HostOrchestrator.state is HostOrchestrator.State.Ready

        // ★ 启动 icon 动画：忙碌时 Refresh 图标无限旋转（原来只是静态换图标，看不出在动）
        val spin = rememberInfiniteTransition(label = "startSpin")
        // ★ 用 animateFloat（animateValue 需要 typeConverter，且类型推断会失败）
        val spinDeg by spin.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 700, easing = LinearEasing),
                repeatMode = androidx.compose.animation.core.RepeatMode.Restart,
            ),
            label = "spinDeg",
        )
        // 按钮底色随「启动 / 停止」平滑过渡
        val actionBg by animateColorAsState(
            targetValue = if (running) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary,
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            label = "actionBg",
        )
        // 图标切换（Play ↔ Pause）缩放过渡
        val iconScale by animateFloatAsState(
            targetValue = if (busy) 0.82f else 1f,
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            label = "iconScale",
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = {
                    HostOrchestrator.startOneClick(context, selectedRepo, sourceMode)
                    fetchedVersion++
                },
                modifier = Modifier.weight(1f),
                enabled = !busy && !running,
                colors = ButtonDefaults.buttonColors(
                    color = actionBg,
                    contentColor = MiuixTheme.colorScheme.onPrimary,
                ),
            ) {
                Icon(
                    imageVector = if (busy) MiuixIcons.Regular.Refresh else MiuixIcons.Regular.Play,
                    contentDescription = null,
                    modifier = Modifier
                        .size(16.dp)
                        .graphicsLayer { scaleX = iconScale; scaleY = iconScale }
                        .then(if (busy) Modifier.rotate(spinDeg) else Modifier),
                )
                Spacer(Modifier.width(6.dp))
                MiuixText(
                    text = if (busy) "处理中…" else "一键起服务",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            // ★ 停止键：原来只有启动没有停止（用户 2026-12-19 指出）
            Button(
                onClick = { HostOrchestrator.stop() },
                modifier = Modifier.weight(1f),
                enabled = running || busy,
                colors = ButtonDefaults.buttonColors(
                    color = MiuixTheme.colorScheme.secondaryContainer,
                    contentColor = MiuixTheme.colorScheme.onSecondaryContainer,
                ),
            ) {
                Icon(
                    imageVector = MiuixIcons.Regular.Pause,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                MiuixText(
                    text = "停止服务",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        // ---- 4) 状态（高度变化平滑过渡） ----
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(tween(durationMillis = 220, easing = FastOutSlowInEasing)),
        ) {
            when (val s = HostOrchestrator.state) {
            is HostOrchestrator.State.Ready -> {
                Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.defaultColors()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SelectableRow("本机地址", s.localUrl)
                        SelectableRow("本机 IP", s.lanUrl ?: "(无网络)")
                        SelectableRow("隧道 URL", s.publicUrl ?: "(隧道不可用)")
                    }
                }
            }
            is HostOrchestrator.State.Failed -> {
                Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.defaultColors()) {
                    Column(Modifier.padding(12.dp)) {
                        MiuixText(
                            text = "失败：" + s.message,
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.error,
                        )
                    }
                }
            }
            else -> {}
            }
        }

        // ---- 5) 日志（独立 composable：状态封闭，重组不波及上方卡片） ----
        LogPane(modifier = Modifier.fillMaxWidth().weight(1f))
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
    // ★ 更新弹窗优先；它开着时不同时弹出公告。更新关掉后公告会自动弹。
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

/**
 * 日志面板 —— **独立 composable**，双引擎状态只在这里重组。
 *
 * 之前把 logs/revealed 放在 MainScreen 顶层 → 每帧 `revealed` 变化都
 * 让整个 MainScreen（8 个仓库行 + 3 张卡片）重组 → 必然卡。
 */
@Composable
private fun LogPane(modifier: Modifier = Modifier) {
    val context = LocalContext.current

    // 日志轮询 600ms（与老叟一致）
    var logs by remember { mutableStateOf(AppLog.snapshot()) }
    var lastLogSize by remember { mutableIntStateOf(-1) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(600)
            val fresh = AppLog.snapshot()
            if (fresh.size != lastLogSize) {
                lastLogSize = fresh.size
                logs = fresh
            }
        }
    }

    // 双引擎丝滑滚动：返回已揭示条数
    val listState = rememberLazyListState()
    val revealed = AutoFollowScrollLazy(lazyState = listState, itemCount = logs.size)
    val shownLogs = remember(logs, revealed) {
        if (revealed >= logs.size) logs else logs.take(revealed)
    }

    Card(modifier = modifier, colors = CardDefaults.defaultColors()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 6.dp, top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MiuixText(
                    text = "日志（${logs.size}）",
                    fontSize = 11.sp,
                    color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                )
                TextButton(
                    text = "导出日志",
                    onClick = { copyLogsToClipboard(context, logs) },
                )
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // ★ key = entry.id：同一条日志不会因列表增长被重建 → 淡入只播一次
                items(shownLogs, key = { it.id }) { entry ->
                    LogLine(entry)
                }
            }
        }
    }
}

/**
 * 单条日志：首次出现时淡入（alpha 0 → 1），并轻微上移落位。
 *
 * 用 `entry.id` 作 key（LazyColumn key 也是它），所以：
 *  - 新日志 → 新建 item → 播一次淡入；
 *  - 旧日志 → 复用 item，不再重播（不会整屏闪）。
 */
@Composable
private fun LogLine(entry: dev.mangahost.app.core.AppLog.Entry) {
    val alpha = remember { Animatable(0f) }
    val rise = remember { Animatable(8f) }
    LaunchedEffect(entry.id) {
        launch {
            alpha.animateTo(1f, tween(durationMillis = 320, easing = FastOutSlowInEasing))
        }
        launch {
            rise.animateTo(0f, tween(durationMillis = 320, easing = FastOutSlowInEasing))
        }
    }
    MiuixText(
        text = entry.line,
        fontSize = 10.sp,
        fontFamily = FontFamily.Monospace,
        color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
        modifier = Modifier
            .graphicsLayer {
                this.alpha = alpha.value
                translationY = rise.value
            },
    )
}

/** 把全部日志复制到系统剪贴板（导出）。 */
private fun copyLogsToClipboard(context: android.content.Context, logs: List<AppLog.Entry>) {
    runCatching {
        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                as android.content.ClipboardManager
        val text = logs.joinToString("\n") { it.line }
        cm.setPrimaryClip(android.content.ClipData.newPlainText("mangahost-log", text))
        AppLog.i("UI", "日志已复制到剪贴板（${logs.size} 条）")
    }.onFailure {
        AppLog.w("UI", "复制日志失败：${it.message}")
    }
}

@Composable
private fun SelectableRow(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        MiuixText(label, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceContainerVariant)
        SelectionContainer {
            MiuixText(
                value,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                color = MiuixTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun SourceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    // 选中/未选中底色平滑过渡（原来硬切，且没有按压之外的反馈动画）
    val bg by animateColorAsState(
        targetValue = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryVariant,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "chipBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryVariant,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "chipFg",
    )
    TextButton(
        text = label,
        onClick = onClick,
        colors = ButtonDefaults.textButtonColors(
            color = bg,
            textColor = fg,
        ),
    )
}