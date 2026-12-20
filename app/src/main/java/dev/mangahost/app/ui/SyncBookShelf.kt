package dev.mangahost.app.ui

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mangahost.app.core.WatchSync
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * 设备书架 —— 插件 `build_data_ui` 的手机侧对等物。
 *
 * 拆成「已缓存漫画 / 已安装源」两个子分段（原来两列表混在同一栏，用户要求分开）；
 * 分段切换用 `AnimatedContent` 淡入 + 横向微移（有始有终：进入 200ms / 退出 140ms）；
 * 封面按 `data:image/...;base64,...` 解出 `ImageBitmap` 渲染成 48dp 缩略图（此前只显示字节数）；
 * 每项右侧「删除」→ 二次确认 `WindowDialog` → `WatchSync.deleteComic/deleteSource`。
 */
@Composable
fun BookShelfSection(modifier: Modifier = Modifier) {
    var tab by remember { mutableStateOf(0) }
    Column(modifier.fillMaxWidth()) {
        TabRow(
            tabs = listOf("已缓存漫画", "已安装源"),
            selectedTabIndex = tab,
            onTabSelected = { tab = it },
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .padding(bottom = 8.dp),
        )
        AnimatedContent(
            targetState = tab,
            transitionSpec = {
                val forward = targetState > initialState
                val enter = fadeIn(tween(200, easing = FastOutSlowInEasing)) +
                    slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { if (forward) it / 8 else -it / 8 }
                val exit = fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                    slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) { if (forward) -it / 10 else it / 10 }
                enter togetherWith exit
            },
            label = "bookShelfTab",
        ) { page ->
            if (page == 0) ComicList() else SourceList()
        }
    }
}

/** 已缓存漫画列表（封面缩略图 + 页数话数 + 删除）。 */
@Composable
private fun ComicList() {
    val comics = WatchSync.deviceComics
    if (comics.isEmpty()) {
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp),
            colors = CardDefaults.defaultColors(),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MiuixText("尚未获取设备数据", fontSize = 15.sp)
                MiuixText(
                    "保持手环屏幕亮起并与本机连接，点上方「读取快应用数据」拉取书架清单。",
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        return
    }
    var pendingDelete by remember { mutableStateOf<WatchSync.DeviceComic?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        comics.forEach { c ->
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                colors = CardDefaults.defaultColors(),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CoverThumb(c.cover)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        MiuixText(
                            text = c.name.ifEmpty { "（未命名）" },
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        MiuixText(
                            text = "${c.pageCount} 页 · ${c.chapters} 话 · ID ${c.id.ifEmpty { "-" }}",
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    Button(
                        onClick = { pendingDelete = c },
                        colors = ButtonDefaults.buttonColors(
                            color = MiuixTheme.colorScheme.errorContainer,
                            contentColor = MiuixTheme.colorScheme.onErrorContainer,
                        ),
                    ) {
                        Icon(MiuixIcons.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
    // 删除二次确认（miuix WindowDialog，关闭也有动画：先 show=false 再清 pending）
    var dialogShow by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(pendingDelete?.id) {
        dialogShow = pendingDelete != null || dialogShow
    }
    pendingDelete?.let { target ->
        WindowDialog(
            show = true,
            title = "删除漫画",
            summary = "确定从设备删除「${target.name}」？\n该漫画的本地文件与索引都会移除。",
            onDismissRequest = { WatchSync.deleteStatus = "已取消" },
            content = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { pendingDelete = null }, modifier = Modifier.weight(1f)) {
                        MiuixText("取消", fontSize = 14.sp)
                    }
                    Button(
                        onClick = {
                            WatchSync.deleteComic(target.id, target.name)
                            pendingDelete = null
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            color = MiuixTheme.colorScheme.error,
                            contentColor = MiuixTheme.colorScheme.onError,
                        ),
                    ) { MiuixText("删除", fontSize = 14.sp) }
                }
            },
        )
    }
}

/** 封面：`data:image/*;base64,...` → 48dp 缩略图；无封面用 icon 占位。 */
@Composable
private fun CoverThumb(cover: String?) {
    val bitmap: ImageBitmap? = remember(cover) { decodeCover(cover) }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(8.dp)),
        )
    } else {
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MiuixTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                MiuixIcons.Info,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

private fun decodeCover(cover: String?): ImageBitmap? {
    if (cover.isNullOrEmpty()) return null
    val comma = cover.indexOf(',')
    val b64 = if (comma >= 0) cover.substring(comma + 1) else cover
    val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull() ?: return null
    val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() ?: return null
    return bmp.asImageBitmap()
}

/** 已安装漫画源列表（key / 名称 / apiUrl + 删除）。 */
@Composable
private fun SourceList() {
    val sources = WatchSync.deviceSources
    if (sources.isEmpty()) {
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp),
            colors = CardDefaults.defaultColors(),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MiuixText("设备上没有自定义源", fontSize = 15.sp)
                MiuixText(
                    "先在上方「漫画源配置」读取 /config 并同步所选源到设备。",
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        return
    }
    var pendingDelete by remember { mutableStateOf<WatchSync.DeviceSource?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        sources.forEach { s ->
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                colors = CardDefaults.defaultColors(),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        MiuixText(
                            text = s.name.ifEmpty { s.key },
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        MiuixText(
                            text = "Key：${s.key}",
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        MiuixText(
                            text = s.apiUrl,
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    Button(
                        onClick = { pendingDelete = s },
                        colors = ButtonDefaults.buttonColors(
                            color = MiuixTheme.colorScheme.errorContainer,
                            contentColor = MiuixTheme.colorScheme.onErrorContainer,
                        ),
                    ) {
                        Icon(MiuixIcons.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
    pendingDelete?.let { target ->
        WindowDialog(
            show = true,
            title = "删除漫画源",
            summary = "确定从设备删除源「${target.key}」？\n不会清除已下载的漫画、历史与 Cookie。",
            onDismissRequest = { WatchSync.deleteStatus = "已取消" },
            content = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { pendingDelete = null }, modifier = Modifier.weight(1f)) {
                        MiuixText("取消", fontSize = 14.sp)
                    }
                    Button(
                        onClick = {
                            WatchSync.deleteSource(target.key)
                            pendingDelete = null
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            color = MiuixTheme.colorScheme.error,
                            contentColor = MiuixTheme.colorScheme.onError,
                        ),
                    ) { MiuixText("删除", fontSize = 14.sp) }
                }
            },
        )
    }
}
