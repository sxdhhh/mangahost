package dev.mangahost.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import dev.mangahost.app.core.LogAnalyzer
import top.yukonga.miuix.kmp.icon.extended.Report
import top.yukonga.miuix.kmp.icon.extended.Share
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mangahost.app.core.AppLog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.FloatingActionButton
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ExpandLess
import top.yukonga.miuix.kmp.icon.extended.ExpandMore
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 日志页（设置 → 日志）—— 结构对齐 Praxis `feature/settings/info/LogScreen.kt`。
 *
 * | Praxis 元素 | 本页 |
 * |---|---|
 * | 轮转文件下拉 → 读盘解析 | 换成 **日志分类下拉**：server / 同步 / astrabox / appcall |
 * | 级别色块 + tag + 时间 + 正文卡片 | 保留（LogEntryCard） |
 * | 长消息折叠（前 5 行 + 展开，expand/shrink + fade） | 保留（COLLAPSE_LINES） |
 * | AutoFollowScrollLazy 弹簧跟随 | 保留 |
 * | 滚顶 / 滚底 FAB（ExpandLess / ExpandMore，阈值 500） | 保留 |
 * | 清空二次确认（不弹窗，4s 自动解除） | 保留 |
 * | 下拉刷新 / 按天文件列表 / 请求记录 | 不做（本 App 只有一条环形缓冲，无分天文件、无网关） |
 *
 * 分类标签来自 [AppLog.Category.label]，提示文案来自 [AppLog.Category.hint]。
 */
@Composable
fun LogPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var saveDialog by remember { mutableStateOf(false) }
    var analyzeDialog by remember { mutableStateOf(false) }
    var allForActions by remember { mutableStateOf(AppLog.snapshot()) }
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(LogAnalyzer.exportText(allForActions).toByteArray(Charsets.UTF_8))
                }
            }.onFailure { AppLog.w("UI", "保存日志失败: " + it.message) }
        }
    }
    AppScaffold(
        title = "日志",
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = { analyzeDialog = true }) {
                Icon(
                    imageVector = MiuixIcons.Report,
                    contentDescription = "分析日志",
                    tint = MiuixTheme.colorScheme.onSurface,
                )
            }
            IconButton(onClick = { saveDialog = true }) {
                Icon(
                    imageVector = MiuixIcons.Share,
                    contentDescription = "保存日志",
                    tint = MiuixTheme.colorScheme.onSurface,
                )
            }
        },
    ) { _ ->
        // ★ LocalTopBarInset / LocalScrollBottomLimit 必须在 AppScaffold 的 content
        //   lambda 里读（在外面读恒为 0，会出现「分类」被渐变顶栏盖住）。
        val topInset = LocalTopBarInset.current
        val bottomLimit = LocalScrollBottomLimit.current
        val categories = AppLog.Category.entries
        val labels = remember { listOf("全部日志") + categories.map { it.label } }
        var categoryIndex by remember { mutableIntStateOf(0) }
        var all by remember { mutableStateOf(AppLog.snapshot()) }
        allForActions = all
        val category = if (categoryIndex == 0) null else categories[categoryIndex - 1]
        val entries = remember(all, categoryIndex) {
            if (category == null) all else all.filter { it.category == category }
        }
        // 新日志进来：600ms 轮询（AppLog 没有 Flow）
        LaunchedEffect(Unit) {
            while (true) {
                val fresh = AppLog.snapshot()
                if (fresh.size != all.size || fresh.lastOrNull()?.id != all.lastOrNull()?.id) {
                    all = fresh
                }
                delay(600)
            }
        }

        Column(Modifier.fillMaxSize()) {
            // ── 顶部分类卡（固定，不参与切换动画） ──
            Column(Modifier.padding(top = topInset + 8.dp)) {
                SmallTitle("分类")
                Card(
                    modifier = Modifier
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 8.dp),
                    colors = CardDefaults.defaultColors(),
                ) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        OverlayDropdownPreference(
                            items = labels,
                            selectedIndex = categoryIndex,
                            title = "日志分类",
                            summary = category?.hint ?: "全部日志（不过滤）",
                            onSelectedIndexChange = { categoryIndex = it },
                        )
                        MiuixText(
                            text = "共 ${entries.size} 条。内存最多保留 2000 条，同步落盘 mangahost.log。",
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                }
                Card(
                    modifier = Modifier
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 8.dp),
                    colors = CardDefaults.defaultColors(),
                ) {
                    ClearLogsRow(
                        onCleared = {
                            AppLog.clear(category)
                            all = AppLog.snapshot()
                        },
                        allLabel = category == null,
                    )
                }
            }

            // ── 日志列表（切换分类：AnimatedContent fade + 横移，进入/退出都有） ──
            AnimatedContent(
                targetState = categoryIndex,
                transitionSpec = {
                    val forward = targetState > initialState
                    val enter = fadeIn(androidx.compose.animation.core.tween(200)) +
                        slideInHorizontally(androidx.compose.animation.core.tween(200)) { if (forward) it / 8 else -it / 8 }
                    val exit = fadeOut(androidx.compose.animation.core.tween(140)) +
                        slideOutHorizontally(androidx.compose.animation.core.tween(200)) { if (forward) -it / 10 else it / 10 }
                    enter togetherWith exit
                },
                label = "logCategory",
                modifier = Modifier.fillMaxSize(),
            ) { idx ->
                Box(Modifier.fillMaxSize()) {
                val cat = if (idx == 0) null else categories[idx - 1]
                val list = remember(all, idx) {
                    if (cat == null) all else all.filter { it.category == cat }
                }
                val listState = rememberLazyListState()
                val revealed = AutoFollowScrollLazy(lazyState = listState, itemCount = list.size)
                val shown = remember(list, revealed) {
                    if (revealed >= list.size) list else list.take(revealed)
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize().overScrollVertical(),
                    state = listState,
                    contentPadding = PaddingValues(bottom = bottomLimit + 16.dp),
                ) {
                    if (list.isEmpty()) {
                        item {
                            MiuixText(
                                text = "${cat?.label ?: "全部日志"} 暂无日志",
                                fontSize = 13.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 24.dp, start = 28.dp),
                            )
                        }
                    }
                    items(shown.size, key = { "${idx}-log-${shown[it].id}" }) { i ->
                        LogEntryCard(
                            entry = shown[i],
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp),
                        )
                    }
                }
                LogScrollButtons(
                    listState = listState,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = bottomLimit + 16.dp),
                )
                }
            }
        }
        AnalyzeLogDialog(
            visible = analyzeDialog,
            entries = all,
            onDismissRequest = { analyzeDialog = false },
        )
        AppDialog(
            visible = saveDialog,
            title = "保存日志",
            summary = "将当前 ${all.size} 条日志保存为 .log 文件",
            onDismissRequest = { saveDialog = false },
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { saveDialog = false }, modifier = Modifier.weight(1f)) {
                    MiuixText("取消", fontSize = 14.sp)
                }
                Button(
                    onClick = {
                        saveDialog = false
                        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
                            .format(java.util.Date())
                        saveLauncher.launch("mangahost-" + stamp + ".log")
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) { MiuixText("选择位置保存", fontSize = 14.sp) }
            }
        }
    }
}

/** 日志分析弹窗。 */
@Composable
private fun AnalyzeLogDialog(
    visible: Boolean,
    entries: List<AppLog.Entry>,
    onDismissRequest: () -> Unit,
) {
    val report = remember(entries, visible) { LogAnalyzer.analyze(entries) }
    AppDialog(
        visible = visible,
        title = "日志分析",
        summary = "总数 ${report.total} · E ${report.errors} · W ${report.warns}",
        onDismissRequest = onDismissRequest,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            report.advice.forEach { line ->
                MiuixText(text = "· $line", fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurface)
            }
            if (report.findings.isNotEmpty()) {
                MiuixText("症状归类", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                report.findings.take(6).forEach { f ->
                    MiuixText(
                        text = "[" + f.count + "] " + f.title,
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                }
            }
            Button(onClick = onDismissRequest, modifier = Modifier.fillMaxWidth()) {
                MiuixText("关闭", fontSize = 14.sp)
            }
        }
    }
}
/** 正文超过该行数就折叠为预览 + 展开按钮（Praxis `COLLAPSE_LINES`）。 */
private const val COLLAPSE_LINES = 5

@Composable
private fun LogEntryCard(entry: AppLog.Entry, modifier: Modifier = Modifier) {
    val lines = remember(entry.message) { entry.message.split('\n') }
    val collapsible = lines.size > COLLAPSE_LINES
    val head = remember(lines) { lines.take(COLLAPSE_LINES).joinToString("\n") }
    val rest = remember(lines) { lines.drop(COLLAPSE_LINES).joinToString("\n") }
    var expanded by remember(entry.id) { mutableStateOf(false) }
    Card(modifier = modifier.fillMaxWidth(), colors = CardDefaults.defaultColors()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(levelColor(entry.level.firstOrNull() ?: 'I'))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    MiuixText(
                        text = entry.level,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    MiuixText(
                        text = entry.tag,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    MiuixText(
                        text = entry.time,
                        fontSize = 11.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                if (collapsible) {
                    FloatingActionButton(
                        onClick = { expanded = !expanded },
                        containerColor = Color.Transparent,
                        shadowElevation = 0.dp,
                        minWidth = 28.dp,
                        minHeight = 28.dp,
                    ) {
                        Icon(
                            imageVector = if (expanded) MiuixIcons.ExpandLess else MiuixIcons.ExpandMore,
                            contentDescription = if (expanded) "收起" else "展开",
                            modifier = Modifier.size(20.dp),
                            tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                        )
                    }
                }
            }
            if (entry.message.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                SelectionContainer {
                    Column {
                        MonoText(if (collapsible) head else entry.message)
                        if (collapsible) {
                            AnimatedVisibility(
                                visible = expanded,
                                enter = expandVertically() + fadeIn(),
                                exit = shrinkVertically() + fadeOut(),
                            ) {
                                MonoText(rest)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonoText(text: String) {
    MiuixText(
        text = text,
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        color = MiuixTheme.colorScheme.onSurface,
    )
}

/** 级别颜色（交通灯语义，Praxis 同款：唯一允许硬编码颜色处）。 */
private fun levelColor(level: Char): Color = when (level) {
    'E', 'F', 'A' -> Color(0xFFD32F2F)
    'W' -> Color(0xFFF57C00)
    'I' -> Color(0xFF388E3C)
    'D' -> Color(0xFF1976D2)
    else -> Color(0xFF9E9E9E)
}

/** 清空：二次确认（不弹窗，首点变「再点一次确认清空」，4s 自动解除）。 */
@Composable
private fun ClearLogsRow(onCleared: () -> Unit, allLabel: Boolean = false) {
    var armed by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.weight(1f))
        TextButton(
            text = if (armed) "再点一次确认清空" else if (allLabel) "清空全部日志" else "清空本分类日志",
            onClick = {
                if (!armed) {
                    armed = true
                    return@TextButton
                }
                armed = false
                onCleared()
            },
        )
    }
    if (armed) {
        LaunchedEffect(armed) {
            delay(4000)
            armed = false
        }
    }
}

/** 滚多远用瞬跳（Praxis / 老叟阈值 500）。 */
private const val LOG_SCROLL_ANIMATION_THRESHOLD = 500

@Composable
private fun LogScrollButtons(
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val showScrollToTop by remember { derivedStateOf { listState.canScrollBackward } }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.End,
    ) {
        AnimatedVisibility(
            visible = showScrollToTop,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            ScrollFab(
                up = true,
                onClick = {
                    scope.launch {
                        if (listState.firstVisibleItemIndex > LOG_SCROLL_ANIMATION_THRESHOLD) {
                            listState.scrollToItem(0)
                        } else {
                            listState.animateScrollToItem(0)
                        }
                    }
                },
            )
        }
        ScrollFab(
            up = false,
            onClick = {
                scope.launch {
                    val end = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                    if (end - listState.firstVisibleItemIndex > LOG_SCROLL_ANIMATION_THRESHOLD) {
                        listState.scrollToItem(end)
                    } else {
                        listState.animateScrollToItem(end)
                    }
                }
            },
        )
    }
}

@Composable
private fun ScrollFab(up: Boolean, onClick: () -> Unit) {
    FloatingActionButton(
        onClick = onClick,
        containerColor = MiuixTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 4.dp,
        minWidth = 40.dp,
        minHeight = 40.dp,
    ) {
        Icon(
            imageVector = if (up) MiuixIcons.ExpandLess else MiuixIcons.ExpandMore,
            contentDescription = if (up) "回到顶部" else "回到底部",
            modifier = Modifier.size(20.dp),
            tint = MiuixTheme.colorScheme.onSurface,
        )
    }
}
