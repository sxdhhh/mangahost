package dev.mangahost.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * 带「有始有终」进出场动画的 miuix WindowDialog 包装。
 *
 * miuix 的 [WindowDialog] 自己管进出场动画（show 由 true→false 时在内部播 260ms 收起动画，
 * 播完才回调 `onDismissFinished`）。但如果调用方写成 `if (x != null) { WindowDialog(show = true) }`，
 * 状态一置空组件就直接从组合里消失，退出动画来不及播 —— 表现就是「点取消瞬间没了」。
 *
 * 正确用法：**始终调用本组件**，用 [visible] 控制显隐：
 * ```
 * AppDialog(visible = pending != null, onDismissRequest = { pending = null }) { ... }
 * ```
 * - visible=true → show=true（进场动画）
 * - visible=false → show=false，等内部退出动画播完、`onDismissFinished` 回调后再卸载
 * - 点空白 / 系统返回 → miuix 内部都会走 `onDismissRequest`，调用方只需把可见状态置 false
 */
@Composable
fun AppDialog(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    title: String? = null,
    summary: String? = null,
    content: @Composable () -> Unit,
) {
    // mounted：当前是否仍要把 WindowDialog 留在组合里（包括正在播退出动画的那 260ms）。
    var mounted by remember { mutableStateOf(visible) }
    LaunchedEffect(visible) { if (visible) mounted = true }
    if (!mounted) return

    WindowDialog(
        show = visible,
        title = title,
        summary = summary,
        onDismissRequest = onDismissRequest,
        onDismissFinished = { mounted = false },
        content = content,
    )
}
