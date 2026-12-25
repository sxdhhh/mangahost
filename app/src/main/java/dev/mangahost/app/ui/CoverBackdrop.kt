package dev.mangahost.app.ui

import android.annotation.SuppressLint
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.util.lerp

/**
 * 首页**背景层**：详情展开时随进度 p 做「模糊 + 暗化 + 轻微缩小」。
 *
 * - 只包首页（NavDisplay 的 Root entry），所以详情页自身不会被模糊；
 * - 模糊半径 / 压暗 / 缩放全在 `graphicsLayer { }` / `drawWithContent { }`（绘制期）里读 p，
 *   **逐帧零重组**：瀑布流不重建、滚动位置不动、触摸在静止时照常可用；
 * - 模糊用 `graphicsLayer.renderEffect = BlurEffect(...)`；API < 31 没有 RenderEffect，
 *   自动降级为「只压暗 + 缩小」，不闪退。
 */
@SuppressLint("NewApi") // 运行时已用 Build.VERSION.SDK_INT >= S 守住，BlurEffect 只在 31+ 构造
@Composable
fun CoverBackdrop(content: @Composable () -> Unit) {
    val blurSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                val p = CoverTransition.progress
                if (p <= 0.001f) {
                    // 静止：完全还原首页
                    scaleX = 1f
                    scaleY = 1f
                    renderEffect = null
                    return@graphicsLayer
                }
                val e = CoverTransition.containerEase(p)
                val s = lerp(1f, 0.94f, e)   // 轻微缩小，营造"被压到后面"的空间感
                scaleX = s
                scaleY = s
                if (blurSupported) {
                    val r = lerp(0f, 22f, e) // 模糊半径随展开加深
                    renderEffect = if (r > 0.5f) BlurEffect(r, r, TileMode.Clamp) else null
                }
            }
            // 压暗画在内容之上（drawWithContent 先画内容再画这层），所以首页被盖住变暗
            .drawWithContent {
                drawContent()
                val p = CoverTransition.progress
                if (p <= 0.001f) return@drawWithContent
                val e = CoverTransition.containerEase(p)
                drawRect(Color.Black.copy(alpha = lerp(0f, 0.42f, e)))
            },
    ) {
        content()
    }
}