package dev.mangahost.app.ui

import androidx.compose.animation.animateColorAsState
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.icon.extended.Download
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mangahost.app.core.AppLog
import dev.mangahost.app.core.Repositories
import dev.mangahost.app.core.AppSettings
import dev.mangahost.app.core.HostOrchestrator
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Pause
import top.yukonga.miuix.kmp.icon.extended.Play
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 主页（Tab 一）：
 *  - 一键起服务 / 停止服务
 *  - 状态：本机地址 / 本机 IP / 隧道 URL
 *  - 日志框（双引擎丝滑滚动）
 *
 * 「仓库选择 / 源模式 / 关于」已移到设置页（不再塞在主页）。
 * 顶栏 inset 用 `Spacer` 消费（内容初始落在渐变模糊顶栏下方、滚动时可穿过），
 * 底部只给日志 `LazyColumn` 加 `LocalScrollBottomLimit` 滚动限位，
 * 内容仍能从液态玻璃底栏下方穿过。
 */
@Composable
fun HomePage(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val topInset = LocalTopBarInset.current
    val bottomLimit = LocalScrollBottomLimit.current

    Column(modifier = modifier.fillMaxSize()) {
        // 顶栏高度（不含 BlurOverhang）：内容初始位置在顶栏下方
        Spacer(Modifier.height(topInset))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ---- 启动选项（上游仓库 / 源）：恢复旧版自绘样式 ----
            val contextRepo = LocalContext.current
            var fetchedVersion by remember { mutableIntStateOf(0) }
            val fetched = remember(fetchedVersion) {
                Repositories.ALL.filter { dev.mangahost.app.core.RepoStore.isFetched(contextRepo, it.id) }
            }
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
                            val isSelected = AppSettings.selectedRepoId == r.id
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
                                    .clickable { AppSettings.selectedRepoId = r.id }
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
            // ---- 源模式：恢复旧版 SourceChip 双选 ----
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
                        SourceChip("官方源", AppSettings.sourceMode == HostOrchestrator.SourceMode.OFFICIAL) {
                            AppSettings.sourceMode = HostOrchestrator.SourceMode.OFFICIAL
                        }
                        SourceChip("镜像源", AppSettings.sourceMode == HostOrchestrator.SourceMode.MIRROR) {
                            AppSettings.sourceMode = HostOrchestrator.SourceMode.MIRROR
                        }
                    }
                }
            }
            // ---- 启动 / 停止 ----
            val busy = HostOrchestrator.state is HostOrchestrator.State.Fetching ||
                HostOrchestrator.state is HostOrchestrator.State.Starting
            val running = HostOrchestrator.state is HostOrchestrator.State.Ready
            val spin = rememberInfiniteTransition(label = "startSpin")
            val spinDeg by spin.animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 700, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "spinDeg",
            )
            val actionBg by animateColorAsState(
                targetValue = if (running) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary,
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                label = "actionBg",
            )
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
                        HostOrchestrator.startOneClick(
                            context,
                            AppSettings.selectedRepoId,
                            AppSettings.sourceMode,
                        )
                    },
                    modifier = Modifier.weight(1f),
                    enabled = !busy && !running,
                    colors = ButtonDefaults.buttonColors(
                        color = actionBg,
                        contentColor = MiuixTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Icon(
                        imageVector = if (busy) MiuixIcons.Refresh else MiuixIcons.Play,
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
                        imageVector = MiuixIcons.Pause,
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

            // ---- 状态（高度变化平滑过渡） ----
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
        }

        Spacer(Modifier.height(12.dp))
        // ---- 日志（独立 composable：状态封闭，重组不波及上方卡片） ----
        LogPane(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 16.dp),
            bottomLimit = bottomLimit,
        )
        Spacer(Modifier.height(12.dp))
    }
}

/**
 * 日志面板 —— **独立 composable**，双引擎状态只在这里重组。
 *
 * `bottomLimit` = 底栏滚动限位（LocalScrollBottomLimit）：只加在 LazyColumn 的
 * contentPadding.bottom，让最后一条日志能滚到玻璃底栏上方；内容依然能从底栏下穿过。
 */
@Composable
private fun LogPane(modifier: Modifier = Modifier, bottomLimit: androidx.compose.ui.unit.Dp = 0.dp) {
    val context = LocalContext.current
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
                    .padding(horizontal = 10.dp),
                // 底栏滚动限位：最后一条能滚到液态玻璃底栏上方
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    top = 4.dp,
                    bottom = 4.dp + bottomLimit,
                ),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(shownLogs, key = { it.id }) { entry ->
                    LogLine(entry)
                }
            }
        }
    }
}

/**
 * 单条日志：首次出现时淡入（alpha 0 → 1），并轻微上移落位。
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

/** 源模式双选芯片（旧版样式，选中/未选中底色与文字色平滑过渡）。 */
@Composable
private fun SourceChip(label: String, selected: Boolean, onClick: () -> Unit) {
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
