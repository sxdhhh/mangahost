package dev.mangahost.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import coil3.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import dev.mangahost.app.core.ImageCache
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 详情页的**容器背景**：一个从卡片矩形长成全屏的圆角矩形。
 *
 * 画在详情页内容的最底层（内容自己是透明的），所以「页面容器从卡片形态过渡到详情页形态」
 * 这一步是真实发生的，而不是整页缩放（整页缩放会把标题、章节一起压扁成"缩小版截图"）。
 *
 * 进度只在 `Canvas { }` 的绘制期读 → 逐帧零重组。
 */
@Composable
fun CoverContainerBackground() {
    val surface = MiuixTheme.colorScheme.surface
    // 卡片自身的底色：容器从卡片长出来，起始帧颜色必须和卡片一致，否则第一帧会闪一下
    val cardColor = MiuixTheme.colorScheme.surfaceContainer
    Canvas(Modifier.fillMaxSize()) {
        val a = CoverTransition.anchor
        val p = CoverTransition.progress
        // 没有锚点（不是从卡片进来的，比如从下载页进）或动画已结束 → 直接整屏铺底色
        if (a == null || p >= 0.999f) {
            drawRect(surface)
            return@Canvas
        }
        val e = CoverTransition.containerEase(p)
        // 颜色：卡片底色 → 页面底色
        val color = androidx.compose.ui.graphics.lerp(cardColor, surface, e)
        val card = a.card
        val r = Rect(
            lerp(card.left, 0f, e),
            lerp(card.top, 0f, e),
            lerp(card.right, size.width, e),
            lerp(card.bottom, size.height, e),
        )
        val radius = lerp(CoverTransition.CARD_CORNER_DP.dp.toPx(), 0f, e)
        drawRoundRect(
            color = color,
            topLeft = Offset(r.left, r.top),
            size = Size(r.width.coerceAtLeast(0f), r.height.coerceAtLeast(0f)),
            cornerRadius = CornerRadius(radius, radius),
        )
    }
}

/**
 * **共享封面图片层**：盖在整个 NavDisplay 之上的单张图片。
 *
 * 起点 = 卡片里封面的窗口矩形，终点 = 详情页封面布局完成后回报的窗口矩形；
 * 两者同宽高比（0.75），所以用「定位到起点矩形 + scale 到终点尺寸」即可保持
 * 图片内容连续、裁剪区域随容器变化，不会出现突然换图。
 *
 * 详情页自己的封面与这层做交叉交接（[CoverTransition.coverHandoff]）：
 * p<0.88 时这层可见，p→1 时这层淡出、详情页内封面淡入，之后滚动不再被固定层挡住。
 */
@Composable
fun SharedCoverLayer() {
    val a = CoverTransition.anchor ?: return
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val startW = with(density) { a.cover.width.toDp() }
    val startH = with(density) { a.cover.height.toDp() }
    if (a.cover.width <= 0f || a.cover.height <= 0f) return

    // 本地已下载的封面优先（离线也能显示）
    val localCover = dev.mangahost.app.core.DownloadStore.localCoverOrNull(ctx, a.sourceKey, a.comicId)
    Box(Modifier.fillMaxSize()) {
        AsyncImage(
            model = localCover ?: ImageCache.request(ctx, a.coverUrl),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(startW, startH)
                .graphicsLayer {
                    val p = CoverTransition.progress
                    val e = CoverTransition.containerEase(p)
                    // 与详情页内封面交叉：p<0.88 全显，p→1 淡出
                    alpha = (1f - CoverTransition.coverHandoff(p)).coerceIn(0f, 1f)
                    if (alpha <= 0.001f) return@graphicsLayer

                    val t = CoverTransition.target ?: a.cover
                    val w = lerp(a.cover.width, t.width, e).coerceAtLeast(1f)
                    val h = lerp(a.cover.height, t.height, e).coerceAtLeast(1f)
                    scaleX = w / a.cover.width
                    scaleY = h / a.cover.height
                    translationX = lerp(a.cover.left, t.left, e)
                    translationY = lerp(a.cover.top, t.top, e)
                    transformOrigin = TransformOrigin(0f, 0f)
                    // 圆角：缩放过程中卡片圆角在屏幕上应大致恒定，所以用 graphicsLayer
                    // 的 shape 会随 scale 被拉大，这里改为按当前比例反向补偿。
                    val radius = CoverTransition.CARD_CORNER_DP.dp.toPx() / scaleX.coerceAtLeast(0.01f)
                    shape = RoundedCornerShape(radius)
                    clip = true
                },
        )
    }
}
