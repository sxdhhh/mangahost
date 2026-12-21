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
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.mangahost.app.core.DownloadStore
import dev.mangahost.app.core.HostOrchestrator
import dev.mangahost.app.core.MangaRepository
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

    // 拉源（本地）+ 章节图 URL；失败重取一次（token 过期 404）
    LaunchedEffect(comicId, sourceKey, chapter, reloadKey) {
        error = null
        val base = (HostOrchestrator.state as? HostOrchestrator.State.Ready)?.localUrl
        val list = if (base != null) MangaSourceLoader.load(base) else null
        val src = list?.firstOrNull { it.key == sourceKey }
        if (src == null) { error = "找不到源：$sourceKey"; return@LaunchedEffect }
        var r = MangaRepository.chapterImages(src, comicId, chapter)
        if (r.isFailure) r = MangaRepository.chapterImages(src, comicId, chapter)
        r.fold(
            onSuccess = { ci -> urls = ci.urls; error = null },
            onFailure = { error = it.message ?: "拉取章节图失败" },
        )
    }

    AppScaffold(
        title = if (title.isBlank()) "第 $chapter 话" else title,
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onSendToWatch) {
                Icon(
                    imageVector = MiuixIcons.Extended.Send,
                    contentDescription = "发送到手表",
                    tint = MiuixTheme.colorScheme.onSurface,
                )
            }
        },
    ) { _ ->
        val bottomLimit = LocalScrollBottomLimit.current
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                error != null && urls.isEmpty() -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        MiuixText(error ?: "", color = MiuixTheme.colorScheme.error)
                        IconButton(onClick = { reloadKey++ }) {
                            Icon(MiuixIcons.Extended.Refresh, contentDescription = "重试")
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
                        contentPadding = PaddingValues(top = 0.dp, bottom = bottomLimit + 16.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp),
                    ) {
                        items(count = urls.size, key = { idx -> "$chapter-$idx" }) { idx ->
                            val local = DownloadStore.localPage(ctx, sourceKey, comicId, chapter, idx)
                            val model: Any = local ?: urls[idx]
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
                                val req = ImageRequest.Builder(ctx)
                                    .data(urls[i])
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
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var attempt by remember { mutableStateOf(0) }

    val shimmer = rememberInfiniteTransition(label = "readerShimmer")
    val alpha by shimmer.animateFloat(
        initialValue = 0.3f,
        targetValue = 0.7f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "readerShimmerAlpha",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f / ratio),
        contentAlignment = Alignment.Center,
    ) {
        if (failed) {
            IconButton(onClick = {
                failed = false
                loading = true
                attempt++
                onRetry()
            }) {
                Icon(
                    imageVector = MiuixIcons.Extended.Refresh,
                    contentDescription = "重试",
                    tint = MiuixTheme.colorScheme.error,
                )
            }
        } else {
            // 新请求实例（attempt 变化 → 重试）；统一 crossfade
            val req = remember(model, attempt) {
                ImageRequest.Builder(ctx)
                    .data(model)
                    .crossfade(true)
                    .build()
            }
            AsyncImage(
                model = req,
                contentDescription = "第 ${index + 1} 页",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxSize(),
                onLoading = { loading = true },
                onSuccess = { state ->
                    loading = false
                    onRatio(state.result.image.width, state.result.image.height)
                },
                onError = { failed = true; loading = false },
            )
            // 加载中 shimmer（成功/失败后不画）
            if (loading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MiuixTheme.colorScheme.surfaceContainer.copy(alpha = 0.35f + 0.35f * alpha)),
                )
            }
        }
    }
}
