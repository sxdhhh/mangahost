package dev.mangahost.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.mangahost.app.core.ComicDetail
import dev.mangahost.app.core.DownloadTask
import dev.mangahost.app.core.MangaDownloader
import dev.mangahost.app.core.MangaRepository
import dev.mangahost.app.core.MangaSource
import dev.mangahost.app.core.MangaStore
import dev.mangahost.app.core.DownloadStore
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import dev.mangahost.app.core.HostOrchestrator
import dev.mangahost.app.core.ImageCache
import dev.mangahost.app.core.MangaSourceLoader
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.UploadCloud
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.togetherWith

/**
 * 漫画详情页。
 *
 * 顶栏：AppScaffold（渐变模糊，低版本自动降级）。
 * 封面：`sharedBounds("cover-$comicId")` 与列表卡片共享（双向）。
 * 三按钮：继续阅读（primary）/ 下载（AnimatedContent 显示状态）/ 上传手表。
 * 章节：行尾 `IconButton(Download)` 单话下载；章节名懒取（点开/下载该章时取）。
 */
@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalLayoutApi::class)
@Composable
fun MangaDetailPage(
    comicId: String,
    sourceKey: String,
    title: String,
    coverUrl: String,
    onBack: () -> Unit,
    onRead: (chapter: Int, chapterTitle: String) -> Unit,
    onUploadToWatch: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf<MangaSource?>(null) }
    var detail by remember { mutableStateOf<ComicDetail?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var task by remember { mutableStateOf<DownloadTask?>(null) }
    var chapterTitles by remember { mutableStateOf<Map<Int, String>>(emptyMap()) }

    // 详情：**本地已下载优先**（离线也能看），没下载才去问源。
    //
    // 旧逻辑是「先找源 → 找不到源直接 error 返回」，于是下载到本地的漫画
    // 在没网 / 没起源时连详情页都打不开。
    LaunchedEffect(sourceKey) {
        task = DownloadStore.find(comicId, sourceKey)
        // ① 本地 meta.json 能还原详情 → 先用它（离线可用）
        val local = DownloadStore.localDetail(ctx, sourceKey, comicId)
        if (local != null) {
            detail = local
            if (local.chapterTitles.isNotEmpty()) chapterTitles = local.chapterTitles
        }
        // ② 有源时再拉一次最新详情（成功则覆盖本地；失败保留本地）
        val base = (HostOrchestrator.state as? HostOrchestrator.State.Ready)?.localUrl
        val list = if (base != null) MangaSourceLoader.load(base) else null
        source = list?.firstOrNull { it.key == sourceKey }
        val src = source
        if (src == null) {
            if (local == null) error = "找不到源：$sourceKey"
            return@LaunchedEffect
        }
        val r = MangaRepository.detail(src, comicId)
        r.fold(
            onSuccess = {
                detail = it
                // 源在 detail 里带了完整章节目录，直接用真实章节名铺满列表（不再等点击才懒取）
                if (it.chapterTitles.isNotEmpty()) chapterTitles = it.chapterTitles
            },
            onFailure = { if (local == null) error = it.message ?: "拉取详情失败" },
        )
    }

    // 任务状态轮询（下载进行中时刷新）
    LaunchedEffect(comicId, sourceKey, task?.state) {
        val t = task
        if (t != null && t.state == DownloadTask.State.RUNNING) {
            while (true) {
                kotlinx.coroutines.delay(600)
                val nt = DownloadStore.find(comicId, sourceKey) ?: break
                task = nt
                if (nt.state != DownloadTask.State.RUNNING) break
            }
        }
    }

    AppScaffold(
        title = title.ifBlank { detail?.name ?: "详情" },
        onBack = onBack,
        // 容器底色交给 CoverContainerBackground（从卡片矩形长成全屏的圆角矩形），
        // 这里必须是透明，否则「页面容器从卡片形态过渡到详情页形态」这一步就被纯色盖掉了。
        containerColor = Color.Transparent,
        // 顶栏（返回键 + 标题）跟着内容一起淡入，避免容器还在卡片形态时顶栏就蹦出来
        topBarAlpha = { CoverTransition.pageAlpha(CoverTransition.progress) },
    ) { _ ->
        val topInset = LocalTopBarInset.current
        val bottomLimit = LocalScrollBottomLimit.current
        Box(Modifier.fillMaxSize()) {
        // 容器背景：卡片矩形 → 全屏（绘制期读进度，零重组）
        CoverContainerBackground()
        // 详情页内容整体淡入（p 0.52→0.86），避免容器还没长开就露出内容
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = CoverTransition.pageAlpha(CoverTransition.progress)
                },
        ) {
        // 阶段 E/F：真实数据未到 → 骨架屏；到了 → 真实内容（同一 LazyColumn 结构，不跳动）
        if (detail == null && error == null) {
            MangaDetailSkeleton(topInset, bottomLimit)
        } else {
        WithSharedScope {
            val sts = this
            LazyColumn(
                modifier = Modifier.fillMaxSize().overScrollVertical(),
                contentPadding = PaddingValues(top = topInset + 8.dp, bottom = 24.dp + bottomLimit),
            ) {
                item(key = "header") {
                    // 封面 + 右栏
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(CoverTransition.DETAIL_COVER_WIDTH_DP.dp)
                                .aspectRatio(CoverTransition.COVER_ASPECT)
                                .onGloballyPositioned { c ->
                                    // 共享封面动画的终点：详情页封面的窗口矩形
                                    CoverTransition.reportTarget(c.boundsInWindow())
                                }
                                .clip(RoundedCornerShape(CoverTransition.DETAIL_COVER_CORNER_DP.dp)),
                        ) {
                            val localCover = DownloadStore.localCoverOrNull(ctx, sourceKey, comicId)
                            if (localCover != null || coverUrl.isNotEmpty()) {
                                AsyncImage(
                                    model = localCover ?: ImageCache.request(ctx, coverUrl),
                                    contentDescription = title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        // 与覆盖层交叉：p<0.88 时隐藏（由 SharedCoverLayer 显示），
                                        // p→1 时淡入，之后滚动不再有固定层遮挡
                                        .graphicsLayer {
                                            alpha = CoverTransition.coverHandoff(CoverTransition.progress)
                                        },
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            MiuixText(
                                text = detail?.name ?: title,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = MiuixTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val d = detail
                            if (d != null && d.tags.isNotEmpty()) {
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    d.tags.take(8).forEach { tag ->
                                        MiuixText(
                                            text = tag,
                                            fontSize = 11.sp,
                                            color = MiuixTheme.colorScheme.primary,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(MiuixTheme.colorScheme.surfaceContainer)
                                                .padding(horizontal = 6.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                            }
                            if (d != null) {
                                MiuixText(
                                    text = "ID ${d.comicId}  ·  页数 ${d.pageCount}  ·  章节 ${d.totalChapters}",
                                    fontSize = 12.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                            if (error != null) {
                                MiuixText(error!!, fontSize = 12.sp, color = MiuixTheme.colorScheme.error)
                            }
                        }
                    }
                }

                // 三按钮：继续阅读 / 下载 / 上传手表
                item(key = "actions") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                detail?.let { d ->
                                    if (d.totalChapters > 0) {
                                        // 有进度就接着上次读，没进度从第 1 话开始。
                                        val saved = MangaStore.readProgress(sourceKey, comicId)
                                            .coerceIn(1, d.totalChapters)
                                        var target = if (saved > 0) saved else 1
                                        // 离线兜底：目标话没下载、但别的已下载 → 跳到已下载的那一话
                                        if (DownloadStore.localPageCount(ctx, sourceKey, comicId, target) <= 0) {
                                            val localCh = DownloadStore.localChapters(ctx, sourceKey, comicId)
                                            if (localCh.isNotEmpty()) target = localCh.first()
                                        }
                                        onRead(target, chapterTitles[target] ?: "")
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColorsPrimary(),
                        ) { MiuixText("继续阅读", fontSize = 13.sp) }

                        // 下载按钮：AnimatedContent 状态
                        Button(
                            onClick = {
                                val src = source
                                val d = detail
                                val t = task
                                if (src != null) {
                                    if (t != null && (t.state == DownloadTask.State.RUNNING || t.state == DownloadTask.State.QUEUED)) {
                                        MangaDownloader.pause(comicId, sourceKey)
                                    } else {
                                        MangaDownloader.enqueue(
                                            ctx, src, comicId,
                                            name = d?.name ?: title,
                                            coverUrl = coverUrl.ifEmpty { d?.coverUrl ?: "" },
                                        )
                                    }
                                    task = DownloadStore.find(comicId, sourceKey)
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            val t = task
                            val label = when (t?.state) {
                                DownloadTask.State.RUNNING -> "停止 ${t.doneChapters}/${t.totalChapters}"
                                DownloadTask.State.QUEUED -> "排队中"
                                DownloadTask.State.DONE -> "已下载"
                                DownloadTask.State.PARTIAL -> "部分完成"
                                DownloadTask.State.FAILED -> "重试"
                                DownloadTask.State.PAUSED -> "继续"
                                null -> "下载"
                            }
                            AnimatedContent(targetState = label, label = "downloadBtn") { txt ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = when (t?.state) {
                                            DownloadTask.State.DONE -> MiuixIcons.Ok
                                            DownloadTask.State.FAILED, DownloadTask.State.PARTIAL -> MiuixIcons.Refresh
                                            else -> MiuixIcons.Download
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    MiuixText(txt, fontSize = 12.sp, maxLines = 1)
                                }
                            }
                        }

                        Button(
                            onClick = onUploadToWatch,
                            modifier = Modifier.weight(1f),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = MiuixIcons.UploadCloud,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                MiuixText("上传手表", fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }
                }

                // 下载进度
                val t = task
                if (t != null && (t.state == DownloadTask.State.RUNNING || t.state == DownloadTask.State.QUEUED)) {
                    item(key = "progress") {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 10.dp)) {
                            LinearWavyProgressIndicator(
                                progress = { if (t.totalPages > 0) t.donePages.toFloat() / t.totalPages else 0f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            MiuixText(
                                text = "${t.doneChapters}/${t.totalChapters} 话 · ${t.donePages}/${t.totalPages} 页",
                                fontSize = 11.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }

                // 章节列表
                val d = detail
                if (d != null) {
                    item(key = "chaptersTitle") {
                        MiuixText(
                            text = "章节 (${d.totalChapters})",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                    }
                    if (d.totalChapters <= 0) {
                        item(key = "noChapters") {
                            MiuixText(
                                text = "该漫画在源端还没有章节（上游返回空章节列表）",
                                fontSize = 13.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            )
                        }
                    }
                    items((1..d.totalChapters).toList(), key = { it }) { ch ->
                        ChapterRow(
                            chapter = ch,
                            title = chapterTitles[ch],
                            downloaded = DownloadStore.localPageCount(ctx, sourceKey, comicId, ch) > 0,
                            onClick = {
                                val t2 = chapterTitles[ch]
                                // 本地已下载 → 直接进阅读页（不需要源，离线也能看）
                                if (DownloadStore.localPageCount(ctx, sourceKey, comicId, ch) > 0) {
                                    onRead(ch, t2 ?: "第 $ch 话")
                                } else if (t2 != null) {
                                    onRead(ch, t2)
                                } else {
                                    val src = source
                                    if (src != null) {
                                        scope.launch {
                                            val r = MangaRepository.chapterImages(src, comicId, ch)
                                            r.onSuccess { ci ->
                                                chapterTitles = chapterTitles + (ch to ci.title)
                                                onRead(ch, ci.title)
                                            }
                                        }
                                    }
                                }
                            },
                            onDownload = {
                                val src = source
                                if (src != null) {
                                    if (d.totalChapters == 1) {
                                        MangaDownloader.enqueue(ctx, src, comicId, d.name, coverUrl.ifEmpty { d.coverUrl })
                                    } else {
                                        MangaDownloader.enqueueChapters(ctx, src, comicId, d.name, coverUrl.ifEmpty { d.coverUrl }, listOf(ch))
                                    }
                                    task = DownloadStore.find(comicId, sourceKey)
                                }
                            },
                        )
                    }
                }
            }
        }
        }
        }
        }
    }
}

@Composable
private fun ChapterRow(
    chapter: Int,
    title: String?,
    downloaded: Boolean,
    onClick: () -> Unit,
    onDownload: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.defaultColors(),
        // 原来只把 onClick 收进来却没绑到 Card 上，整行只有右边的下载按钮能点，
        // 用户点章节名毫无反应（截图反馈：章节只能下载，不能点进去看）。
        onClick = onClick,
        pressFeedbackType = PressFeedbackType.Sink,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                MiuixText(
                    text = "第 $chapter 话" + (title?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (downloaded) {
                    MiuixText(
                        text = "已下载",
                        fontSize = 11.sp,
                        color = MiuixTheme.colorScheme.primary,
                    )
                }
            }
            IconButton(onClick = onDownload) {
                Icon(
                    imageVector = if (downloaded) MiuixIcons.Ok else MiuixIcons.Download,
                    contentDescription = "下载本章",
                    tint = MiuixTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
