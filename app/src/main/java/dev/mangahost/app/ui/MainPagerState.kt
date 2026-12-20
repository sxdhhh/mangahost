package dev.mangahost.app.ui

import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/**
 * 底栏 Tab 的 Pager 状态机 —— **照 Praxis `MainPagerState.kt` 逐行移植**。
 *
 * 为什么不直接用 `pagerState.animateScrollToPage`（四个真问题，对应四段代码）：
 *  1. 选中态必须先亮：`animateScrollToPage` 要跑完动画才更新 `currentPage`，
 *     底栏指示器会等几百毫秒，手感像「点了没反应」；
 *  2. 要能打断用户正在拖的手势：`MutatePriority.UserInput` 才抢得到滚动控制权；
 *  3. 终点必须精确：`scrollBy` 返回实际消费像素，边界会被截断而累积误差；
 *     用 `previousValue += scrollBy(current - previousValue)` 累计补齐；
 *  4. 动画时长跟距离相关：`100 * distance + 100`（相邻 200ms、跨三屏 400ms）。
 *
 * 连点不互相踩：`navJob?.cancel()` + `finally` 里只在 `navJob == myJob` 时清
 * `isNavigating`，避免旧协程 finally 误清新动画的状态。
 */
class MainPagerState(
    val pagerState: PagerState,
    private val coroutineScope: CoroutineScope,
) {
    /** 底栏选中的页。与 `pagerState.currentPage` 有意解耦（见 KDoc 第 1 条）。 */
    var selectedPage by mutableIntStateOf(pagerState.currentPage)
        private set
    /** 动画进行中。手势同步逻辑据此避让。 */
    var isNavigating by mutableStateOf(false)
        private set
    private var navJob: Job? = null

    /** 切到第 [targetIndex] 页，带缓动；重复点同一页直接返回。 */
    fun animateToPage(targetIndex: Int) {
        if (targetIndex == selectedPage) return
        navJob?.cancel()
        selectedPage = targetIndex
        isNavigating = true
        navJob = coroutineScope.launch {
            val myJob = coroutineContext.job
            try {
                pagerState.scroll(MutatePriority.UserInput) {
                    val distance = abs(targetIndex - pagerState.currentPage).coerceAtLeast(2)
                    val duration = 100 * distance + 100
                    val layoutInfo = pagerState.layoutInfo
                    val pageSize = layoutInfo.pageSize + layoutInfo.pageSpacing
                    val currentDistanceInPages =
                        targetIndex - pagerState.currentPage - pagerState.currentPageOffsetFraction
                    val scrollPixels = currentDistanceInPages * pageSize
                    var previousValue = 0f
                    animate(
                        initialValue = 0f,
                        targetValue = scrollPixels,
                        animationSpec = tween(easing = EaseInOut, durationMillis = duration),
                    ) { currentValue, _ ->
                        previousValue += scrollBy(currentValue - previousValue)
                    }
                }
                if (pagerState.currentPage != targetIndex) {
                    pagerState.scrollToPage(targetIndex)
                }
            } finally {
                if (navJob == myJob) {
                    isNavigating = false
                    if (pagerState.currentPage != targetIndex) {
                        selectedPage = pagerState.currentPage
                    }
                }
            }
        }
    }

    /** 手势滑动结束后同步选中态；`isNavigating` 为真时不拽回。 */
    fun syncPage() {
        if (!isNavigating && selectedPage != pagerState.currentPage) {
            selectedPage = pagerState.currentPage
        }
    }
}

/** 记住一个 [MainPagerState]。 */
@Composable
fun rememberMainPagerState(
    pagerState: PagerState,
    coroutineScope: CoroutineScope = rememberCoroutineScope(),
): MainPagerState = remember(pagerState, coroutineScope) {
    MainPagerState(pagerState, coroutineScope)
}
