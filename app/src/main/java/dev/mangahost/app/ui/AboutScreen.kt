package dev.mangahost.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.mangahost.app.core.UpdateCenter
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * 「关于」对话框（**miuix 风格**）—— 右上角「关于」入口点击后显示。
 *
 * 2026-12-20：全站弹窗统一改为 miuix（`WindowDialog`），不再用 Material3 AlertDialog。
 *
 * 内容（用户 2026-12-20 指定）：
 *  - 应用名 / 版本
 *  - 作者：sxd
 *  - 仓库：sxdhhh/mangahost（可点开浏览器）
 *  - 交流群：977837130
 */
@Composable
fun AboutDialog(
    versionName: String,
    show: Boolean = true,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    WindowDialog(
        show = show,
        title = "关于 MangaHost",
        onDismissRequest = onDismiss,
        onDismissFinished = onDismiss,
        content = {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AboutRow("版本", versionName)
                AboutRow("作者", "sxd")
                AboutRow("仓库", "github.com/${UpdateCenter.OWNER}/${UpdateCenter.REPO}")
                AboutRow("交流群", "977837130")
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "本地漫画源宿主：内置 Node / Python 运行时 + Cloudflare 隧道。",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val url = "https://github.com/${UpdateCenter.OWNER}/${UpdateCenter.REPO}"
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            }
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) { Text("打开仓库") }
                    TextButton(
                        text = "关闭",
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
    )
}

@Composable
private fun AboutRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Text(
            text = value,
            style = MiuixTheme.textStyles.body2.copy(fontFamily = FontFamily.Monospace),
            color = MiuixTheme.colorScheme.onSurface,
        )
    }
}