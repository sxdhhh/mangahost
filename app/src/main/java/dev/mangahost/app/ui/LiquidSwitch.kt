package dev.mangahost.app.ui

import androidx.compose.runtime.Composable
import com.kyant.backdrop.Backdrop
import dev.mangahost.app.ui.glass.kyant.LiquidToggle
import dev.mangahost.app.ui.glass.kyant.rememberPageBackdropOrFallback
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 开关行 —— **kyant 液态玻璃开关**（Praxis `MiuixSwitchWidget` 同款）。
 *
 * 用户要求「开关要 kyant 的那种开关」：不是 miuix 扁平滑块，而是
 * `dev.mangahost.app.ui.glass.kyant.LiquidToggle`（静止透亮、按下出现
 * 模糊/折射/高光/内阴影，可拖拽带弹簧挤压）。
 *
 * 采样源用 `rememberPageBackdropOrFallback(surface)`：页面提供了
 * `LocalKyantBackdrop` 就折射真实内容，没有就回退纯色（不会变黑块）。
 * 低版本（`GlassBackend.useLowPipeline`）`LiquidToggle` 内部自动走
 * `LowLiquidToggle` 的 CPU 管线。
 */
@Composable
fun LiquidSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    summary: String? = null,
    enabled: Boolean = true,
    backdrop: Backdrop? = null,
) {
    val toggleAction = {
        if (enabled) onCheckedChange(!checked)
    }
    val toggleBackdrop = backdrop ?: rememberPageBackdropOrFallback(MiuixTheme.colorScheme.surface)
    BasicComponent(
        title = title,
        summary = summary,
        enabled = enabled,
        onClick = toggleAction,
        endActions = {
            LiquidToggle(
                selected = { checked },
                onSelect = onCheckedChange,
                backdrop = toggleBackdrop,
                enabled = enabled,
            )
        },
    )
}
