package dev.mangahost.app.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlin.math.pow

/**
 * 日志框「丝滑滚动」—— 参照 dsh-smooth-stream 的**双引擎**原理
 * （用户 2026-12-19 提供的原理图）。
 *
 * ## 双引擎
 * ```
 * 日志产生 ──► 揭示引擎 Reveal Engine ──► 逐帧显示（revealedCount 递增）
 *                   ▲  背压阻尼 0.55x ~ 1.0x
 *                   │
 *            弹簧跟随引擎 Follow Engine（k=130 c=24 m=1）
 * ```
 * 1. **揭示节奏引擎**：不一次把新日志全塞进列表，而是按 backlog 逐条「出字」：
 *    `v = 90 + backlog^1.25 × P`（低负载从容、高积压稳追，绝不倾泻）。
 *    每条日志是一行（相当于一个「字符」），backlog = 待揭示条数。
 * 2. **弹簧跟随引擎**：把「列表高度变化」转成连续的速度轨迹（二阶阻尼弹簧）。
 * 3. **闭环背压**：跟随引擎的滞后（remaining）接近视口时，给揭示引擎降速
 *    （最低 0.55x），防止内容增长超出弹簧能追上的范围。
 * 4. **掉帧自愈**：dt 钳位 ≤ 32ms。
 *
 * 老叟原版还有两条铁律（照抄）：
 *  - 弹簧/揭示状态必须放 `remember`（协程重启不丢速度）；
 *  - 自己 scrollBy 期间 isScrollInProgress 也是 true → 用 SelfScrollFlag 排除。
 */
private const val SPRING_K = 130f
private const val SPRING_C = 24f
private const val SPRING_M = 1f
private const val MAX_DT = 0.032f
private const val REST_DIST = 0.5f
private const val MIN_STEP = 0.5f
private const val FALLBACK_DT = 1f / 60f

/** 揭示引擎：基准速度（条/秒）。 */
private const val REVEAL_BASE = 90f
/** 揭示引擎：积压指数。 */
private const val REVEAL_POW = 1.25f
/** 背压最低倍率。 */
private const val BACKPRESSURE_MIN = 0.55f

private class Spring {
    var v = 0f
    var lastFrame = 0L
    var busy = false
}

private class SelfScrollFlag {
    @Volatile
    var on = false
}

/** 揭示引擎状态（跨协程重启存活）。 */
private class Reveal {
    var shown = 0          // 已揭示条数
    var acc = 0f           // 分数累积（分数级字符积分）
    var busy = false
    var lastFrame = 0L
}

@Composable
fun AutoFollowScrollLazy(
    lazyState: LazyListState,
    itemCount: Int,
): Int {
    var autoFollow by remember { mutableStateOf(true) }
    val selfScroll = remember { SelfScrollFlag() }
    val spring = remember { Spring() }
    val reveal = remember { Reveal() }
    // 对外暴露：当前应显示多少条（MainScreen 用它 slice logs）
    var revealedCount by remember { mutableIntStateOf(0) }

    // ① 视口是否到尾项 + 手势 → 开关（与老叟同款）。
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

    // ② 揭示引擎：把「一次性到达的 N 条」摊成每帧连续出字。
    LaunchedEffect(lazyState, itemCount) {
        if (itemCount <= reveal.shown) {
            if (reveal.shown > itemCount) {   // 日志被清空 → 复位
                reveal.shown = itemCount
                revealedCount = itemCount
            }
            return@LaunchedEffect
        }
        if (reveal.busy) return@LaunchedEffect
        reveal.busy = true
        try {
            while (reveal.shown < itemCount && autoFollow) {
                var add = 0
                var finished = false
                withFrameNanos { now ->
                    val dt = if (reveal.lastFrame == 0L) FALLBACK_DT
                    else ((now - reveal.lastFrame) / 1_000_000_000f).coerceIn(0f, MAX_DT)
                    reveal.lastFrame = now
                    val backlog = (itemCount - reveal.shown).toFloat()
                    if (backlog <= 0f) { finished = true; return@withFrameNanos }
                    // 背压：跟随引擎滞后越大，揭示越慢（0.55x ~ 1.0x）
                    val bp = backpressure(lazyState, reveal.shown, itemCount)
                    // v = 90 + backlog^1.25 × P（P 归一到 1 条/秒量级）
                    val v = REVEAL_BASE * 0.02f + backlog.pow(REVEAL_POW) * 1.5f
                    reveal.acc += v * bp * dt
                    add = reveal.acc.toInt()
                    if (add > 0) reveal.acc -= add
                }
                if (add > 0) {
                    reveal.shown = (reveal.shown + add).coerceAtMost(itemCount)
                    revealedCount = reveal.shown
                }
                if (finished) break
            }
        } finally {
            reveal.busy = false
        }
    }

    // ③ 弹簧跟随引擎（与老叟同款，状态在 remember 里跨重启存活）。
    LaunchedEffect(lazyState, itemCount) {
        if (itemCount <= 0) return@LaunchedEffect
        if (spring.busy) return@LaunchedEffect
        spring.busy = true
        try {
            while (autoFollow) {
                var step = 0f
                var done = false
                withFrameNanos { now ->
                    val dt = if (spring.lastFrame == 0L) FALLBACK_DT
                    else ((now - spring.lastFrame) / 1_000_000_000f).coerceIn(0f, MAX_DT)
                    spring.lastFrame = now
                    val info = lazyState.layoutInfo
                    val last = info.visibleItemsInfo.lastOrNull()
                    if (last == null) { done = true; return@withFrameNanos }
                    val atEnd = last.index >= info.totalItemsCount - 1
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
                    step = (spring.v * dt).coerceAtMost(remaining)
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

    // 把已揭示条数交给调用方（用于 slice logs）
    return if (reveal.shown <= 0) itemCount else reveal.shown.coerceAtMost(itemCount)
}

/**
 * 背压系数：跟随引擎的视觉滞后（视口底到列表尾的距离）越大，揭示越慢。
 * 1.0 = 无滞后；0.55 = 滞后已到视口高度（兜底下限）。
 */
private fun backpressure(state: LazyListState, shown: Int, total: Int): Float {
    val info = state.layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return BACKPRESSURE_MIN
    val lag = ((last.offset + last.size) - info.viewportEndOffset).toFloat()
    val vh = info.viewportEndOffset.coerceAtLeast(1)
    val ratio = (lag / vh).coerceIn(0f, 1f)
    return (1f - ratio * (1f - BACKPRESSURE_MIN)).coerceIn(BACKPRESSURE_MIN, 1f)
}