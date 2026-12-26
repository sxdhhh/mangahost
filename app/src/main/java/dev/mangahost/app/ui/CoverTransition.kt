package dev.mangahost.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

/**
 * 漫画卡片 → 详情页 的**共享元素**转场状态（唯一进度源）。
 *
 * 旧实现的问题：用 `NavTransition` 把整页从卡片矩形放大 + 另用 Compose
 * `sharedElement` 单独动封面 —— 两套动画各跑各的，封面和容器对不上，
 * 而且整页缩放会把标题/章节一起压扁（看起来像"缩小版截图"）。
 *
 * 新实现：**一个 [Animatable] 进度 p（0=卡片原位，1=详情页就位）**，
 * 四层全部读同一个 p：
 *  1. 容器（详情页 surface 圆角矩形）—— 卡片矩形 → 全屏        [containerEase]
 *  2. 封面图片（覆盖层）—— 卡片封面矩形 → 详情页封面矩形         [containerEase]
 *  3. 背景（首页）—— 模糊 + 暗化 + 轻微缩小                     [containerEase]
 *  4. 详情页内容 —— alpha 淡入，封面与覆盖层在末尾交叉交接        [pageAlpha / coverHandoff]
 *
 * 所有读 p 的地方都在 `graphicsLayer { }` / `Canvas { }`（绘制期）里读，
 * 所以逐帧动画**零重组**。
 */
object CoverTransition {
    /** 展开时长（ms）。 */
    const val ENTER_MS = 460

    /** 收起时长（ms）。 */
    const val REVERSE_MS = 320

    /** 展开曲线：强调减速（easeInOutCubicEmphasized 近似）。 */
    val EnterEasing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** 收起曲线：easeInOutCubic。 */
    val ReverseEasing: Easing = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)

    /** 卡片圆角（px 由调用方换算）。 */
    const val CARD_CORNER_DP = 12f

    /** 详情页封面圆角（dp）。 */
    const val DETAIL_COVER_CORNER_DP = 12f

    /** 详情页封面宽度（dp，与 MangaDetailPage 里 `width(120.dp)` 一致）。 */
    const val DETAIL_COVER_WIDTH_DP = 120f

    /** 卡片/详情封面宽高比（与 `aspectRatio(0.75f)` 一致）。 */
    const val COVER_ASPECT = 0.75f

    /**
     * 点击卡片时记录的锚点。
     *
     * @param card 整张卡片（封面 + 标题）在**窗口**中的 px 矩形（容器动画起点）
     * @param cover 卡片封面图片在**窗口**中的 px 矩形（共享图片动画起点）
     */
    data class Anchor(
        val comicId: String,
        val coverUrl: String,
        val card: Rect,
        val cover: Rect,
        /** 源 key：用于找本地已下载的封面（离线时优先本地）。 */
        val sourceKey: String = "",
    )

    /** 当前正在做共享元素动画的卡片锚点；null = 不在动画中。 */
    var anchor: Anchor? by mutableStateOf(null)

    /** 详情页封面（布局完成后回报的窗口 px 矩形）—— 共享图片动画终点。 */
    var target: Rect? by mutableStateOf(null)

    /** 唯一进度源；由 MangahostShell 创建并绑定。 */
    var anim: Animatable<Float, AnimationVector1D>? = null

    /** 当前进度（0..1）。**只在绘制期读**（graphicsLayer / Canvas）以免逐帧重组。 */
    val progress: Float get() = anim?.value ?: 0f

    fun bind(a: Animatable<Float, AnimationVector1D>) {
        anim = a
    }

    /** 窗口尺寸（px），由 Shell 下发；用于把屏幕外的锚点夹回可见区。 */
    var windowSize: Size = Size.Zero

    /** 详情页封面报回自己的窗口矩形（布局完成后一帧）。 */
    fun reportTarget(r: Rect) {
        if (anchor != null && r.width > 0f && r.height > 0f) target = r
    }

    /** 动画进行中（用于挡连点）：anchor 存在且进度未走完。 */
    val busy: Boolean
        get() {
            val a = anchor ?: return false
            val v = anim?.value ?: 0f
            return v > 0.02f && v < 0.999f && a.comicId.isNotEmpty()
        }

    /**
     * 记录起点。若原始卡片已滚出屏幕（部分或全部不可见），把锚点**夹回可见区**，
     * 否则动画会从一个屏幕外的位置飞进来（用户看不到起点，像凭空冒出）。
     */
    fun beginAnchor(a: Anchor) {
        val w = windowSize.width
        val h = windowSize.height
        anchor = if (w > 0f && h > 0f) {
            a.copy(card = clampRect(a.card, w, h), cover = clampRect(a.cover, w, h))
        } else a
        target = null
    }

    /** 把矩形夹进窗口；若完全在屏幕外则贴到最近边缘（保留尺寸，避免 0 尺寸退化）。 */
    private fun clampRect(r: Rect, w: Float, h: Float): Rect {
        val left = r.left.coerceIn(0f, w)
        val top = r.top.coerceIn(0f, h)
        val width = r.width.coerceAtMost(w)
        val height = r.height.coerceAtMost(h)
        val l = left.coerceAtMost(w - width).coerceAtLeast(0f)
        val t = top.coerceAtMost(h - height).coerceAtLeast(0f)
        return Rect(l, t, l + width, t + height)
    }

    fun clear() {
        anchor = null
        target = null
    }

    // ───────────────────────── 曲线（四层共用，保证同一条时间线） ─────────────────────────

    /** 0..1 → 0..1，区间外夹住。 */
    private fun interval(t0: Float, t1: Float, easing: Easing): (Float) -> Float = { x ->
        val t = ((x - t0) / (t1 - t0)).coerceIn(0f, 1f)
        easing.transform(t)
    }

    /** 平滑阶梯（区间内 easeInOut）。 */
    private fun smooth(t0: Float, t1: Float): (Float) -> Float = { x ->
        val t = ((x - t0) / (t1 - t0)).coerceIn(0f, 1f)
        t * t * (3f - 2f * t)
    }

    /**
     * 容器 / 封面位置：p 在 [0, 0.78] 内走完（这里只做线性重映射）。
     *
     * 方向曲线（展开强调减速 / 收起 easeInOutCubic）交给驱动 p 的 tween，
     * 这样「一个进度 + 一条曲线」，不会出现两层 easing 叠加。
     */
    private val containerCurve = interval(0f, 0.78f, LinearEasing)

    /** 详情页整体淡入：p 在 [0.52, 0.86]。 */
    private val pageCurve = smooth(0.52f, 0.86f)

    /** 封面交接（覆盖层 → 详情页内封面）：p 在 [0.88, 1.0]。 */
    private val coverCurve = smooth(0.88f, 1f)

    /** 容器/封面插值进度。 */
    fun containerEase(p: Float): Float = containerCurve(p)

    /** 详情页整体透明度（1 = 完全显示）。 */
    fun pageAlpha(p: Float): Float = pageCurve(p)

    /** 详情页内封面的透明度（0 → 1，与覆盖层交叉）。 */
    fun coverHandoff(p: Float): Float = coverCurve(p)
}
