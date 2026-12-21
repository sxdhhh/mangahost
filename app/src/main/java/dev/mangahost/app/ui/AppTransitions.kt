package dev.mangahost.app.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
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
     * 详情页专用「卡片展开」转场：永远从 [CardAnchor.rect]（点击的卡片位置）缩放到整屏，
     * 不随「外观 → 返回动画」档位变化。返回时反向缩回卡片。
     */
    val DetailOpen: NavTransition = navGraphicsTransition(
        motion = OpenMotion,
        scrim = { scope -> 0.16f * scope.relativeDepth.coerceIn(0f, 1f) },
    ) { scope ->
        val d = scope.relativeDepth
        if (d > 0f) return@navGraphicsTransition
        val p = (1f + d).coerceIn(0f, 1f)
        val e = 1f - (1f - p) * (1f - p) * (1f - p)
        val w = scope.layoutSize.width.toFloat()
        val h = scope.layoutSize.height.toFloat()
        val card = CardAnchor.rect
        if (card != null && w > 0f && h > 0f && card.width > 0f && card.height > 0f) {
            scaleX = lerp(card.width / w, 1f, e)
            scaleY = lerp(card.height / h, 1f, e)
            transformOrigin = TransformOrigin(card.center.x / w, card.center.y / h)
            val radius = with(scope.density) { 16.dp.toPx() } * (1f - e)
            shape = RoundedCornerShape(radius)
            clip = true
        } else {
            scaleX = 0.94f + 0.06f * e
            scaleY = 0.94f + 0.06f * e
        }
        alpha = e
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
