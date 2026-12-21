package dev.mangahost.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect

/**
 * 卡片 → 详情 的「容器展开」起点（Hyper-PiliPlus style）。
 *
 * 点击卡片时把卡片在窗口里的 px 矩形存进来，NavTransition 用它把新页从卡片位置
 * 放大到整屏（返回时反向缩回卡片）。
 */
object CardAnchor {
    var rect: Rect? by mutableStateOf(null)

    fun set(rect: Rect) {
        this.rect = rect
    }

    fun clear() {
        rect = null
    }
}
