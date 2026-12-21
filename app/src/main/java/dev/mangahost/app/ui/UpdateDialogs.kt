package dev.mangahost.app.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Base64
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mangahost.app.core.AppLog
import dev.mangahost.app.core.UpdateCenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import java.io.File

/**
 * 更新 / 公告弹窗 —— **miuix 风格**（用户 2026-12-20：「弹窗也改成 miuix 样式」）。
 *
 * 换掉了上一版的 Material3 `AlertDialog`：它与全站 miuix 控件是两套视觉。
 * 用 miuix 的 `WindowDialog`（窗口级，不依赖 MiuixPopupHost，任意位置可显示）。
 *
 * ## 更新弹窗
 *  - 标题：发现新版本 vN
 *  - 正文：release body（每次发布都要写更新内容）
 *  - 按钮：
 *      「打开浏览器下载」 → 系统浏览器打开 release 页
 *      「直接下载」       → 展开选源（镜像 / 官方）→ 开始下载
 *                            下载中显示 Material3 波浪进度条
 *                            完成后调系统安装器
 *  - ★ 下载完成但安装器未成功拉起时保留 **「点我重试」**（用户要求 2026-12-20）
 *    （典型情形：当时没有「安装未知应用」权限 → 被带去授权页，回来后可重试）
 *
 * ## 公告弹窗
 *  - 「不再提醒」→ 静音当前 announcement.version（版本变了会重新弹）
 *  - 「我知道了！」
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateDialog(
    release: UpdateCenter.ReleaseInfo,
    show: Boolean = true,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    // 0 = 未开始, 1 = 下载中, 2 = 下载完成待安装, 3 = 失败, 4 = 签名不一致需先卸载旧版
    var phase by remember { mutableIntStateOf(0) }
    var progress by remember { mutableStateOf(0f) }
    var mirror by remember { mutableStateOf(true) }
    var showSourcePicker by remember { mutableStateOf(false) }
    var downloadedFile by remember { mutableStateOf<File?>(null) }
    var installLaunched by remember { mutableStateOf(false) }
    var downloadVersion by remember { mutableIntStateOf(0) }

    // ★ 2026-12-20：`show` 必须由调用方传真实状态 —— 若恒为 true 而靠 `if (x) Dialog()`
    //   卸载 componet，miuix 的关闭动画（DialogContentLayout 的 260ms hide）根本跑不起来
    //   → 用户「弹窗关闭没有动画，只有展开有」。现在 show=false 时它内部会播完 hide。
    WindowDialog(
        show = show,
        title = "发现新版本 ${release.tagName}",
        onDismissRequest = { if (phase != 1) onDismiss() },
        onDismissFinished = { onDismiss() },
        content = {
            Column(modifier = Modifier.fillMaxWidth()) {
                // ★ 预发布提示（用户 2026-12-20 要求）：预发布可能有很多 bug、不稳定
                if (release.isPrerelease) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Info,
                            contentDescription = null,
                            tint = MiuixTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "预发布版本：可能含有很多 bug，并不稳定，仅供测试。",
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.error,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }
                // ── 更新内容（可滚动）─────────────────────────────
                Text(
                    text = release.body.ifBlank { "（该版本未填写更新说明）" },
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                )

                // ── 下载进度（Material3 波浪进度条）────────────────
                if (phase == 1) {
                    Spacer(Modifier.height(16.dp))
                    LinearWavyProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${(progress * 100).toInt()}%",
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                if (phase == 2) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = if (installLaunched) "已打开系统安装器" else "下载完成，未检测到安装器",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.primary,
                    )
                }
                if (phase == 4) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "新版签名与已装旧版不一致（之前装过其它 / 调试签名），系统会报「应用未安装」。\n" +
                            "请先卸载旧版（卸载会清除 App 数据），再重新安装新版。",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.error,
                    )
                }
                if (phase == 3) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "下载失败，请换一个源重试",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.error,
                    )
                }

                // ── 源选择（展开）───────────────────────────────
                if (showSourcePicker && phase == 0) {
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            state = if (mirror) ToggleableState.On else ToggleableState.Off,
                            onClick = { mirror = !mirror },
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (mirror) "镜像源（xsadwsd.kdns.fr 优先）" else "官方源（github.com）",
                            style = MiuixTheme.textStyles.body2,
                        )
                    }
                }

                // ── 操作区 ──────────────────────────────────────
                Spacer(Modifier.height(16.dp))
                when (phase) {
                    0 -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (showSourcePicker) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        phase = 1
                                        progress = 0f
                                        downloadVersion += 1
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColorsPrimary(),
                                ) { Text("开始下载") }
                                TextButton(
                                    text = "取消",
                                    onClick = { showSourcePicker = false },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        val url = release.htmlUrl.ifBlank { release.apkUrl ?: return@Button }
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                        }
                                        onDismiss()
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColorsPrimary(),
                                ) { Text("打开浏览器下载") }
                                Button(
                                    onClick = { showSourcePicker = true },
                                    modifier = Modifier.weight(1f),
                                ) { Text("直接下载") }
                            }
                            TextButton(
                                text = "取消",
                                onClick = onDismiss,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    1 -> TextButton(
                        text = "下载中…",
                        onClick = { /* 下载中不可取消 */ },
                        enabled = false,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    2 -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // ★ 用户 2026-12-20：「下载完后应该有『点我重试』按钮」
                        Button(
                            onClick = {
                                val f = downloadedFile
                                if (f != null) {
                                    installLaunched = runCatching { installApk(context, f) }.getOrDefault(false)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColorsPrimary(),
                        ) { Text("点我重试") }
                        TextButton(
                            text = "关闭",
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    4 -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                // 跳到系统应用详情页（用户在那里点卸载）
                                runCatching {
                                    val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                        data = Uri.parse("package:${context.packageName}")
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(i)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColorsPrimary(),
                        ) { Text("去卸载旧版") }
                        TextButton(
                            text = "关闭",
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { phase = 0 },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColorsPrimary(),
                        ) { Text("重新下载") }
                        TextButton(
                            text = "关闭",
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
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
                    // onProgress 在 IO 线程回调 → 主线程写 Compose state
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
            // ★ 新旧签名是否一致：不一致系统安装器会报「应用未安装」，先提示卸载旧版
            val sameSigner = withContext(Dispatchers.IO) { sameSigner(context, file) }
            if (!sameSigner) {
                phase = 4
                AppLog.w("Update", "新版 APK 与已装版本签名不一致 → 提示先卸载旧版")
            } else {
                phase = 2
                installLaunched = runCatching { installApk(context, file) }.getOrDefault(false)
                AppLog.i(
                    "Update",
                    "调用系统安装器：${if (installLaunched) "成功" else "失败（保留点我重试）"}（${file.absolutePath}）",
                )
            }
        } else {
            phase = 3
        }
    }
}

/**
 * 公告弹窗 —— miuix 风格。
 *
 * 「不再提醒」静音 **当前这一版公告**（记录 version）；版本变了下次启动还会弹。
 */
@Composable
fun AnnouncementDialog(
    announcement: UpdateCenter.Announcement,
    show: Boolean = true,
    onDismiss: () -> Unit,
    onSilence: () -> Unit,
) {
    WindowDialog(
        show = show,
        title = announcement.title.ifBlank { "公告" },
        onDismissRequest = { /* 必须点按钮 */ },
        onDismissFinished = { onDismiss() },
        content = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = announcement.body,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp)
                        .verticalScroll(rememberScrollState()),
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // ★ 「公告弹窗的按钮没有底色」→ 用带底色的 Button
                    Button(
                        onClick = onSilence,
                        modifier = Modifier.weight(1f),
                    ) { Text("不再提醒") }
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) { Text("我知道了！") }
                }
            }
        },
    )
}

/** 调系统安装器（8.0+ 需 REQUEST_INSTALL_PACKAGES 权限；旧版直接也能拉起）。 */
fun installApk(context: Context, file: File): Boolean {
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

/**
 * 下载的 APK 与已装应用是否同一签名（证书集合 SHA-256 字节数组相等）。
 *
 * 签名不一致时系统安装器会报「应用未安装（与现有软件包冲突）」——
 * 更新流程要先提示用户卸载旧版，不盲目拉起安装器。
 *
 * 取 `GET_SIGNING_CERTIFICATES`（API 28+，本应用 minSdk=28）；拿不到一律当作「一致」
 * 不拦截（宁可让系统安装器自己报错，也不要误拦能正常升级的包）。
 */
private fun sameSigner(context: Context, apk: File): Boolean {
    return runCatching {
        val pm = context.packageManager
        // 已装版本的签名
        val installed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        }
        // 待装 APK 的签名
        val archive = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(
                apk.absolutePath,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
        } ?: return@runCatching true
        fun sigs(pi: android.content.pm.PackageInfo): Set<String> {
            val si = pi.signingInfo ?: return emptySet()
            val arr = if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
            return arr.orEmpty().map {
                Base64.encodeToString(
                    java.security.MessageDigest.getInstance("SHA-256").digest(it.toByteArray()),
                    Base64.NO_WRAP,
                )
            }.toSet()
        }
        val a = sigs(installed)
        val b = sigs(archive)
        if (a.isEmpty() || b.isEmpty()) true else a == b
    }.getOrDefault(true)
}