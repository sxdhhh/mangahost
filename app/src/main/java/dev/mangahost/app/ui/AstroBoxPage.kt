package dev.mangahost.app.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mangahost.app.core.AstroBoxApi
import dev.mangahost.app.core.UpdateCenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.CardDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 设置 → 连接 AstroBox / 安装自签 RPK（独立下级页，走 `AppScaffold` 渐变模糊顶栏 + 返回转场）。
 *
 * 地址不填就用默认 `http://127.0.0.1:10721`。
 * 流程：开始配对（AstroBox 里允许）→ 拉设备 → 选 RPK → 上传 + 入队 + 启动队列（轮询进度）。
 */
@Composable
fun AstroBoxPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    AstroBoxApi.init(context)

    var baseInput by remember { mutableStateOf("") }
    var pickedFile by remember { mutableStateOf<java.io.File?>(null) }
    val phase = AstroBoxApi.phase
    val msg = AstroBoxApi.phaseMessage
    val devices = AstroBoxApi.devices
    val queueMsg = AstroBoxApi.queueMessage
    val queueProgress = AstroBoxApi.queueProgress
    val queueRunning = AstroBoxApi.queueRunning

    // 从 GitHub release 拉取自签 RPK（CI 构建的产物）
    var rpkDownloading by remember { mutableStateOf(false) }
    var rpkProgress by remember { mutableStateOf(0f) }
    var rpkStatus by remember { mutableStateOf("") }
    // 镜像下载：默认开；关掉就走 GitHub 官方（官方不通时可开镜像）
    var rpkMirror by remember { mutableStateOf(true) }

    // 选 RPK 文件 → 复制到 App 私有 cache（需要真实路径才能 multipart 上传）
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            pickedFile = copyUriToCache(context, uri)
        }
    }

    AppScaffold(
        title = "连接 AstroBox",
        onBack = onBack,
    ) { _ ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(
                top = LocalTopBarInset.current,
                bottom = 24.dp + LocalScrollBottomLimit.current,
            ),
        ) {
            item {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // 地址
                    Card(colors = CardDefaults.defaultColors()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            MiuixText("AstroBox 本地 API 地址", fontSize = 14.sp)
                            TextField(
                                value = baseInput,
                                onValueChange = { baseInput = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = AstroBoxApi.DEFAULT_BASE,
                            )
                            MiuixText(
                                "留空 = 使用默认 ${AstroBoxApi.DEFAULT_BASE}。AstroBox 需在后台运行。",
                                fontSize = 12.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                            Button(
                                onClick = {
                                    AstroBoxApi.setBaseUrl(baseInput)
                                    scope.launch { AstroBoxApi.refreshDevices() }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { MiuixText("保存并拉取设备", fontSize = 14.sp) }
                        }
                    }
                    // 配对
                    Card(colors = CardDefaults.defaultColors()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                                MiuixText("配对状态", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                MiuixText(
                                    text = when (phase) {
                                        AstroBoxApi.Phase.PAIRED -> "已配对"
                                        AstroBoxApi.Phase.WAITING_APPROVAL -> "等待允许"
                                        AstroBoxApi.Phase.ERROR -> "错误"
                                        else -> "未配对"
                                    },
                                    fontSize = 13.sp,
                                    color = if (phase == AstroBoxApi.Phase.PAIRED) MiuixTheme.colorScheme.primary
                                    else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                            MiuixText(msg, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                            Button(
                                onClick = {
                                    AstroBoxApi.setBaseUrl(baseInput)
                                    scope.launch {
                                        // 配对失败时不要再去 refreshDevices：它会用
                                        // 「拉设备失败：HTTP 0」把配对真正的失败原因盖掉
                                        if (AstroBoxApi.startPairing()) AstroBoxApi.refreshDevices()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = phase != AstroBoxApi.Phase.WAITING_APPROVAL,
                                colors = ButtonDefaults.buttonColorsPrimary(),
                            ) { MiuixText("开始配对（在 AstroBox 里点允许）", fontSize = 14.sp) }
                        }
                    }
                    // 设备
                    if (devices.isNotEmpty()) {
                        Card(colors = CardDefaults.defaultColors()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                MiuixText("设备", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                devices.forEach { d ->
                                    MiuixText(
                                        "${d.name}（${d.state}）· ${d.kind}",
                                        fontSize = 13.sp,
                                    )
                                    MiuixText(
                                        "ID ${d.id}",
                                        fontSize = 11.sp,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    )
                                }
                            }
                        }
                    }
                    // 安装自签 RPK
                    Card(colors = CardDefaults.defaultColors()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            MiuixText("安装自签 RPK", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            MiuixText(
                                "选一个与你 APK 同证书签名的 .rpk，经 AstroBox 本地 API 安装到已连接的手表。",
                                fontSize = 12.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                            // 从 GitHub release 拉取 CI 构建的自签 RPK（镜像优先、SHA-256 校验）
                            Button(
                                onClick = {
                                    if (rpkDownloading) return@Button
                                    rpkDownloading = true
                                    rpkProgress = 0f
                                    rpkStatus = "检查最新 Release…"
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) { UpdateCenter.check() }
                                        val release = (result as? UpdateCenter.Result.Available)?.release
                                        if (release?.rpkUrl == null) {
                                            rpkDownloading = false
                                            rpkStatus = "没找到 RPK 资产（最新 Release 还没包含，或网络失败）"
                                            return@launch
                                        }
                                        rpkStatus = "下载中：${release.tagName} · ${release.rpkSize} B"
                                        val file = withContext(Dispatchers.IO) {
                                            UpdateCenter.downloadRpk(
                                                ctx = context,
                                                release = release,
                                                mirror = rpkMirror,
                                                onProgress = { done, total ->
                                                    val denom = if (total > 0) total else release.rpkSize
                                                    if (denom > 0) {
                                                        withContext(Dispatchers.Main.immediate) {
                                                            rpkProgress = (done.toFloat() / denom.toFloat()).coerceIn(0f, 1f)
                                                        }
                                                    }
                                                },
                                            )
                                        }
                                        rpkDownloading = false
                                        if (file != null) {
                                            rpkProgress = 1f
                                            pickedFile = file
                                            rpkStatus = "已下载并校验：${file.name}（${file.length()} B）"
                                        } else {
                                            rpkStatus = "下载失败"
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !rpkDownloading,
                            ) { MiuixText(if (rpkDownloading) "正在拉取 RPK…" else "从 Release 拉取最新 RPK", fontSize = 14.sp) }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    state = if (rpkMirror) ToggleableState.On else ToggleableState.Off,
                                    onClick = { rpkMirror = !rpkMirror },
                                )
                                MiuixText(
                                    text = if (rpkMirror) "镜像下载（ghproxy.io 优先）"
                                    else "官方下载（github.com）",
                                    fontSize = 13.sp,
                                )
                            }
                            if (rpkDownloading) {
                                LinearWavyProgressIndicator(
                                    progress = { rpkProgress },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (rpkStatus.isNotEmpty()) {
                                MiuixText(
                                    rpkStatus,
                                    fontSize = 12.sp,
                                    color = if (rpkStatus.startsWith("下载失败") || rpkStatus.startsWith("没找到"))
                                        MiuixTheme.colorScheme.error
                                    else
                                        MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                            Button(
                                onClick = { picker.launch("*/*") },
                                modifier = Modifier.fillMaxWidth(),
                            ) { MiuixText(if (pickedFile == null) "选择 RPK 文件" else "已选：${pickedFile!!.name}", fontSize = 14.sp) }
                            val target = devices.firstOrNull { it.state.equals("connected", ignoreCase = true) }
                            Button(
                                onClick = {
                                    val f = pickedFile ?: return@Button
                                    val d = target ?: return@Button
                                    scope.launch { AstroBoxApi.uploadAndInstall(d.id, f) }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = pickedFile != null && target != null && !queueRunning,
                                colors = ButtonDefaults.buttonColorsPrimary(),
                            ) { MiuixText("上传并安装到手表", fontSize = 14.sp) }
                            if (queueMsg.isNotEmpty()) {
                                MiuixText(queueMsg, fontSize = 12.sp)
                            }
                            if (queueRunning) {
                                LinearWavyProgressIndicator(
                                    progress = { queueProgress },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (target == null && devices.isNotEmpty()) {
                                MiuixText(
                                    "当前没有 connected 状态的设备，先在 AstroBox 连接手表。",
                                    fontSize = 12.sp,
                                    color = MiuixTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

private fun copyUriToCache(context: Context, uri: Uri): java.io.File? {
    return runCatching {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "upload.rpk"
        val dir = java.io.File(context.cacheDir, "astroupload").apply { mkdirs() }
        val out = java.io.File(dir, name.substringAfterLast('/'))
        context.contentResolver.openInputStream(uri)?.use { ins ->
            out.outputStream().use { outs -> ins.copyTo(outs) }
        }
        out
    }.getOrNull()
}
