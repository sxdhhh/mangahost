package dev.mangahost.app.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.mangahost.app.core.AppSettings
import top.yukonga.miuix.kmp.nav.transition.NavMotion
import top.yukonga.miuix.kmp.nav.transition.NavSettleSpec
import top.yukonga.miuix.kmp.nav.transition.NavTransition
import top.yukonga.miuix.kmp.nav.transition.NavTransitions
import top.yukonga.miuix.kmp.nav.transition.navGraphicsTransition

private val OpenEasing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private val OpenMotion = NavMotion(
    programmatic = NavSettleSpec.Tween(durationMillis = 380, easing = OpenEasing),
)

// ───────────────────────── Hyper-PiliPlus 卡片展开参数 ─────────────────────────
// 参考 AritxOnly/Hyper-PiliPlus 的 lib/common/widgets/video_card/video_card_transition.dart
// （Flutter，不是 Compose）。这里按同样的数值/曲线在 Compose 侧复刻：
//   cardRadius = 12dp、pageRadius = 72dp（返回时圆角从 72 收到 12）
//   containerCurve = Interval(0, 0.82, easeInOutCubicEmphasized)   —— 卡片 → 整屏的展开
//   revealCurve    = Interval(0.18, 0.58, easeInOutCubic)          —— 目标页内容提前显现
//   enter 680ms / reverse 320ms
//   returning 收缩用 easeInOutCubic；返回内容淡出 = 1 - easeOutCubic(contraction)
//   scrim 压暗 = 0.16 * expansion
private val DetailEnterEasing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)   // easeInOutCubicEmphasized 近似
private val DetailReturnEasing: Easing = CubicBezierEasing(0.65f, 0f, 0.35f, 1f) // easeInOutCubic
private val DetailRevealEasing: Easing = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)
private val DetailOutEasing: Easing = CubicBezierEasing(0.33f, 1f, 0.68f, 1f)  // easeOutCubic

/** Interval(t0, t1) 曲线：区间外夹住，区间内按给定 easing 插值。 */
private fun interval(easing: Easing, t0: Float, t1: Float): Easing = Easing { x ->
    val t = ((x - t0) / (t1 - t0)).coerceIn(0f, 1f)
    easing.transform(t)
}

private val ContainerCurve: Easing = interval(DetailEnterEasing, 0f, 0.82f)
private val RevealCurve: Easing = interval(DetailRevealEasing, 0.18f, 0.58f)

private val DetailMotion = NavMotion(
    // 进入 680ms（Hyper-PiliPlus videoPageTransitionDuration），返回 320ms（reverseTransitionDuration）
    commit = NavSettleSpec.Tween(durationMillis = 680, easing = LinearEasing),
    cancel = NavSettleSpec.Tween(durationMillis = 320, easing = LinearEasing),
    programmatic = NavSettleSpec.Tween(durationMillis = 680, easing = LinearEasing),
)

/** 子页转场档位（外观 → 返回动画）。 */
object AppTransitions {
    /** 经典缩放：新页从 0.94 缩放淡入，下层缩到 0.94 并压暗。返回反向。 */
    val Open: NavTransition = navGraphicsTransition(
        motion = OpenMotion,
        scrim = { scope -> scope.relativeDepth.coerceIn(0f, 1f) * 0.6f },
    ) { scope ->
        val d = scope.relativeDepth
        if (d <= 0f) {
            val p = (1f + d).coerceIn(0f, 1f)
            val e = 1f - (1f - p) * (1f - p)
            scaleX = 0.94f + 0.06f * e
            scaleY = 0.94f + 0.06f * e
            alpha = e
        } else {
            val c = d.coerceIn(0f, 1f)
            val e = 1f - (1f - c) * (1f - c)
            scaleX = 1f - 0.06f * e
            scaleY = 1f - 0.06f * e
            alpha = 1f - 0.06f * e
        }
    }

    /**
     * 详情页「卡片展开」转场（Hyper-PiliPlus 复刻）。
     *
     * 进入：从 [CardAnchor.rect] 放大到整屏，圆角 12dp → 72dp，容器曲线
     *       `Interval(0, 0.82, easeInOutCubicEmphasized)`，680ms。
     * 返回：从整屏缩回卡片，收缩用 easeInOutCubic，320ms；
     *       内容按 `1 - easeOutCubic(contraction)` 提前淡出，圆角 72dp → 12dp。
     * 压暗：0.16 × expansion。
     */
    val DetailOpen: NavTransition = navGraphicsTransition(
        motion = DetailMotion,
        scrim = { scope ->
            val d = scope.relativeDepth
            val p = if (d > 0f) 1f - d.coerceIn(0f, 1f) else (1f + d).coerceIn(0f, 1f)
            val returning = d > 0f
            val expansion = if (returning) DetailReturnEasing.transform(1f - p) else ContainerCurve.transform(p)
            0.16f * expansion
        },
    ) { scope ->
        val d = scope.relativeDepth
        val w = scope.layoutSize.width.toFloat()
        val h = scope.layoutSize.height.toFloat()
        val card = CardAnchor.rect
        val hasCard = card != null && w > 0f && h > 0f && card.width > 0f && card.height > 0f
        if (d > 0f) {
            // 下层页面：轻微缩放到 0.94（保持原样，不抢戏）
            val c = d.coerceIn(0f, 1f)
            val e = 1f - (1f - c) * (1f - c)
            scaleX = 1f - 0.06f * e
            scaleY = 1f - 0.06f * e
            alpha = 1f - 0.06f * e
            return@navGraphicsTransition
        }
        // d ≤ 0：本页（新页）从卡片位置展开 / 返回时收缩回卡片
        val p = (1f + d).coerceIn(0f, 1f)   // 0 = 卡片位置，1 = 整屏
        val returning = (scope.gesture?.progress ?: 0f) > 0f && p < 1f
        val expansion = if (returning) DetailReturnEasing.transform(p) else ContainerCurve.transform(p)
        val contraction = 1f - expansion
        if (hasCard) {
            scaleX = lerp(card!!.width / w, 1f, expansion)
            scaleY = lerp(card.height / h, 1f, expansion)
            transformOrigin = TransformOrigin(card.center.x / w, card.center.y / h)
            // 圆角：进入 12 → 72；返回 72 → 12
            val rEnter = lerp(12f, 72f, expansion)
            val rReturn = 12f * expansion + 72f * (1f - expansion)
            val radius = with(scope.density) {
                (if (returning) rReturn else rEnter).dp.toPx()
            }
            shape = RoundedCornerShape(radius)
            clip = true
        } else {
            scaleX = 0.94f + 0.06f * expansion
            scaleY = 0.94f + 0.06f * expansion
        }
        // 进入：内容按 revealCurve 提前显现（18%~58% 区间）；返回：按 1 - easeOutCubic(contraction) 淡出
        alpha = if (returning) {
            (1f - DetailOutEasing.transform(contraction)).coerceIn(0f, 1f)
        } else {
            RevealCurve.transform(p).coerceIn(0f, 1f)
        }
    }

    /** 缩放移出：新页从 0.86 放大淡入，下层缩到 0.86 后压暗。 */
    val Scale: NavTransition = navGraphicsTransition(
        motion = OpenMotion,
        scrim = { scope -> scope.relativeDepth.coerceIn(0f, 1f) * 0.5f },
    ) { scope ->
        val d = scope.relativeDepth
        if (d <= 0f) {
            val p = (1f + d).coerceIn(0f, 1f)
            scaleX = 0.86f + 0.14f * p
            scaleY = 0.86f + 0.14f * p
            alpha = p
        } else {
            val c = d.coerceIn(0f, 1f)
            scaleX = 1f - 0.14f * c
            scaleY = 1f - 0.14f * c
            alpha = 1f - 0.14f * c
        }
    }

    /** 档位 → NavDisplay 转场。 */
    fun of(mode: AppSettings.PredictiveBackAnimation): NavTransition = when (mode) {
        AppSettings.PredictiveBackAnimation.AOSP -> NavTransitions.MiuixDefault
        AppSettings.PredictiveBackAnimation.MIUIX -> NavTransitions.MiuixDefault
        AppSettings.PredictiveBackAnimation.SCALE -> Scale
        AppSettings.PredictiveBackAnimation.CLASSIC -> Open
    }
}