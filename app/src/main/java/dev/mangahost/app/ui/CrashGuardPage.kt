package dev.mangahost.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mangahost.app.core.AppLog
import dev.mangahost.app.core.CrashStore
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 崩溃守卫页：读 [CrashStore] 的 last_crash.txt 并展示。
 *
 * 只在 [CrashGuardActivity]（真的崩溃后）里显示；正常启动**不**进本页。
 * 按钮：复制日志 / 保存到本地（Downloads）/ 清空并退出。
 */
@Composable
fun CrashGuardPage(onExit: () -> Unit) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val text = remember { CrashStore.readLast(ctx) }
    val logTail = remember { AppLog.snapshot().takeLast(40) }
    var savedMsg by remember { mutableStateOf("") }

    val summaryLines = remember(text) {
        text.lineSequence().filter { it.startsWith("time:") || it.startsWith("device:") || it.startsWith("exception:") || it.startsWith("thread:") }.toList()
    }
    val stackText = remember(text) {
        val i = text.indexOf("stack:")
        val j = text.indexOf("AppLog tail:")
        if (i >= 0) text.substring(i + 7, if (j > i) j else text.length).trim() else text
    }

    AppScaffold(title = "上次闪退", onBack = onExit) { _ ->
        val topInset = LocalTopBarInset.current
        val bottomLimit = LocalScrollBottomLimit.current
        LazyColumn(
            modifier = Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = topInset + 8.dp, bottom = bottomLimit + 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    colors = CardDefaults.defaultColors(),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        MiuixText("崩溃摘要", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        if (summaryLines.isEmpty()) {
                            MiuixText("没有崩溃记录", fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        } else {
                            summaryLines.forEach { line ->
                                MiuixText(
                                    text = line,
                                    fontSize = 12.sp,
                                    color = MiuixTheme.colorScheme.onSurface,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }
            }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    colors = CardDefaults.defaultColors(),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        MiuixText("堆栈（可横向滚动）", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 240.dp)
                                .horizontalScroll(rememberScrollState())
                                .clip(RoundedCornerShape(8.dp))
                                .background(MiuixTheme.colorScheme.surfaceContainer)
                                .padding(8.dp),
                        ) {
                            SelectionContainer {
                                MiuixText(
                                    text = stackText.ifEmpty { "（空）" },
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MiuixTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    colors = CardDefaults.defaultColors(),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        MiuixText("普通日志尾部", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        logTail.takeLast(20).forEach { e ->
                            MiuixText(
                                text = e.line,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
            }
            if (savedMsg.isNotEmpty()) {
                item {
                    MiuixText(
                        savedMsg,
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(onClick = {
                        clip.setText(AnnotatedString(text))
                        savedMsg = "已复制到剪贴板"
                    }, modifier = Modifier.weight(1f)) { MiuixText("复制日志", fontSize = 13.sp) }
                    Button(onClick = {
                        val name = "mangahost_crash_${System.currentTimeMillis()}.txt"
                        val path = CrashStore.exportToDownloads(ctx, text, name)
                        savedMsg = if (path != null) "已保存：$path" else "保存失败"
                    }, modifier = Modifier.weight(1f)) { MiuixText("保存到本地", fontSize = 13.sp) }
                    Button(
                        onClick = {
                            CrashStore.clearLast(ctx)
                            onExit()
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            color = MiuixTheme.colorScheme.error,
                            contentColor = MiuixTheme.colorScheme.onError,
                        ),
                    ) { MiuixText("清空并退出", fontSize = 13.sp) }
                }
            }
        }
    }
}
