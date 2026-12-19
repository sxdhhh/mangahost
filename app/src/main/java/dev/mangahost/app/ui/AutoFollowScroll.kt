package dev.mangahost.app.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos

/**
 * 日志框「丝滑滚动」—— 与逆向系老叟（cn.apixiaoyuan.app）的
 * `AutoFollowScrollLazy` 逐行同款（2026-12-19 重新对齐）。
 *
 * 语义：到达底部介入自动滚动 / 上滑关闭 / 下滑回底恢复 / 弹簧动画。
 *
 * 实现：二阶阻尼弹簧跟随（k=130 / c=24 / m=1，dt 钳位 ≤32ms）
 * ```
 * a = (k * remaining - c * v) / m
 * v += a * dt
 * step = v * dt
 * ```
 *
 * 两个必须避免的坑（老叟源码里的注释）：
 *  1. 弹簧状态必须在 `remember` 里，否则协程重启会丢速度 → 闪帧；
 *  2. 自己 `scrollBy` 期间 `isScrollInProgress` 也是 true，
 *     要用 [SelfScrollFlag] 排除，否则滚两下就永久停跟。
 */
private const val SPRING_K = 130f
private const val SPRING_C = 24f
private const val SPRING_M = 1f
private const val MAX_DT = 0.032f
private const val REST_DIST = 0.5f
private const val MIN_STEP = 0.5f
private const val FALLBACK_DT = 1f / 60f

private class Spring {
    var v = 0f
    var lastFrame = 0L
    var busy = false
}

private class SelfScrollFlag {
    @Volatile
    var on = false
}

@Composable
fun AutoFollowScrollLazy(
    lazyState: LazyListState,
    itemCount: Int,
) {
    var autoFollow by remember { mutableStateOf(true) }
    val selfScroll = remember { SelfScrollFlag() }
    val spring = remember { Spring() }

    // ① 视口是否到尾项 + 手势 → 开关。
    LaunchedEffect(lazyState) {
        snapshotFlow {
            val info = lazyState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            Triple(
                lazyState.isScrollInProgress,
                last == null || last.index >= info.totalItemsCount - 1,
                info.totalItemsCount,
            )
        }.collect { (inProgress, atBottom, _) ->
            if (atBottom) {
                autoFollow = true
            } else if (inProgress && !selfScroll.on) {
                autoFollow = false
            }
        }
    }

    // ② 内容追加 → 推进弹簧（状态在 Spring 里，重启不丢速度；空闲即停）。
    LaunchedEffect(lazyState, itemCount) {
        if (itemCount <= 0) return@LaunchedEffect
        if (spring.busy) return@LaunchedEffect   // ★ 已有引擎在跑 → 它会读最新布局
        spring.busy = true
        // ★ 不清 lastFrame：itemCount 变化会重启协程，若清零则每次重启
        //   的第一帧都用 FALLBACK_DT，积分步长被反复重置 → 视觉一顿一顿。
        try {
            while (autoFollow) {
                var step = 0f
                var done = false
                withFrameNanos { now ->
                    val dt = if (spring.lastFrame == 0L) {
                        FALLBACK_DT
                    } else {
                        ((now - spring.lastFrame) / 1_000_000_000f).coerceIn(0f, MAX_DT)
                    }
                    spring.lastFrame = now
                    val info = lazyState.layoutInfo
                    val last = info.visibleItemsInfo.lastOrNull()
                    if (last == null) {
                        done = true
                        return@withFrameNanos
                    }
                    val atEnd = last.index >= info.totalItemsCount - 1
                    // 剩余距离：到尾项 = 尾项底边 - 视口底边；没看到尾项 = 给一个视口高的推力
                    val remaining = if (atEnd) {
                        ((last.offset + last.size) - info.viewportEndOffset).toFloat()
                    } else {
                        info.viewportEndOffset.toFloat()
                    }
                    if (remaining <= REST_DIST) {
                        spring.v = 0f
                        done = true
                        return@withFrameNanos
                    }
                    val a = (SPRING_K * remaining - SPRING_C * spring.v) / SPRING_M
                    spring.v += a * dt
                    step = (spring.v * dt).coerceAtMost(remaining)   // 不冲过头
                }
                if (step >= MIN_STEP) {
                    selfScroll.on = true
                    runCatching { lazyState.scrollBy(step) }
                    selfScroll.on = false
                }
                if (done) break
            }
        } finally {
            spring.busy = false
        }
    }
}