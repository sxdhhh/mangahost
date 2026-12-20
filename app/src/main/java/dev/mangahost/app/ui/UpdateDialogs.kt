package dev.mangahost.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mangahost.app.core.AppLog
import dev.mangahost.app.core.UpdateCenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 更新 / 公告弹窗（**Material3 风格**，用户 2026-12-20 指定）。
 *
 * ## 更新弹窗
 *  - 标题：有新版本 vN
 *  - 正文：release body（每次发 release 都要写更新内容）
 *  - 按钮三选一：
 *      「打开浏览器下载」 → 系统浏览器打开 release / apk 页面
 *      「直接下载」       → **可展开**选择源（官方源 / 镜像源），
 *                            下载中显示 **Material 波浪进度条**（LinearWavyProgressIndicator），
 *                            下载完调用系统安装器（FileProvider + ACTION_VIEW）
 *      「取消」           → 关闭
 *
 * ## 公告弹窗
 *  - 「不再提醒」（**仅在公告未更新时有效**：静音的是当前 announcement.version，
 *    版本变了会重新弹）
 *  - 「我知道了！」
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateDialog(
    release: UpdateCenter.ReleaseInfo,
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // 0 = 未开始, 1 = 下载中, 2 = 完成, 3 = 失败
    var phase by remember { mutableIntStateOf(0) }
    var progress by remember { mutableStateOf(0f) }
    var mirror by remember { mutableStateOf(true) }         // 默认镜像源（用户要求优先镜像）
    var showSourcePicker by remember { mutableStateOf(false) }
    var downloadedFile by remember { mutableStateOf<File?>(null) }
    // 触发直接下载的版本号（0=未开始）；点「开始下载」时 +1，LaunchedEffect 监听它
    var downloadVersion by remember { mutableIntStateOf(0) }

    AlertDialog(
        onDismissRequest = { if (phase != 1) onDismiss() },
        title = {
            Text(
                text = "发现新版本 ${release.tagName}",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column {
                Text(
                    text = release.body.ifBlank { "（该版本未填写更新说明）" },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                )
                if (phase == 1) {
                    Spacer(Modifier.height(16.dp))
                    // ★ Material 3 波浪进度条（determinate）
                    // 只传 4 个必备参数；其余（stroke/trackStroke/gapSize/stopSize/
                    // amplitude(lattern)/wavelength/waveSpeed）全用素材默认值。
                    // 之前传 amplitude = 6.dp 是错的（该参数是 (Float) -> Float）。
                    LinearWavyProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${(progress * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (phase == 2) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "下载完成，正在打开安装器…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (phase == 3) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "下载失败，请换一个源重试",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (showSourcePicker && phase == 0) {
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = mirror, onCheckedChange = { mirror = it })
                        Text(
                            text = if (mirror) "镜像源（ghproxy）" else "官方源（github.com）",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        },
        confirmButton = {
            when (phase) {
                0 -> Row {
                    TextButton(onClick = {
                        // 打开浏览器下载
                        val url = release.htmlUrl.ifBlank { release.apkUrl ?: return@TextButton }
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }
                        onDismiss()
                    }) { Text("打开浏览器下载") }

                    TextButton(onClick = {
                        if (!showSourcePicker) {
                            showSourcePicker = true
                        } else {
                            // 开始直接下载
                            phase = 1
                            progress = 0f
                            // LaunchedEffect 负责实际下载（见下方）
                            downloadVersion += 1
                        }
                    }) { Text(if (showSourcePicker) "开始下载" else "直接下载") }
                }
                else -> Unit
            }
        },
        dismissButton = {
            when (phase) {
                0 -> TextButton(onClick = onDismiss) { Text("取消") }
                1 -> TextButton(onClick = { /* 下载中不可取消 */ }) { Text("下载中…") }
                else -> TextButton(onClick = onDismiss) { Text("关闭") }
            }
        },
    )

    // 直接下载（阻塞 IO，不卡 UI）
    LaunchedEffect(downloadVersion) {
        if (downloadVersion == 0) return@LaunchedEffect
        val file = withContext(Dispatchers.IO) {
            UpdateCenter.downloadApk(
                ctx = context,
                release = release,
                mirror = mirror,
                onProgress = { done, total ->
                    // ★ 2026-12-20 修：onProgress 在 IO 线程回调，直接写 Compose state
                    //   在非主线程发快照会闪退/丢帧 → 切回主线程写。
                    //   另：服务器不给 Content-Length 时用 release.apkSize 兜底（否则进度条永远 0）。
                    val denom = if (total > 0) total else release.apkSize
                    if (denom > 0) {
                        val frac = (done.toFloat() / denom.toFloat()).coerceIn(0f, 1f)
                        withContext(Dispatchers.Main.immediate) { progress = frac }
                    }
                },
            )
        }
        if (file != null) {
            progress = 1f
            downloadedFile = file
            phase = 2
            // 调系统安装器
            val ok = runCatching { installApk(context, file) }.getOrDefault(false)
            AppLog.i("Update", "调用系统安装器：${if (ok) "成功" else "失败"}（${file.absolutePath}）")
        } else {
            phase = 3
        }
    }
}

/**
 * 公告弹窗（Material3）。
 *
 * 「不再提醒」的语义（用户明确）：
 *   - 点了 → 静音**当前这一版公告**（记录 version）；公告版本没变就不再弹；
 *   - 公告有更新（version 变了）→ 下次启动还会弹（shouldShowAnnouncement 判断）；
 * 「我知道了！」→ 同样记录已确认版本（不改变语义，只是关掉本次）。
 */
@Composable
fun AnnouncementDialog(
    announcement: UpdateCenter.Announcement,
    onDismiss: () -> Unit,
    onSilence: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { /* 必须点按钮 */ },
        title = {
            Text(
                text = announcement.title.ifBlank { "公告" },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Text(
                text = announcement.body,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .heightIn(max = 300.dp)
                    .verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSilence() }) { Text("不再提醒") }
        },
        dismissButton = {
            TextButton(onClick = { onDismiss() }) { Text("我知道了！") }
        },
    )
}

/** 调系统安装器（8.0+ 需 REQUEST_INSTALL_PACKAGES 权限；旧版直接也能拉起）。 */
fun installApk(context: Context, file: File): Boolean {
    // Android 8.0+ 需要「安装未知应用」权限，没有就带去授权页
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
        !context.packageManager.canRequestPackageInstalls()
    ) {
        val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        context.startActivity(i)
        return false
    }
    val uri = androidx.core.content.FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
    )
    val i = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(i)
    return true
}