package dev.mangahost.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mangahost.app.core.AppLog
import dev.mangahost.app.core.HostOrchestrator
import dev.mangahost.app.core.MangaSource
import dev.mangahost.app.core.MangaSourceLoader
import dev.mangahost.app.core.WatchUploader
import dev.mangahost.app.core.WearableBridge
import dev.mangahost.app.core.WatchSync
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * 上传到手表（bandcomic `import_comic_*` 原版协议，不改 bandcomic）。
 *
 * 连接状态 / 源（可切换）/ 将上传清单 /「先下发源配置再上传」Kyant 开关 /
 * 进度 / 开始-取消 / 上传日志。
 */
@Composable
fun UploadPage(
    comicIds: List<String>,
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    var sources by remember { mutableStateOf<List<MangaSource>>(emptyList()) }
    var currentKey by remember { mutableStateOf("") }
    var uploadSource by remember { mutableStateOf(true) }
    var showPicker by remember { mutableStateOf(false) }
    var uploadRes by remember { mutableStateOf(WatchUploader.resolution) }
    var hasCp by remember { mutableStateOf(WatchUploader.hasCheckpoint(ctx)) }
    val snap = WatchUploader.snapshot
    val logs = WatchUploader.logs

    LaunchedEffect(Unit) {
        WatchUploader.install()
        val base = (HostOrchestrator.state as? HostOrchestrator.State.Ready)?.localUrl
        val list = if (base != null) MangaSourceLoader.load(base) else null
        sources = list ?: emptyList()
        if (currentKey.isEmpty()) currentKey = sources.firstOrNull()?.key ?: ""
    }

    AppScaffold(title = "上传到手表", onBack = onBack) { _ ->
        val topInset = LocalTopBarInset.current
        val bottomLimit = LocalScrollBottomLimit.current
        LazyColumn(
            modifier = Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = topInset + 8.dp, bottom = bottomLimit + 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 连接状态
            item {
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        MiuixText("连接状态", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        val st = WearableBridge.state
                        val (label, color) = when {
                            st == WearableBridge.ConnState.READY && WatchSync.handshake == WatchSync.Handshake.READY -> "已连接 · 已握手" to MiuixTheme.colorScheme.primary
                            st == WearableBridge.ConnState.READY -> "已连接（未握手）" to MiuixTheme.colorScheme.onSurface
                            else -> "未连接" to MiuixTheme.colorScheme.error
                        }
                        MiuixText(label, fontSize = 13.sp, color = color)
                        MiuixText(WatchSync.handshakeMessage, fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    }
                }
            }
            // 源
            item {
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            MiuixText("源", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            MiuixText(
                                text = sources.firstOrNull { it.key == currentKey }?.name ?: currentKey.ifEmpty { "（无）" },
                                fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                        TextButton(
                            text = "切换源",
                            onClick = { showPicker = true },
                            enabled = sources.size > 1,
                        )
                    }
                }
            }
            // 将上传清单
            item {
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        MiuixText("将上传 ${comicIds.size} 本", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        comicIds.forEach { id ->
                            MiuixText("· $id", fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        }
                    }
                }
            }
            // 上传分辨率
            item {
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
                    OverlayDropdownPreference(
                        items = WatchUploader.Resolution.entries.map { it.label },
                        selectedIndex = uploadRes.ordinal,
                        title = "上传分辨率",
                        summary = uploadRes.label + (uploadRes.widthPx?.let { " · 宽 ${it}px" } ?: " · 不缩放"),
                        onSelectedIndexChange = { idx ->
                            uploadRes = WatchUploader.Resolution.entries[idx]
                            WatchUploader.resolution = uploadRes
                        },
                    )
                }
            }
            // 断点续传
            if (hasCp) {
                item {
                    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                MiuixText("存在未完成的上传", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                MiuixText(
                                    "再点开始上传将从断点继续，只补未传的页",
                                    fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                            TextButton(text = "清除断点", onClick = {
                                WatchUploader.clearCheckpoint(ctx)
                                hasCp = false
                            })
                        }
                    }
                }
            }
            // 先下发源配置
            item {
                LiquidSwitchRow(
                    title = "先下发源配置再上传",
                    checked = uploadSource,
                    onCheckedChange = { uploadSource = it },
                    summary = "调用 WatchSync.sendSelectedSources() 把当前源发给手表",
                )
            }
            // 进度
            item {
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        MiuixText(
                            text = if (snap.running) "上传中：${snap.title}" else if (snap.finished) "已结束" else "未开始",
                            fontSize = 14.sp, fontWeight = FontWeight.Medium,
                        )
                        LinearWavyProgressIndicator(
                            progress = { if (snap.totalPages > 0) snap.donePages.toFloat() / snap.totalPages else 0f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        MiuixText(
                            text = "本 ${snap.doneBooks}/${snap.totalBooks}  ·  页 ${snap.donePages}/${snap.totalPages}",
                            fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        if (snap.resumedPages > 0) {
                            MiuixText(
                                text = "续传：已跳过 ${snap.resumedPages} 页",
                                fontSize = 11.sp, color = MiuixTheme.colorScheme.primary,
                            )
                        }
                        snap.error?.let {
                            MiuixText("错误：$it", fontSize = 12.sp, color = MiuixTheme.colorScheme.error)
                        }
                    }
                }
            }
            // 开始 / 取消
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            val src = sources.firstOrNull { it.key == currentKey }
                            if (src != null && !snap.running) {
                                WatchUploader.start(ctx, src, comicIds, uploadSource)
                                hasCp = WatchUploader.hasCheckpoint(ctx)
                            }
                        },
                        modifier = Modifier.weight(1f).height(48.dp),
                        enabled = !snap.running && sources.isNotEmpty(),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) { MiuixText("开始上传", fontSize = 14.sp) }
                    if (snap.running) {
                        Button(
                            onClick = { WatchUploader.cancel() },
                            modifier = Modifier.weight(1f).height(48.dp),
                        ) { MiuixText("取消上传", fontSize = 14.sp) }
                    }
                }
            }
            // 上传日志
            if (logs.isNotEmpty()) {
                item {
                    MiuixText(
                        "上传日志", fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                items(logs.size) { idx ->
                    MiuixText(
                        text = logs[idx],
                        fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
        }
    }

    AppDialog(
        visible = showPicker,
        title = "选择源",
        onDismissRequest = { showPicker = false },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            sources.forEach { s ->
                Button(
                    onClick = { currentKey = s.key; showPicker = false },
                    modifier = Modifier.fillMaxWidth(),
                    colors = if (s.key == currentKey) ButtonDefaults.buttonColorsPrimary() else ButtonDefaults.buttonColors(),
                ) { MiuixText(s.name, fontSize = 14.sp) }
            }
        }
    }
}
