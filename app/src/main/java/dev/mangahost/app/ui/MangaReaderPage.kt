package dev.mangahost.app.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.mangahost.app.core.DownloadStore
import dev.mangahost.app.core.HostOrchestrator
import dev.mangahost.app.core.MangaRepository
import dev.mangahost.app.core.MangaStore
import dev.mangahost.app.core.MangaSource
import dev.mangahost.app.core.MangaSourceLoader
import kotlinx.coroutines.flow.distinctUntilChanged
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Send
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 阅读页：垂直拼接的图（无翻页 / 无间隙 / 懒加载 / 上下预取）。
 *
 * - 顶栏：`AppScaffold`（渐变模糊；内容从玻璃下穿过），左 `Back`、右 `Send`（无文字）。
 * - 内容：`LazyColumn(spacedBy(0.dp))`、`contentPadding top = 0`、`overScrollVertical()`。
 * - 图片：本地已下载优先；否则 Coil `AsyncImage`（crossfade）；`aspectRatio` 预估值占位，
 *   成功时回填真实比例；加载中 shimmer；失败居中 `IconButton(Refresh)` 重试。
 * - 预取：可见项 ±2 → `memoryCachePolicy(DISABLED)` 只落盘。
 */
@Composable
fun MangaReaderPage(
    comicId: String,
    sourceKey: String,
    chapter: Int,
    title: String,
    onBack: () -> Unit,
    onSendToWatch: () -> Unit,
) {
    val ctx = LocalContext.current
    var urls by remember { mutableStateOf<List<String>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableStateOf(0) }
    val ratios = remember { mutableStateMapOf<Int, Float>() }
    val listState = rememberLazyListState()

    // 章节图：**本地已下载优先**（离线也能看），没下载才去问源。
    //
    // 旧逻辑是「先找源 → 找不到源直接 error 返回」，于是下载到本地的漫画
    // 在没网 / 没起源时根本打不开（用户：下载到本地的漫画要联网和有源才能看）。
    LaunchedEffect(comicId, sourceKey, chapter, reloadKey) {
        error = null
        // 一进阅读页就记住进度，详情页「继续阅读」据此跳回这里
        MangaStore.setReadProgress(sourceKey, comicId, chapter)

        // ① 本地有页 → 直接用本地（urls 留空串，ReaderPageImage 会拿 localPage 文件）
        val localCount = DownloadStore.localPageCount(ctx, sourceKey, comicId, chapter)
        if (localCount > 0) {
            urls = List(localCount) { "" }
            error = null
            return@LaunchedEffect
        }

        // ② 本地没有 → 才需要源
        val base = (HostOrchestrator.state as? HostOrchestrator.State.Ready)?.localUrl
        val list = if (base != null) MangaSourceLoader.load(base) else null
        val src = list?.firstOrNull { it.key == sourceKey }
        if (src == null) {
            error = "这一话没有下载到本地，且当前没有运行中的源（$sourceKey）"
            return@LaunchedEffect
        }
        var r = MangaRepository.chapterImages(src, comicId, chapter)
        // 只在「网络类失败」时重试一次；HTTP 404 是源明确说「没这章」，
        // 重试只会让同一请求在日志里刷 4~6 遍（本次日志实录）。
        val msg = r.exceptionOrNull()?.message ?: ""
        if (r.isFailure && !msg.contains("HTTP 404") && !msg.contains("HTTP 400")) {
            r = MangaRepository.chapterImages(src, comicId, chapter)
        }
        r.fold(
            onSuccess = { ci -> urls = ci.urls; error = null },
            onFailure = { e -> error = e.message ?: "拉取章节图失败" },
        )
    }

    AppScaffold(
        title = if (title.isBlank()) "第 $chapter 话" else title,
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onSendToWatch) {
                Icon(
                    imageVector = MiuixIcons.Send,
                    contentDescription = "发送到手表",
                    tint = MiuixTheme.colorScheme.onSurface,
                )
            }
        },
    ) { _ ->
        val bottomLimit = LocalScrollBottomLimit.current
        val topInset = LocalTopBarInset.current
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                error != null && urls.isEmpty() -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        MiuixText(error ?: "", color = MiuixTheme.colorScheme.error)
                        IconButton(onClick = { reloadKey++ }) {
                            Icon(MiuixIcons.Refresh, contentDescription = "重试")
                        }
                    }
                }
                urls.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    MiuixText(
                        "加载章节…",
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().overScrollVertical(),
                        contentPadding = PaddingValues(top = topInset, bottom = bottomLimit + 16.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp),
                    ) {
                        items(count = urls.size, key = { idx -> "$chapter-$idx" }) { idx ->
                            val local = DownloadStore.localPage(ctx, sourceKey, comicId, chapter, idx)
                            val model: Any = local ?: urls.getOrElse(idx) { "" }
                            val ratio = ratios[idx] ?: 1.45f
                            ReaderPageImage(
                                index = idx,
                                model = model,
                                ratio = ratio,
                                onRatio = { w, h ->
                                    if (w > 0 && h > 0) ratios[idx] = h.toFloat() / w.toFloat()
                                },
                                onRetry = { ratios.remove(idx) },
                            )
                        }
                    }

                    // 上下预取 ±2：只落盘、不占内存
                    LaunchedEffect(listState, urls, chapter) {
                        val loader = SingletonImageLoader.get(ctx)
                        snapshotFlow {
                            listState.layoutInfo.visibleItemsInfo.map { it.index }.toSet()
                        }.distinctUntilChanged().collect { visible ->
                            if (visible.isEmpty()) return@collect
                            val min = (visible.min() - 2).coerceAtLeast(0)
                            val max = (visible.max() + 2).coerceAtMost(urls.lastIndex)
                            for (i in min..max) {
                                if (i in visible) continue
                                if (DownloadStore.localPage(ctx, sourceKey, comicId, chapter, i) != null) continue
                                val u = urls.getOrNull(i) ?: continue
                                if (u.isBlank()) continue
                                val req = ImageRequest.Builder(ctx)
                                    .data(u)
                                    .memoryCachePolicy(CachePolicy.DISABLED)
                                    .build()
                                loader.enqueue(req)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderPageImage(
    index: Int,
    model: Any,
    ratio: Float,
    onRatio: (Int, Int) -> Unit,
    onRetry: () -> Unit,
) {
    val ctx = LocalContext.current
    // 状态由 Coil 的 painter state 驱动：Loading 画 shimmer，Error 画重试按钮，
    // 不再用分散的回调布尔值（回调 %s/漏发时动画会凭空消失）。
    var attempt by remember { mutableStateOf(0) }
    var autoRetries by remember { mutableStateOf(0) }
    val shimmer = rememberInfiniteTransition(label = "readerShimmer")
    val alpha by shimmer.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "readerShimmerAlpha",
    )
    // 新请求实例（attempt 变化 → 重试）；统一 crossfade
    val req = remember(model, attempt) {
        ImageRequest.Builder(ctx)
            .data(model)
            .crossfade(true)
            .build()
    }
    var state by remember(model, attempt) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f / ratio),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = req,
            contentDescription = "第 ${index + 1} 页",
            contentScale = ContentScale.FillWidth,
            modifier = Modifier.fillMaxSize(),
            onState = { st ->
                state = st
                when (st) {
                    is AsyncImagePainter.State.Success -> {
                        autoRetries = 0
                        onRatio(st.result.image.width, st.result.image.height)
                    }
                    is AsyncImagePainter.State.Error -> {
                        // 503（本地源限流）自动重试 2 次，仍失败才让用户手动点
                        if (autoRetries < 2) {
                            autoRetries++
                            attempt++
                        }
                    }
                    else -> Unit
                }
            },
        )
        when (state) {
            is AsyncImagePainter.State.Error -> {
                IconButton(onClick = {
                    autoRetries = 0
                    attempt++
                    onRetry()
                }) {
                    Icon(
                        imageVector = MiuixIcons.Refresh,
                        contentDescription = "重试",
                        tint = MiuixTheme.colorScheme.error,
                    )
                }
            }
            is AsyncImagePainter.State.Success -> Unit
            // Loading / Empty：shimmer 占满整块，直到真正出图
            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f + 0.10f * alpha),
                        ),
                )
            }
        }
    }
}
