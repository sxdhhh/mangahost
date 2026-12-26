package dev.mangahost.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.mangahost.app.core.ComicItem
import dev.mangahost.app.core.DeployedSources
import dev.mangahost.app.core.HostOrchestrator
import dev.mangahost.app.core.ImageCache
import dev.mangahost.app.core.MangaRepository
import dev.mangahost.app.core.MangaSource
import dev.mangahost.app.core.MangaSourceLoader
import dev.mangahost.app.core.MangaStore
import kotlinx.coroutines.flow.distinctUntilChanged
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
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.ExpandMore
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Search
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.window.WindowDialog
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateContentSize

// ───────────────────────── 状态机 ─────────────────────────
/** 漫画页三态 + Ready 的两阶段。 */
sealed interface MangaUiState {
    /** 没有任何运行中的源。 */
    data object NoSource : MangaUiState
    /** 正在读取 /config。 */
    data class Bootstrapping(val baseUrl: String) : MangaUiState
    /** 源已就绪。 */
    data class Ready(
        val baseUrl: String,
        val sources: List<MangaSource>,
        val currentKey: String,
        val phase: Phase = Phase.Search,
        val query: String = "",
        val history: List<String> = emptyList(),
        val results: List<ComicItem> = emptyList(),
        val loading: Boolean = false,
        val loadingMore: Boolean = false,
        val hasMore: Boolean = false,
        val nextPage: Int = 1,
        val error: String? = null,
    ) : MangaUiState {
        val current: MangaSource? get() = sources.firstOrNull { it.key == currentKey } ?: sources.firstOrNull()
    }
    enum class Phase { Search, Results }
}

/**
 * 漫画 Tab：搜索首页 + 结果瀑布流。
 *
 * 两个阶段共用一份 [MangaUiState.Ready]，界面用 [SharedTransitionLayout] +
 * `sharedBounds("search-box")` 做「搜索框从居中移到顶部」的共享元素转场
 * （320ms / FastOutSlowInEasing，返回反向）。
 *
 * 顶栏是 `AppScaffold` 的渐变模糊（低版本自动降级），本页不写版本判断。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MangaScreen(
    modifier: Modifier = Modifier,
    onGoHome: () -> Unit = {},
    onOpenDetail: (ComicItem, String) -> Unit = { _, _ -> },
) {
    var state by remember { mutableStateOf<MangaUiState>(MangaUiState.NoSource) }
    val scope = rememberCoroutineScope()

    // ① 观察 HostOrchestrator.state：Ready 且 baseUrl 变化 → (重)拉 /config
    LaunchedEffect(Unit) {
        snapshotFlow {
            (HostOrchestrator.state as? HostOrchestrator.State.Ready)?.localUrl
        }
            .distinctUntilChanged()
            .collect { url ->
                if (url == null) {
                    state = MangaUiState.NoSource
                    return@collect
                }
                state = MangaUiState.Bootstrapping(url)
                // 聚合器的 /config 在子源没起完时是「等」或 503；这里再加一层重试：
                // 只要 Ready 了就一直试到有源为止（最多 ~60s），避免把「还在启动」
                // 误判成「还没有运行中的漫画源」并停在那里不再刷。
                var sources = emptyList<MangaSource>()
                var tries = 0
                while (tries < 12) {
                    sources = MangaSourceLoader.load(url) ?: emptyList()
                    if (sources.isNotEmpty()) break
                    tries++
                    kotlinx.coroutines.delay(5000)
                }
                if (sources.isEmpty()) {
                    state = MangaUiState.NoSource
                    return@collect
                }
                val cur = (state as? MangaUiState.Ready)?.currentKey
                    ?.takeIf { k -> sources.any { it.key == k } }
                    ?: sources.first().key
                state = MangaUiState.Ready(
                    baseUrl = url,
                    sources = sources,
                    currentKey = cur,
                    history = MangaStore.history(),
                )
            }
    }

    // ② 切源：不改 phase，只清结果（下次搜索用新源）
    fun selectSource(key: String) {
        val cur = state as? MangaUiState.Ready ?: return
        if (cur.currentKey == key) return
        state = cur.copy(
            currentKey = key,
            results = emptyList(),
            hasMore = false,
            nextPage = 1,
            error = null,
            phase = MangaUiState.Phase.Search,
            query = "",
        )
    }

    // ③ 提交搜索
    fun submitSearch(rawQuery: String) {
        val cur = state as? MangaUiState.Ready ?: return
        val q = rawQuery.trim()
        if (q.isEmpty()) return
        val src = cur.current ?: return
        MangaStore.addHistory(q)
        state = cur.copy(
            phase = MangaUiState.Phase.Results,
            query = q,
            history = MangaStore.history(),
            results = emptyList(),
            loading = true,
            loadingMore = false,
            hasMore = false,
            nextPage = 1,
            error = null,
        )
        scope.launch {
            val r = MangaRepository.search(src, q, 1)
            val now = state as? MangaUiState.Ready ?: return@launch
            r.fold(
                onSuccess = { res ->
                    state = now.copy(
                        results = res.items,
                        loading = false,
                        hasMore = res.hasMore,
                        nextPage = 2,
                        error = null,
                    )
                },
                onFailure = { t ->
                    state = now.copy(loading = false, error = t.message ?: "搜索失败")
                },
            )
        }
    }

    // ④ 加载更多
    fun loadMore() {
        val cur = state as? MangaUiState.Ready ?: return
        if (cur.loading || cur.loadingMore || !cur.hasMore) return
        val src = cur.current ?: return
        val page = cur.nextPage
        val q = cur.query
        state = cur.copy(loadingMore = true)
        scope.launch {
            val r = MangaRepository.search(src, q, page)
            val now = state as? MangaUiState.Ready ?: return@launch
            r.fold(
                onSuccess = { res ->
                    state = now.copy(
                        results = now.results + res.items,
                        loadingMore = false,
                        hasMore = res.hasMore,
                        nextPage = page + 1,
                    )
                },
                onFailure = { t ->
                    state = now.copy(loadingMore = false, error = t.message ?: "加载更多失败")
                },
            )
        }
    }

    when (val s = state) {
        is MangaUiState.NoSource -> MangaNoSource(onGoHome = onGoHome)
        is MangaUiState.Bootstrapping -> MangaBootstrapping()
        is MangaUiState.Ready -> {
            var pickSource by remember { mutableStateOf(false) }
            var pendingReload by remember { mutableStateOf(false) }
            var pendingDeleteHistory by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(pendingReload) {
                if (!pendingReload) return@LaunchedEffect
                pendingReload = false
                val cur = state as? MangaUiState.Ready ?: return@LaunchedEffect
                val sources = MangaSourceLoader.load(cur.baseUrl) ?: emptyList()
                if (sources.isNotEmpty()) {
                    val keep = cur.currentKey.takeIf { k -> sources.any { it.key == k } } ?: sources.first().key
                    state = cur.copy(sources = sources, currentKey = keep)
                }
            }

            WithSharedScope {
                val sharedScope = this
                // 搜索框共享元素：Search ⇄ Results
                AnimatedContent(
                    targetState = s.phase,
                    transitionSpec = {
                        fadeIn(tween(220)) togetherWith fadeOut(tween(160))
                    },
                    modifier = modifier.fillMaxSize(),
                    label = "manga-phase",
                ) { phase ->
                    // 拿到这一层的 AnimatedVisibilityScope 给 sharedBounds
                    val avs: AnimatedVisibilityScope = this
                    with(sharedScope) {
                    when (phase) {
                        MangaUiState.Phase.Search -> MangaSearchPhase(
                            state = s,
                            avs = avs,
                            onQueryChange = onQ@{ q ->
                                val cur = state as? MangaUiState.Ready ?: return@onQ
                                state = cur.copy(query = q)
                            },
                            onSubmit = { submitSearch(it) },
                            onPickSource = { pickSource = true },
                            onHistoryClick = { submitSearch(it) },
                            onHistoryLongPress = { pendingDeleteHistory = it },
                            onClearQuery = { /* 清空 */ },
                        )
                        MangaUiState.Phase.Results -> MangaResultsPhase(
                            state = s,
                            avs = avs,
                            onBack = back@{
                                val cur = state as? MangaUiState.Ready ?: return@back
                                state = cur.copy(phase = MangaUiState.Phase.Search, results = emptyList(), error = null)
                            },
                            onQueryChange = onQ2@{ q ->
                                val cur = state as? MangaUiState.Ready ?: return@onQ2
                                state = cur.copy(query = q)
                            },
                            onSubmit = { submitSearch(it) },
                            onPickSource = { pickSource = true },
                            onLoadMore = { loadMore() },
                            onRetry = { submitSearch(s.query) },
                            onOpenDetail = { item -> onOpenDetail(item, s.currentKey) },
                        )
                    }
                    }
                }
            }

            SourcePickerDialog(
                visible = pickSource,
                sources = s.sources,
                currentKey = s.currentKey,
                onDismiss = { pickSource = false },
                onPick = { key ->
                    pickSource = false
                    selectSource(key)
                },
                onAddDeployed = { url ->
                    pickSource = false
                    if (DeployedSources.add(url)) {
                        pendingReload = true
                    }
                },
            )
            AppDialog(
                visible = pendingDeleteHistory != null,
                title = "删除历史",
                summary = "确定删除搜索历史「${pendingDeleteHistory ?: ""}」？",
                onDismissRequest = { pendingDeleteHistory = null },
            ) {
                val kw = pendingDeleteHistory ?: ""
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = { pendingDeleteHistory = null },
                        modifier = Modifier.weight(1f),
                    ) { MiuixText("取消", fontSize = 14.sp) }
                    Button(
                        onClick = {
                            MangaStore.removeHistory(kw)
                            pendingDeleteHistory = null
                            val cur = state as? MangaUiState.Ready
                            if (cur != null) state = cur.copy(history = MangaStore.history())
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
    }
}

// ───────────────────────── NoSource ─────────────────────────
@Composable
private fun MangaNoSource(onGoHome: () -> Unit) {
    run {
        val topInset = LocalTopBarInset.current
        val bottomLimit = LocalScrollBottomLimit.current
        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .overScrollVertical()
                .padding(top = topInset, bottom = 24.dp + bottomLimit)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.defaultColors(),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = MiuixIcons.Info,
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.width(28.dp).height(28.dp),
                    )
                    MiuixText(
                        "还没有运行中的漫画源",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                    MiuixText(
                        "请先去主页启动一个漫画源。",
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Button(
                        onClick = onGoHome,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) { MiuixText("去主页启动", fontSize = 14.sp) }
                }
            }
        }
    }
}

// ───────────────────────── Bootstrapping ─────────────────────────
@Composable
private fun MangaBootstrapping() {
    run {
        val topInset = LocalTopBarInset.current
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topInset),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LinearWavyProgressIndicator(modifier = Modifier.width(120.dp))
                MiuixText(
                    "正在读取源配置…",
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

// ───────────────────────── Search Phase ─────────────────────────
@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalLayoutApi::class)
@Composable
private fun SharedTransitionScope.MangaSearchPhase(
    state: MangaUiState.Ready,
    avs: AnimatedVisibilityScope,
    onQueryChange: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onPickSource: () -> Unit,
    onHistoryClick: (String) -> Unit,
    onHistoryLongPress: (String) -> Unit,
    onClearQuery: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val topInset = LocalTopBarInset.current
    val bottomLimit = LocalScrollBottomLimit.current
    var expandedHistory by remember { mutableStateOf<String?>(null) }

    run {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .overScrollVertical()
                .padding(top = topInset + 48.dp, bottom = 24.dp + bottomLimit)
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MiuixText(
                "漫画搜索",
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = MiuixTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(18.dp))
            // 搜索框（共享元素 search-box）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .sharedBounds(
                        sharedContentState = rememberSharedContentState("search-box"),
                        animatedVisibilityScope = avs,
                        enter = fadeIn(tween(220)),
                        exit = fadeOut(tween(160)),
                        boundsTransform = { _, _ -> tween(320, easing = FastOutSlowInEasing) },
                    ),
            ) {
                SearchField(
                    value = state.query,
                    onValueChange = onQueryChange,
                    onSubmit = {
                        focusManager.clearFocus()
                        keyboard?.hide()
                        onSubmit(state.query)
                    },
                    leadingIcon = {
                        Box(Modifier.padding(horizontal = 6.dp)) {
                            Icon(
                                imageVector = MiuixIcons.Search,
                                contentDescription = null,
                                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    },
                )
            }
            Spacer(Modifier.height(8.dp))
            SourceButton(state = state, onPickSource = onPickSource)
            // 历史 chips
            if (state.history.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                MiuixText(
                    "搜索历史",
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.history.forEach { kw ->
                        HistoryChip(
                            text = kw,
                            expanded = expandedHistory == kw,
                            onClick = { onSubmit(kw) },
                            onLongPress = { onHistoryLongPress(kw) },
                            onToggleExpand = {
                                expandedHistory = if (expandedHistory == kw) null else kw
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.height(40.dp))
        }
    }
}

// ───────────────────────── Results Phase ─────────────────────────
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SharedTransitionScope.MangaResultsPhase(
    state: MangaUiState.Ready,
    avs: AnimatedVisibilityScope,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onPickSource: () -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onOpenDetail: (ComicItem) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val topInset = LocalTopBarInset.current
    val bottomLimit = LocalScrollBottomLimit.current
    val gridState = rememberLazyStaggeredGridState()
    var focused by remember { mutableStateOf(false) }
    val scrimAlpha by animateFloatAsState(if (focused) 0.35f else 0f, tween(220), label = "scrim")


    // 触底加载更多：near end & hasMore & !loadingMore
    val shouldLoadMore by remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            val total = gridState.layoutInfo.totalItemsCount
            total > 0 && last >= total - 4
        }
    }
    LaunchedEffect(shouldLoadMore, state.hasMore, state.loadingMore, state.loading) {
        if (shouldLoadMore && state.hasMore && !state.loadingMore && !state.loading) {
            onLoadMore()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 聚焦遮罩（0→0.35，退出反向）
        if (scrimAlpha > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = scrimAlpha)),
            )
        }
        Column(modifier = Modifier.fillMaxSize()) {
        // 顶部固定搜索栏（不参与滚动）
        // 2026-12-22 修复：原来 height(topInset + barHeight) 又在里面扣 top/bottom padding，
        // 未聚焦时 44dp - 6 - 8 = 30dp，而 Material3 TextField 最小 56dp → 文字和放大镜全被裁掉。
        // 改成 wrapContentHeight，只给 top inset 和最小 56dp 的高度。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = topInset + 4.dp, start = 8.dp, end = 8.dp, bottom = 4.dp)
                .heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = MiuixIcons.Back,
                    contentDescription = "返回搜索",
                    tint = MiuixTheme.colorScheme.onSurface,
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .sharedBounds(
                        sharedContentState = rememberSharedContentState("search-box"),
                        animatedVisibilityScope = avs,
                        enter = fadeIn(tween(220)),
                        exit = fadeOut(tween(160)),
                        boundsTransform = { _, _ -> tween(320, easing = FastOutSlowInEasing) },
                    ),
            ) {
                Box(modifier = Modifier.fillMaxWidth().clickable { focused = true }) {
                    SearchField(
                        value = state.query,
                        onValueChange = onQueryChange,
                        onSubmit = {
                            focused = false
                            focusManager.clearFocus()
                            keyboard?.hide()
                            onSubmit(state.query)
                        },
                        leadingIcon = {
                            Box(Modifier.padding(start = 8.dp, end = 6.dp)) {
                                Icon(
                                    imageVector = MiuixIcons.Search,
                                    contentDescription = null,
                                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        },
                    )
                }
            }
            if (focused) {
                TextButton(text = "取消", onClick = {
                    focused = false
                    focusManager.clearFocus()
                    keyboard?.hide()
                })
            } else {
                IconButton(onClick = onPickSource) {
                    MiuixText(
                        text = state.current?.name ?: state.currentKey,
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                }
            }
        }

        // 结果区
        when {
            state.loading && state.results.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        LinearWavyProgressIndicator(modifier = Modifier.width(120.dp))
                        Spacer(Modifier.height(10.dp))
                        MiuixText("搜索中…", fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    }
                }
            }
            state.error != null && state.results.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MiuixText(
                            "搜索失败：${state.error}",
                            fontSize = 13.sp,
                            color = MiuixTheme.colorScheme.error,
                        )
                        Button(onClick = onRetry, colors = ButtonDefaults.buttonColorsPrimary()) {
                            MiuixText("重试", fontSize = 14.sp)
                        }
                    }
                }
            }
            state.results.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            imageVector = MiuixIcons.Search,
                            contentDescription = null,
                            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.width(32.dp).height(32.dp),
                        )
                        MiuixText(
                            "没有找到相关漫画",
                            fontSize = 14.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        MiuixText(
                            "换个关键词试试",
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
            else -> {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(2),
                    state = gridState,
                    modifier = Modifier
                        .fillMaxSize()
                        .overScrollVertical(),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = 4.dp,
                        bottom = 24.dp + bottomLimit,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalItemSpacing = 10.dp,
                ) {
                    items(
                        count = state.results.size,
                        key = { idx -> state.results[idx].comicId + "#" + idx },
                    ) { idx ->
                        val item = state.results[idx]
                        MangaCard(
                            item = item,
                            sharedScope = this@MangaResultsPhase,
                            avs = avs,
                            sourceKey = state.currentKey,
                            onClick = { onOpenDetail(item) },
                        )
                    }
                    if (state.loadingMore) {
                        item(span = androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan.FullLine) {
                            Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                                LinearWavyProgressIndicator(modifier = Modifier.width(100.dp))
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

// ───────────────────────── 组件 ─────────────────────────
@Composable
private fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    leadingIcon: @Composable () -> Unit = {
        Icon(
            imageVector = MiuixIcons.Search,
            contentDescription = null,
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.size(20.dp),
        )
    },
) {
    // Material 3 胶囊搜索栏：背景透明（让 AppScaffold 渐变模糊透上来），
    // 输入文字显式指定颜色，避免 label-as-placeholder 路径吞掉文字。
    val textColor = MiuixTheme.colorScheme.onSurface
    androidx.compose.material3.TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = {
            androidx.compose.material3.Text(
                text = "输入漫画名 / 关键词",
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                fontSize = 14.sp,
            )
        },
        leadingIcon = leadingIcon,
        singleLine = true,
        textStyle = androidx.compose.ui.text.TextStyle(
            color = textColor,
            fontSize = 15.sp,
        ),
        shape = RoundedCornerShape(24.dp),
        colors = androidx.compose.material3.TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            cursorColor = MiuixTheme.colorScheme.primary,
            focusedTextColor = textColor,
            unfocusedTextColor = textColor,
            focusedPlaceholderColor = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            unfocusedPlaceholderColor = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        ),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            imeAction = ImeAction.Search,
        ),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(
            onSearch = { onSubmit() },
            onDone = { onSubmit() },
        ),
    )
}

@Composable
private fun SourceButton(state: MangaUiState.Ready, onPickSource: () -> Unit) {
    val multi = state.sources.size > 1
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .then(if (multi) Modifier.clickable { onPickSource() } else Modifier)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 源名 + 下箭头：整块可点击（多源时），单源时纯展示。
        // 不用 TextButton（minWidth/minHeight 会让文字居中 + 图标被推偏 → 错位）。
        MiuixText(
            text = state.current?.name ?: state.currentKey,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = if (multi) MiuixTheme.colorScheme.primary
            else MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (multi) {
            Spacer(Modifier.width(2.dp))
            Icon(
                imageVector = MiuixIcons.ExpandMore,
                contentDescription = "切换源",
                tint = MiuixTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun HistoryChip(
    text: String,
    expanded: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onToggleExpand: () -> Unit,
) {
    val isLong = text.length > 12
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MiuixTheme.colorScheme.surfaceContainer)
            .pointerInput(text) {
                detectTapGestures(
                    onTap = { onClick() },
                    onLongPress = { onLongPress() },
                )
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        MiuixText(
            text = text,
            fontSize = 13.sp,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = if (expanded) Int.MAX_VALUE else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .then(if (expanded) Modifier else Modifier.width(120.dp))
                .animateContentSizeCompat(),
        )
        if (isLong) {
            MiuixText(
                text = if (expanded) "收起" else "展开",
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.primary,
                modifier = Modifier.clickable { onToggleExpand() },
            )
        }
    }
}

/** animateContentSize 的薄封装（统一 220ms）。 */
private fun Modifier.animateContentSizeCompat(): Modifier =
    this.animateContentSize(tween(220))

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SharedTransitionScope.MangaCard(
    item: ComicItem,
    sharedScope: SharedTransitionScope,
    avs: AnimatedVisibilityScope,
    sourceKey: String = "",
    onClick: () -> Unit,
) {
    var cardRect by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var coverRect by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { c ->
                cardRect = c.boundsInWindow()
            }
            .clickable {
                // 共享元素转场：记录**卡片**和**封面**两个窗口矩形（动画起点）
                val c = cardRect
                val cv = coverRect
                if (c != null && cv != null && !CoverTransition.busy) {
                    CoverTransition.beginAnchor(
                        CoverTransition.Anchor(
                            comicId = item.comicId,
                            coverUrl = item.coverUrl,
                            card = c,
                            cover = cv,
                            sourceKey = sourceKey,
                        ),
                    )
                }
                onClick()
            },
        colors = CardDefaults.defaultColors(),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.75f)
                    .onGloballyPositioned { c -> coverRect = c.boundsInWindow() }
                    .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                // 封面：不再用 Compose sharedElement（和共享元素覆盖层是两套动画，会打架）。
                // 连续变形改由 CoverTransition 的 SharedCoverLayer 接管。
                if (item.coverUrl.isNotEmpty()) {
                    AsyncImage(
                        model = ImageCache.request(LocalContext.current, item.coverUrl),
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        onError = { e ->
                            dev.mangahost.app.core.AppLog.w("ImageCache", "封面加载失败(${item.comicId}): ${e.result.throwable?.message}")
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    // 无封面占位
                    Box(
                        modifier = Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Search,
                            contentDescription = null,
                            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
            MiuixText(
                text = item.title,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
    }
}

// ───────────────────────── 源切换弹窗 ─────────────────────────
@Composable
private fun SourcePickerDialog(
    visible: Boolean,
    sources: List<MangaSource>,
    currentKey: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
    onAddDeployed: (String) -> Unit = {},
) {
    var adding by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    val hadDeployed = remember(visible) { sources.any { it.key.startsWith("d") && it.key.contains('_') } }
    AppDialog(
        visible = visible,
        title = if (adding) "添加已部署源" else "选择漫画源",
        onDismissRequest = { if (adding) { adding = false; input = "" } else onDismiss() },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (adding) {
                SearchField(
                    value = input,
                    onValueChange = { input = it },
                    onSubmit = {
                        if (input.isNotBlank()) {
                            onAddDeployed(input.trim())
                            input = ""
                            adding = false
                        }
                    },
                )
                MiuixText(
                    "填入已部署源地址，形如 https://example.com（读取其 /config）",
                    fontSize = 11.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { adding = false; input = "" }, modifier = Modifier.weight(1f)) {
                        MiuixText("取消", fontSize = 14.sp)
                    }
                    Button(
                        onClick = {
                            if (input.isNotBlank()) {
                                onAddDeployed(input.trim())
                                input = ""
                                adding = false
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) { MiuixText("添加", fontSize = 14.sp) }
                }
                return@Column
            }
            sources.forEach { src ->
                val selected = src.key == currentKey
                Button(
                    onClick = { onPick(src.key) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = if (selected) ButtonDefaults.buttonColorsPrimary()
                    else ButtonDefaults.buttonColors(),
                ) {
                    MiuixText(
                        text = src.name,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!hadDeployed) {
                TextButton(text = "添加已部署源", onClick = { adding = true })
            }
        }
    }
}
