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
import kotlin.math.abs

/**
 * 日志框「丝滑滚动」—— 与逆向系老叟（cn.apixiaoyuan.app）的 AutoFollowScrollLazy 同款。
 *
 * 语义（用户原话）：
 *  「到达底部时会介入自动滚动，当用户上滑后关闭自动滚动，
 *    当下滑到底后又介入自动滚动，接着滚动要有丝滑的动画」
 *
 * ## 实现：二阶阻尼弹簧跟随
 * ```
 * a = (k * remaining - c * v) / m
 * v += a * dt
 * step = v * dt
 * ```
 * k=130 / c=24 / m=1；掉帧时 dt 钳位 ≤ 32ms（掉帧自愈）。
 *
 * ## 两个关键坑（都在老叟源码里踩过，照抄规避）
 *  1. **弹簧状态必须放 `remember`**，不能是 `LaunchedEffect` 局部变量 ——
 *     每来一条日志 `itemCount` 都变，协程重启就会把速度 v 归零 →
 *     永远停在起步加速段 → 视觉「一帧一停的闪帧式」。
 *  2. **自己 scrollBy 期间 `isScrollInProgress` 也是 true**，必须用
 *     [SelfScrollFlag] 把自有滚动从「用户在翻阅」的判据里排除，否则
 *     滚两下就会把 autoFollow 永久关掉。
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

    // ① 视口是否到尾项 + 手势 → 开关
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

    // ② 内容追加 → 推进弹簧（状态在 Spring 里，重启不丢速度；空闲即停）
    LaunchedEffect(lazyState, itemCount) {
        if (itemCount <= 0) return@LaunchedEffect
        if (spring.busy) return@LaunchedEffect
        spring.busy = true
        spring.lastFrame = 0L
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