package dev.mangahost.app.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import top.yukonga.miuix.kmp.nav.transition.NavMotion
import top.yukonga.miuix.kmp.nav.transition.NavRole
import top.yukonga.miuix.kmp.nav.transition.NavSettleSpec
import top.yukonga.miuix.kmp.nav.transition.NavTransition
import top.yukonga.miuix.kmp.nav.transition.navGraphicsTransition

private val OpenEasing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

private val OpenMotion = NavMotion(
    programmatic = NavSettleSpec.Tween(durationMillis = 380, easing = OpenEasing),
)

/** 打开子页：新页从 0.94 缩放淡入，下层缩到 0.94 并压暗。返回反向。 */
object AppTransitions {
    val Open: NavTransition = navGraphicsTransition(
        motion = OpenMotion,
        scrim = { scope -> (scope.relativeDepth.coerceIn(0f, 1f) * 0.6f) },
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
}
