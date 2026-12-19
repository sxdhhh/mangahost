package dev.mangahost.app.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlin.math.pow

/**
 * 日志框「丝滑滚动」—— 双引擎（dsh-smooth-stream 原理，用户 2026-12-19 提供）。
 *
 * ```
 * 日志产生 ──► 揭示引擎 Reveal Engine ──► 逐帧显示（revealed 递增）
 *                   ▲  背压阻尼 0.55x ~ 1.0x
 *                   │
 *            弹簧跟随引擎 Follow Engine（k=130 c=24 m=1）
 * ```
 *
 * ## ★ 2026-12-19 v2 重写（修「依旧不丝滑」）
 *
 * v1 用 `LaunchedEffect(lazyState, itemCount)` 起引擎 —— 这是**错的**：
 *  itemCount 每 600ms 变一次 → 协程被 cancel 重启；旧协程的 `finally { busy=false }`
 *  要到下一帧才跑，新协程启动时看到 `busy==true` 就 `return` → **引擎彻底停住**，
 *  要等下下个 itemCount 才会再动。视觉上就是「一顿一顿、时滚时不滚」。
 *
 * v2 改为**一个常驻协程**（key 只有 lazyState）：
 *  - 引擎永远在跑，每帧读最新的 itemCount / 布局；
 *  - 没有 busy 闸门、没有 cancel/重启 → 速度 v 连续，不丢帧；
 *  - 空闲（remaining <= REST_DIST）时不 scrollBy（不产生无效帧请求）。
 *
 * 状态放 `remember` 类里（跨重组存活）；自己 scrollBy 用 SelfScrollFlag 排除。
 */
private const val SPRING_K = 130f
private const val SPRING_C = 24f
private const val SPRING_M = 1f
private const val MAX_DT = 0.032f
private const val REST_DIST = 0.5f
private const val MIN_STEP = 0.5f
private const val FALLBACK_DT = 1f / 60f

/** 揭示引擎基准速度（条/秒）。 */
private const val REVEAL_BASE = 90f
/** 揭示引擎积压指数。 */
private const val REVEAL_POW = 1.25f
/** 背压最低倍率。 */
private const val BACKPRESSURE_MIN = 0.55f

private class Spring {
    var v = 0f
    var lastFrame = 0L
}

private class SelfScrollFlag {
    @Volatile
    var on = false
}

/**
 * 双引擎。
 *
 * @return 当前应显示的条数（已揭示），**是 Compose State 值**，变化会触发重组。
 */
@Composable
fun AutoFollowScrollLazy(
    lazyState: LazyListState,
    itemCount: Int,
): Int {
    var autoFollow by remember { mutableStateOf(true) }
    val selfScroll = remember { SelfScrollFlag() }
    val spring = remember { Spring() }

    // 揭示引擎状态（放 remember 跨重组存活）
    var revealed by remember { mutableIntStateOf(0) }
    val reveal = remember { floatArrayOf(0f, 0f) }  // [acc, lastFrameNanos]
    var lastRevealFrame by remember { mutableLongStateOf(0L) }

    // ① 视口是否到尾项 + 手势 → autoFollow 开关（老叟同款）。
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
            if (atBottom) autoFollow = true
            else if (inProgress && !selfScroll.on) autoFollow = false
        }
    }

    // ② 常驻双引擎：揭示 + 跟随，一个协程，永不 cancel（key 只含 lazyState）。
    // ★ itemCount 必须经 rememberUpdatedState：LaunchedEffect(lazyState) 的 lambda
    //   在首次组合时捕获参数值，不随重组更新 → 引擎会一直用旧的 itemCount。
    // ★★ 2026-12-19 再修（用户截图：日志（22）但只显示 1 行）：
    //   `latestCount` 只用在 target 上，而 `revealed = (revealed + add).coerceAtMost(itemCount)`
    //   和 `return revealed.coerceAtMost(itemCount)` 用的还是**捕获的旧 itemCount**。
    //   首次组合时日志只有 1 条（「mangahost 启动」）→ 永远 coerceAtMost(1) → 只显示 1 行。
    //   现在统一用 latestCountState.value（实时值）。
    val latestCountState = rememberUpdatedState(itemCount)
    LaunchedEffect(lazyState) {
        while (true) {
            val target = latestCountState.value
            var step = 0f
            var add = 0
            withFrameNanos { now ->
                // ---------- 揭示引擎 ----------
                val dtR = if (lastRevealFrame == 0L) FALLBACK_DT
                else ((now - lastRevealFrame) / 1_000_000_000f).coerceIn(0f, MAX_DT)
                lastRevealFrame = now
                val backlog = (target - revealed).coerceAtLeast(0)
                if (backlog > 0) {
                    // 背压：跟随引擎滞后越大，揭示越慢
                    val bp = backpressure(lazyState)
                    // v = 90 + backlog^1.25 × P（P 归一到 1 条/秒量级）
                    val v = REVEAL_BASE * 0.02f + backlog.toFloat().pow(REVEAL_POW) * 1.5f
                    reveal[0] += v * bp * dtR
                    add = reveal[0].toInt()
                    if (add > 0) reveal[0] -= add
                } else {
                    reveal[0] = 0f
                }

                // ---------- 弹簧跟随引擎 ----------
                val info = lazyState.layoutInfo
                val last = info.visibleItemsInfo.lastOrNull()
                if (last != null) {
                    val atEnd = last.index >= info.totalItemsCount - 1
                    val remaining = if (atEnd) {
                        ((last.offset + last.size) - info.viewportEndOffset).toFloat()
                    } else {
                        info.viewportEndOffset.toFloat()
                    }
                    if (remaining > REST_DIST && autoFollow) {
                        val dtS = if (spring.lastFrame == 0L) FALLBACK_DT
                        else ((now - spring.lastFrame) / 1_000_000_000f).coerceIn(0f, MAX_DT)
                        spring.lastFrame = now
                        val a = (SPRING_K * remaining - SPRING_C * spring.v) / SPRING_M
                        spring.v += a * dtS
                        step = (spring.v * dtS).coerceAtMost(remaining)
                    } else {
                        spring.v = 0f
                    }
                }
            }
            if (add > 0) {
                // ★ 同样必须用 latestCountState.value（实时条数），不能用捕获的 itemCount
                revealed = (revealed + add).coerceAtMost(latestCountState.value)
            }
            if (step >= MIN_STEP) {
                selfScroll.on = true
                runCatching { lazyState.scrollBy(step) }
                selfScroll.on = false
            }
        }
    }

    // ③ itemCount 变小（清空日志）→ revealed 复位
    LaunchedEffect(itemCount) {
        if (itemCount < revealed) revealed = itemCount
    }

    // ④ 揭示引擎的返回值：直接给 revealed（0 就是 0，慢慢揭示）。
    //   只有 itemCount 本身是 0 时才返回 0。
    return revealed.coerceAtMost(itemCount)
}

/**
 * 背压系数：跟随引擎的视觉滞后（视口底到列表尾的距离）越大，揭示越慢。
 * 1.0 = 无滞后；0.55 = 滞后已到视口高度（兜底下限）。
 */
private fun backpressure(state: LazyListState): Float {
    val info = state.layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return BACKPRESSURE_MIN
    val lag = ((last.offset + last.size) - info.viewportEndOffset).toFloat()
    val vh = info.viewportEndOffset.coerceAtLeast(1)
    val ratio = (lag / vh).coerceIn(0f, 1f)
    return (1f - ratio * (1f - BACKPRESSURE_MIN)).coerceIn(BACKPRESSURE_MIN, 1f)
}