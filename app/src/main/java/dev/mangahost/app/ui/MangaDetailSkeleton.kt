package dev.mangahost.app.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 详情页**骨架屏**（阶段 E）。
 *
 * 真实数据还没到（`detail == null && error == null`）时铺这一层：
 * 封面 / 标题 / 作者 / 简介 / 标签 / 章节列表 六个占位块。
 *
 * - 明暗呼吸用 `graphicsLayer { alpha }` 的单一无限动画（1 → 0.55 → 1，1100ms），
 *   幅度小、不闪；整个骨架只读一个 alpha，**不逐块动画**（省重组）；
 * - 封面占位的位置与真实封面**完全一致**（同 width/aspectRatio），并把它的窗口矩形
 *   回报给 [CoverTransition.reportTarget]，这样共享封面动画在骨架阶段就有终点；
 * - 骨架与真实内容用同一个 `LazyColumn` 结构，切换时不会整页重排跳动。
 */
@Composable
fun MangaDetailSkeleton(topInset: Dp, bottomLimit: Dp) {
    val tr = rememberInfiniteTransition(label = "skeleton")
    val pulse by tr.animateFloat(
        initialValue = 1f,
        targetValue = 0.55f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "skeleton-alpha",
    )
    val block = MiuixTheme.colorScheme.surfaceContainerHigh

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = pulse },
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            top = topInset + 8.dp,
            bottom = 24.dp + bottomLimit,
        ),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item(key = "sk-header") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 封面占位：尺寸与真实封面一致（共享封面动画的终点）
                Box(
                    modifier = Modifier
                        .width(CoverTransition.DETAIL_COVER_WIDTH_DP.dp)
                        .aspectRatio(CoverTransition.COVER_ASPECT)
                        .onGloballyPositioned { c ->
                            CoverTransition.reportTarget(c.boundsInWindow())
                        }
                        .clip(RoundedCornerShape(CoverTransition.DETAIL_COVER_CORNER_DP.dp))
                        .background(block),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Bar(block, width = 150.dp, height = 20.dp)   // 标题
                    Bar(block, width = 90.dp, height = 13.dp)    // 作者
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Bar(block, width = 46.dp, height = 18.dp)  // 标签 ×3
                        Bar(block, width = 46.dp, height = 18.dp)
                        Bar(block, width = 46.dp, height = 18.dp)
                    }
                    Bar(block, width = 120.dp, height = 13.dp)   // 更新状态
                }
            }
        }
        item(key = "sk-desc") {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Bar(block, width = 200.dp, height = 14.dp)   // 简介标题
                Bar(block, height = 12.dp)                   // 简介正文 ×3
                Bar(block, height = 12.dp)
                Bar(block, width = 220.dp, height = 12.dp)
            }
        }
        item(key = "sk-actions") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(3) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(block),
                    )
                }
            }
        }
        items(6) { idx ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .height(52.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(block),
            )
        }
    }
}

/** 单个占位条：宽可省略（占满），高固定。 */
@Composable
private fun Bar(color: androidx.compose.ui.graphics.Color, width: Dp? = null, height: Dp = 14.dp) {
    Box(
        modifier = (if (width != null) Modifier.width(width) else Modifier.fillMaxWidth())
            .height(height)
            .clip(RoundedCornerShape(6.dp))
            .background(color),
    )
}

/** 可省略 spacing 的占位（避免未用 import 警告）。 */
@Composable
private fun Gap(h: Dp) = Spacer(Modifier.height(h))