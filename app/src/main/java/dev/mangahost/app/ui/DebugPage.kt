package dev.mangahost.app.ui

import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mangahost.app.BuildConfig
import dev.mangahost.app.core.AppLog
import dev.mangahost.app.core.CrashStore
import dev.mangahost.app.core.DownloadStore
import dev.mangahost.app.core.HostOrchestrator
import dev.mangahost.app.core.ImageCache
import dev.mangahost.app.core.MangaStore
import dev.mangahost.app.core.WatchSync
import dev.mangahost.app.core.WearableBridge
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.window.WindowDialog

/** 调试页：设备与版本、闪退测试（真崩）、开发操作、调试开关。 */
@Composable
fun DebugPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var pendingCrash by remember { mutableStateOf<CrashKind?>(null) }
    var msg by remember { mutableStateOf("") }
    var showBounds by remember { mutableStateOf(false) }
    var verboseLog by remember { mutableStateOf(false) }

    AppScaffold(title = "调试", onBack = onBack) { _ ->
        val topInset = LocalTopBarInset.current
        val bottomLimit = LocalScrollBottomLimit.current
        LazyColumn(
            modifier = Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = topInset + 8.dp, bottom = bottomLimit + 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        MiuixText("设备与版本", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        val ready = HostOrchestrator.state as? HostOrchestrator.State.Ready
                        val lines = listOf(
                            "版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            "设备 ${Build.MANUFACTURER} ${Build.MODEL}",
                            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                            "ABI ${Build.SUPPORTED_ABIS.joinToString(\",\")}",
                            "源 ${ready?.repoId ?: \"未启动\"} · ${ready?.localUrl ?: \"-\"}",
                            "手表 ${WearableBridge.state} · 握手 ${WatchSync.handshake}",
                            "图片缓存 ${ImageCache.diskSize(ctx) / (1024 * 1024)} MB",
                            "日志 ${AppLog.snapshot().size} 条",
                        )
                        lines.forEach {
                            MiuixText(it, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = MiuixTheme.colorScheme.onSurface)
                        }
                        Button(
                            onClick = {
                                val info = lines.joinToString("\n")
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("diag", info))
                                msg = "已复制诊断信息"
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { MiuixText("复制诊断信息", fontSize = 13.sp) }
                    }
                }
            }

            item {
                Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        MiuixText("闪退测试（会真崩溃）", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        listOf(
                            CrashKind.OOM to "触发 OOM（持续分配 4MB 数组）",
                            CrashKind.MAIN_NPE to "主线程 NPE",
                            CrashKind.BG_THROW to "后台线程未捕获异常",
                            CrashKind.ILLEGAL_STATE to "IllegalStateException",
                            CrashKind.STACK_OVERFLOW to "StackOverflow（无限递归）",
                            CrashKind.EXIT to "System.exit(1)",
                        ).forEach { (kind, label) ->
                            Button(
                                onClick = { pendingCrash = kind },
                                modifier = Modifier.fillMaxWidth(),
                            ) { MiuixText(label, fontSize = 12.sp) }
                        }
                    }
                }
            }

            item {
                Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        MiuixText("开发操作", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        val ops = listOf<Pair<String, () -> Unit>>(
                            "清空日志" to { AppLog.clear(); msg = "日志已清空" },
                            "清空图片缓存" to { ImageCache.clearDisk(ctx); msg = "图片缓存已清空" },
                            "清空下载记录（不删文件）" to { DownloadStore.clearAll(); msg = "下载记录已清空" },
                            "清空搜索历史" to { MangaStore.clearHistory(); msg = "搜索历史已清空" },
                            "写一条假崩溃到 last_crash" to { CrashStore.writeFake(ctx); msg = "已写入假崩溃" },
                            "打开崩溃守卫页" to {
                                ctx.startActivity(
                                    Intent(ctx, dev.mangahost.app.CrashGuardActivity::class.java)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                                )
                            },
                            "重拉 /config" to { msg = "（见漫画页源刷新；此处只提示）" },
                            "导出日志到 Downloads" to {
                                val txt = AppLog.snapshot().joinToString("\n") { it.line }
                                val p = CrashStore.exportToDownloads(ctx, txt, "mangahost_log_${System.currentTimeMillis()}.txt")
                                msg = if (p != null) "已导出：$p" else "导出失败"
                            },
                        )
                        ops.forEach { (label, action) ->
                            Button(onClick = action, modifier = Modifier.fillMaxWidth()) {
                                MiuixText(label, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            item {
                Column {
                    LiquidSwitchRow(
                        title = "显示布局边界",
                        checked = showBounds,
                        onCheckedChange = { showBounds = it },
                        summary = "需要重启生效",
                    )
                    LiquidSwitchRow(
                        title = "详细日志（DEBUG 级别）",
                        checked = verboseLog,
                        onCheckedChange = { verboseLog = it },
                    )
                }
            }

            if (msg.isNotEmpty()) {
                item {
                    MiuixText(msg, fontSize = 12.sp, color = MiuixTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
        }
    }

    pendingCrash?.let { kind ->
        WindowDialog(
            show = true,
            title = "闪退测试",
            summary = "这会立刻让应用崩溃，随后进入崩溃守卫页。确定继续？",
            onDismissRequest = { pendingCrash = null },
            content = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { pendingCrash = null }, modifier = Modifier.weight(1f)) {
                        MiuixText("取消", fontSize = 14.sp)
                    }
                    Button(
                        onClick = {
                            pendingCrash = null
                            triggerCrash(kind)
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) { MiuixText("确定", fontSize = 14.sp) }
                }
            },
        )
    }
}

enum class CrashKind { OOM, MAIN_NPE, BG_THROW, ILLEGAL_STATE, STACK_OVERFLOW, EXIT }

/** 真崩：全部走「未捕获异常」路径（System.exit 除外）。 */
private fun triggerCrash(kind: CrashKind) {
    when (kind) {
        CrashKind.OOM -> Thread {
            val list = ArrayList<ByteArray>()
            while (true) list.add(ByteArray(4 * 1024 * 1024))
        }.start()
        CrashKind.MAIN_NPE -> Handler(Looper.getMainLooper()).post {
            val s: String? = null
            s!!.length
        }
        CrashKind.BG_THROW -> Thread { throw RuntimeException("debug crash test") }.start()
        CrashKind.ILLEGAL_STATE -> Thread { throw IllegalStateException("debug crash test") }.start()
        CrashKind.STACK_OVERFLOW -> {
            fun recurse(): Int = recurse() + 1
            recurse()
        }
        CrashKind.EXIT -> Runtime.getRuntime().exit(1)
    }
}
