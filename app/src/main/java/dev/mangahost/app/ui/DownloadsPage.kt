package dev.mangahost.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.mangahost.app.core.DownloadStore
import dev.mangahost.app.core.DownloadTask
import dev.mangahost.app.core.ImageCache
import dev.mangahost.app.core.MangaDownloader
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.window.WindowDialog
import top.yukonga.miuix.kmp.icon.extended.Ok

/**
 * 下载页：下载中（每本进度 + 暂停/重试）+ 已下载 2 列瀑布流。
 *
 * 长按已下载卡片→多选态（勾选标记 AnimatedVisibility 缩放）；底部浮层上滑进入：
 * 删除 / 批量上传手表 / 取消多选；退出时全部反向。删除 WindowDialog 确认后
 * `animateItem()` 收拢；下载中的不可删。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DownloadsPage(
    onBack: () -> Unit,
    onUploadToWatch: (List<String>) -> Unit,
    onOpenDetail: (DownloadTask) -> Unit = {},
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tasks by remember { mutableStateOf(DownloadStore.tasks()) }
    var selecting by remember { mutableStateOf(false) }
    val selected = remember { mutableStateOf(setOf<String>()) }
    var pendingDelete by remember { mutableStateOf<DownloadTask?>(null) }

    // 600ms 轮询（进度/状态由 MangaDownloader 写库）
    LaunchedEffect(Unit) {
        while (true) {
            delay(600)
            tasks = DownloadStore.tasks()
        }
    }

    val active = tasks.filter { it.state == DownloadTask.State.RUNNING || it.state == DownloadTask.State.QUEUED || it.state == DownloadTask.State.PAUSED }
    val finished = tasks.filter { it.state == DownloadTask.State.DONE || it.state == DownloadTask.State.PARTIAL || it.state == DownloadTask.State.FAILED }

    AppScaffold(
        title = if (selecting) "已选 ${selected.value.size} 项" else "下载",
        onBack = { if (selecting) { selecting = false; selected.value = emptySet() } else onBack() },
        topBarActions = {
            if (selecting) {
                TextButton(text = "取消多选", onClick = { selecting = false; selected.value = emptySet() })
            }
        },
    ) { _ ->
        val topInset = LocalTopBarInset.current
        val bottomLimit = LocalScrollBottomLimit.current
        Box(Modifier.fillMaxSize()) {
            LazyVerticalStaggeredGrid(
                columns = StaggeredGridCells.Fixed(2),
                modifier = Modifier.fillMaxSize().overScrollVertical(),
                contentPadding = PaddingValues(
                    start = 12.dp, end = 12.dp,
                    top = topInset + 8.dp,
                    bottom = bottomLimit + (if (selecting) 96.dp else 24.dp),
                ),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalItemSpacing = 10.dp,
            ) {
                // 下载中
                if (active.isNotEmpty()) {
                    item(span = androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan.FullLine) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            MiuixText("下载中 (${active.size})", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            active.forEach { t ->
                                val key = t.sourceKey + "|" + t.comicId
                                val isSel = key in selected.value
                                ActiveRow(
                                    t = t,
                                    selecting = selecting,
                                    selected = isSel,
                                    onClick = {
                                        if (selecting) {
                                            selected.value = if (isSel) selected.value - key else selected.value + key
                                        }
                                    },
                                    onLongClick = {
                                        if (!selecting) selecting = true
                                        selected.value = selected.value + key
                                    },
                                    onPause = {
                                        if (t.state == DownloadTask.State.PAUSED) {
                                            scope.launch {
                                                val base = (dev.mangahost.app.core.HostOrchestrator.state as? dev.mangahost.app.core.HostOrchestrator.State.Ready)?.localUrl ?: ""
                                                val src = dev.mangahost.app.core.MangaSourceLoader.load(base)?.firstOrNull { it.key == t.sourceKey }
                                                if (src != null) MangaDownloader.enqueue(ctx, src, t.comicId, t.name, t.coverUrl)
                                            }
                                        } else MangaDownloader.pause(t.comicId, t.sourceKey)
                                        tasks = DownloadStore.tasks()
                                    },
                                )
                            }
                        }
                    }
                }
                // 已下载
                if (finished.isNotEmpty()) {
                    item(span = androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan.FullLine) {
                        MiuixText("已下载 (${finished.size})", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                    items(finished, key = { it.sourceKey + "|" + it.comicId }) { t ->
                        val isSel = (t.sourceKey + "|" + t.comicId) in selected.value
                        FinishedCard(
                            task = t,
                            selecting = selecting,
                            selected = isSel,
                            onClick = {
                                if (selecting) {
                                    val id = t.sourceKey + "|" + t.comicId
                                    selected.value = if (isSel) selected.value - id else selected.value + id
                                } else {
                                    onOpenDetail(t)
                                }
                            },
                            onLongClick = {
                                if (!selecting) { selecting = true }
                                val id = t.sourceKey + "|" + t.comicId
                                selected.value = selected.value + id
                            },
                        )
                    }
                }
                if (active.isEmpty() && finished.isEmpty()) {
                    item(span = androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan.FullLine) {
                        Box(Modifier.fillMaxWidth().padding(top = 80.dp), contentAlignment = Alignment.Center) {
                            Card(colors = CardDefaults.defaultColors()) {
                                Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    MiuixText("还没有下载任何漫画", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    MiuixText("去漫画页找一本，点下载吧", fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                                }
                            }
                        }
                    }
                }
            }

            // 底部浮层（上滑进入/下滑退出）
            androidx.compose.animation.AnimatedVisibility(
                visible = selecting,
                enter = slideInVertically(tween(220)) { it / 3 } + fadeIn(tween(220)),
                exit = slideOutVertically(tween(180)) { it / 3 } + fadeOut(tween(160)),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomLimit + 8.dp, start = 12.dp, end = 12.dp),
            ) {
                Card(colors = CardDefaults.defaultColors()) {
                    Row(
                        Modifier.fillMaxWidth().padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(onClick = {
                            // 删除确认（只对可删项）
                            val first = tasks.firstOrNull { (it.sourceKey + "|" + it.comicId) in selected.value }
                            pendingDelete = first
                        }, modifier = Modifier.weight(1f)) {
                            MiuixText("删除", fontSize = 13.sp)
                        }
                        Button(
                            onClick = {
                                val ids = selected.value.mapNotNull { key -> finished.firstOrNull { (it.sourceKey + "|" + it.comicId) == key } }
                                    .map { it.comicId }
                                onUploadToWatch(ids)
                                selecting = false; selected.value = emptySet()
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColorsPrimary(),
                        ) { MiuixText("批量上传手表", fontSize = 13.sp) }
                        Button(onClick = { selecting = false; selected.value = emptySet() }, modifier = Modifier.weight(1f)) {
                            MiuixText("取消多选", fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }

    AppDialog(
        visible = pendingDelete != null,
        title = "删除下载",
        summary = "确定删除「${pendingDelete?.name ?: ""}」的本地文件与记录？",
        onDismissRequest = { pendingDelete = null },
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { pendingDelete = null }, modifier = Modifier.weight(1f)) {
                MiuixText("取消", fontSize = 14.sp)
            }
            Button(
                onClick = {
                    val keys = selected.value
                    tasks.filter { (it.sourceKey + "|" + it.comicId) in keys }.forEach { task ->
                        // 下载中的任务先取消，避免协程继续写盘
                        if (task.state == DownloadTask.State.RUNNING || task.state == DownloadTask.State.QUEUED || task.state == DownloadTask.State.PAUSED) {
                            MangaDownloader.pause(task.comicId, task.sourceKey)
                        }
                        DownloadStore.comicDir(ctx, task.sourceKey, task.comicId).deleteRecursively()
                        DownloadStore.remove(task.comicId, task.sourceKey)
                    }
                    pendingDelete = null
                    selected.value = emptySet()
                    selecting = false
                    tasks = DownloadStore.tasks()
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    color = MiuixTheme.colorScheme.error,
                    contentColor = MiuixTheme.colorScheme.onError,
                ),
            ) { MiuixText("删除", fontSize = 14.sp) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActiveRow(
    t: DownloadTask,
    selecting: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit = {},
    onLongClick: () -> Unit = {},
    onPause: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        colors = CardDefaults.defaultColors(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selecting) {
                    Box(
                        Modifier.padding(end = 8.dp).size(20.dp).clip(RoundedCornerShape(10.dp))
                            .background(if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) {
                            Icon(MiuixIcons.Ok, contentDescription = "已选", tint = MiuixTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
                        }
                    }
                }
                MiuixText(t.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = onPause) {
                    Icon(
                        imageVector = when (t.state) {
                            DownloadTask.State.PAUSED, DownloadTask.State.FAILED, DownloadTask.State.PARTIAL -> MiuixIcons.Refresh
                            else -> MiuixIcons.Download
                        },
                        contentDescription = "暂停/继续",
                    )
                }
            }
            // 进度条以「页」为单位（totalPages 在阶段一先汇总，开场即知分母）
            val frac = if (t.totalPages > 0) t.donePages.toFloat() / t.totalPages else 0f
            val pct = (frac * 100).toInt().coerceIn(0, 100)
            LinearWavyProgressIndicator(
                progress = { frac.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            MiuixText(
                text = "${t.state.label} · ${t.donePages}/${t.totalPages} 页 · $pct%" +
                    if (t.speedKbps > 0) " · ${t.speedKbps} KB/s" else "",
                fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FinishedCard(
    task: DownloadTask, selecting: Boolean, selected: Boolean,
    onClick: () -> Unit, onLongClick: () -> Unit,
) {
    val ctx = LocalContext.current
    var cardRect by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { c -> cardRect = c.boundsInWindow() }
            .combinedClickable(
                onClick = {
                    cardRect?.let { CardAnchor.set(it) }
                    onClick()
                },
                onLongClick = onLongClick,
            ),
        colors = CardDefaults.defaultColors(),
    ) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(0.75f)) {
                val cover = DownloadStore.localCover(ctx, task.sourceKey, task.comicId)
                val local = cover.isFile && cover.length() > 0L
                AsyncImage(
                    model = ImageCache.request(ctx, if (local) cover else task.coverUrl),
                    contentDescription = task.name,
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    onError = { e ->
                        dev.mangahost.app.core.AppLog.w("ImageCache", "封面加载失败(${task.comicId}): ${e.result.throwable?.message}")
                    },
                )
                // 选中标记（缩放进入/退出）
                androidx.compose.animation.AnimatedVisibility(
                    visible = selected,
                    enter = scaleIn(tween(160)) + fadeIn(tween(160)),
                    exit = scaleOut(tween(120)) + fadeOut(tween(120)),
                    modifier = Modifier.align(Alignment.TopStart),
                ) {
                    Box(Modifier.padding(6.dp).size(22.dp).clip(RoundedCornerShape(11.dp)).background(MiuixTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                        Icon(MiuixIcons.Ok, contentDescription = "已选", tint = MiuixTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
                    }
                }
            }
            MiuixText(
                text = task.name,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}


