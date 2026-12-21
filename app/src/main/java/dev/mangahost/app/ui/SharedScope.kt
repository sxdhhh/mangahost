package dev.mangahost.app.ui

import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf

/** Shell 提供的全局 SharedTransitionScope（列表封面 ↔ 详情封面 共享元素）。 */
val LocalSharedScope: ProvidableCompositionLocal<SharedTransitionScope?> = compositionLocalOf { null }

/** 有外层 scope 就用外层的，否则自己开一个 SharedTransitionLayout。 */
@Composable
fun WithSharedScope(content: @Composable SharedTransitionScope.() -> Unit) {
    val external = LocalSharedScope.current
    if (external != null) external.content() else SharedTransitionLayout { content() }
}
