package dev.mangahost.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearWavyProgressIndicator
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
import dev.mangahost.app.core.DownloadStore
import dev.mangahost.app.core.DownloadTask
import dev.mangahost.app.core.WatchUploader
import dev.mangahost.app.core.WatchSync
import dev.mangahost.app.core.WearableBridge
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 上传到手表（2026-12-22 重构：**纯本地**）。
 *
 * 手机已下载的漫画直接传，不需要任何源，因此界面与搜索/详情页不同：
 *  - 没有「源」选择、没有「先下发源配置」；
 *  - 只显示「连接状态」+「本地已下载漫画」+「上传分辨率」+「进度」+「日志」；
 *  - 入口若指定了 comicIds 就只传这些，否则列出全部本地已下载漫画供勾选。
 */
@Composable
fun UploadPage(
    comicIds: List<String>,
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    var uploadRes by remember { mutableStateOf(WatchUploader.resolution) }
    var uploadPace by remember { mutableStateOf(WatchUploader.pace) }
    var hasCp by remember { mutableStateOf(WatchUploader.hasCheckpoint(ctx)) }
    val snap = WatchUploader.snapshot
    val logs = WatchUploader.logs
    // 本地已下载的漫画（有章节页的）
    var localBooks by remember { mutableStateOf<List<DownloadTask>>(emptyList()) }
    var picked by remember { mutableStateOf<Set<String>>(comicIds.toSet()) }
    // 线上上传（保留路径，默认关）：本地没有下载时从源拉取
    var online by remember { mutableStateOf(false) }
    var sources by remember { mutableStateOf<List<dev.mangahost.app.core.MangaSource>>(emptyList()) }
    var srcKey by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        WatchUploader.install()
        val all = DownloadStore.tasks().filter { t ->
            val dir = DownloadStore.comicDir(ctx, t.sourceKey, t.comicId)
            val ch = java.io.File(dir, "chapters")
            ch.isDirectory && (ch.listFiles()?.any { it.isDirectory } == true)
        }
        localBooks = all
        // 入口没指定 → 默认全选（用户可直接点开始）
        if (comicIds.isEmpty()) picked = all.map { it.comicId }.toSet()
    }
    LaunchedEffect(online) {
        if (!online || sources.isNotEmpty()) return@LaunchedEffect
        val base = (dev.mangahost.app.core.HostOrchestrator.state as? dev.mangahost.app.core.HostOrchestrator.State.Ready)?.localUrl
        val list = if (base != null) dev.mangahost.app.core.MangaSourceLoader.load(base) else null
        sources = list ?: emptyList()
        if (srcKey.isEmpty()) srcKey = sources.firstOrNull()?.key ?: ""
    }
    val targets = remember(localBooks, picked) {
        localBooks.filter { it.comicId in picked }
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
            // 本地已下载漫画（勾选）
            item {
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        MiuixText("本地已下载漫画（${localBooks.size}）", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        if (localBooks.isEmpty()) {
                            MiuixText(
                                "还没有下载好的漫画。先去下载页下载，再回来上传。",
                                fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        } else {
                            MiuixText(
                                "点一下选中/取消（已选 ${targets.size} 本）",
                                fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
            }
            items(localBooks.size, key = { idx -> localBooks[idx].sourceKey + "/" + localBooks[idx].comicId }) { idx ->
                val t = localBooks[idx]
                val on = t.comicId in picked
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            MiuixText(t.name.ifBlank { t.comicId }, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            MiuixText(
                                "${t.doneChapters}/${t.totalChapters} 章 · ${t.donePages}/${t.totalPages} 页",
                                fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                        TextButton(
                            text = if (on) "已选" else "选择",
                            onClick = {
                                picked = if (on) picked - t.comicId else picked + t.comicId
                            },
                        )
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
                        summary = when (uploadRes) {
                            WatchUploader.Resolution.FOLLOW_WATCH ->
                                "跟随手表 · 宽 ${WatchSync.watchImageSize}px / q${WatchSync.watchImageQuality}"
                            WatchUploader.Resolution.ORIGINAL -> "原图 · 不缩放"
                            else -> uploadRes.label + " · 宽 ${uploadRes.widthPx}px / q${uploadRes.quality}"
                        },
                        onSelectedIndexChange = { idx ->
                            uploadRes = WatchUploader.Resolution.entries[idx]
                            WatchUploader.resolution = uploadRes
                        },
                    )
                }
            }
            // 上传节流（手表写盘无背压，必须限速）
            item {
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
                    OverlayDropdownPreference(
                        items = WatchUploader.Pace.entries.map { it.label },
                        selectedIndex = uploadPace.ordinal,
                        title = "上传节流",
                        summary = uploadPace.label + " · 页末再停 ${uploadPace.pageGapMs}ms",
                        onSelectedIndexChange = { i2 ->
                            uploadPace = WatchUploader.Pace.entries[i2]
                            WatchUploader.pace = uploadPace
                        },
                    )
                }
            }
            // 线上上传（保留路径，默认关）
            item {
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                MiuixText("线上上传（从源拉取）", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                MiuixText(
                                    if (online) "本地没有的页会从源拉取（需要源可用）"
                                    else "默认关闭：只用手机已下载的本地文件",
                                    fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                            TextButton(
                                text = if (online) "已开启" else "已关闭",
                                onClick = { online = !online },
                            )
                        }
                        if (online) {
                            if (sources.isEmpty()) {
                                MiuixText(
                                    "没有可用源（先在主页面启动一个源）",
                                    fontSize = 12.sp, color = MiuixTheme.colorScheme.error,
                                )
                            } else {
                                OverlayDropdownPreference(
                                    items = sources.map { it.name },
                                    selectedIndex = sources.indexOfFirst { it.key == srcKey }.coerceAtLeast(0),
                                    title = "线上源",
                                    summary = sources.firstOrNull { it.key == srcKey }?.name ?: srcKey,
                                    onSelectedIndexChange = { idx ->
                                        sources.getOrNull(idx)?.let { srcKey = it.key }
                                    },
                                )
                            }
                        }
                    }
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
                                MiuixText("上次上传未完成", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                MiuixText(
                                    "手表端暂存目录在重启/取消后会被清，再点开始将整本重传",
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
                        if (snap.windowed || snap.imageWidth > 0) {
                            MiuixText(
                                text = (if (snap.windowed) "滑窗 window=${snap.window}" else "逐片停等") +
                                    " · 压缩 ${if (snap.imageWidth > 0) "宽${snap.imageWidth}px" else "原图"}/q${snap.imageQuality}" +
                                    (if (snap.paceLabel.isNotBlank()) " · ${snap.paceLabel}" else ""),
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
                            if (!snap.running && targets.isNotEmpty()) {
                                val src = sources.firstOrNull { it.key == srcKey }
                                WatchUploader.start(
                                    ctx, targets.map { it.comicId },
                                    uploadSource = false,
                                    online = online && src != null,
                                    src = src,
                                )
                                hasCp = WatchUploader.hasCheckpoint(ctx)
                            }
                        },
                        modifier = Modifier.weight(1f).height(48.dp),
                        enabled = !snap.running && targets.isNotEmpty(),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) { MiuixText("开始上传（${targets.size} 本）", fontSize = 14.sp) }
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
}