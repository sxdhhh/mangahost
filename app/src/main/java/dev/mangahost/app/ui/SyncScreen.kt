package dev.mangahost.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mangahost.app.core.WatchSync
import dev.mangahost.app.core.WearableBridge
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.ui.state.ToggleableState

/**
 * 同步 Tab —— 手机 ↔ 手表「腕上漫画」（`moe.yzf.comic`）直连同步。
 *
 * 界面 1:1 移植 AstroBox 插件「腕上漫画同步器」三段式（本地漫画 / 设备书架 / 漫画源配置）；
 * 动作接 [WatchSync] + [WearableBridge]（xms-wearable SDK ↔ 手表 `@system.interconnect`），
 * **不修改手表端任何代码**。
 */
@Composable
fun SyncScreen(modifier: Modifier = Modifier) {
    val topInset = LocalTopBarInset.current
    val bottomLimit = LocalScrollBottomLimit.current
    val context = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MiuixTheme.colorScheme.surface),
        contentPadding = PaddingValues(top = topInset, bottom = 24.dp + bottomLimit),
    ) {
        item { ConnCard(context) }
        item {
            TabRow(
                tabs = listOf("本地漫画", "设备书架", "漫画源配置"),
                selectedTabIndex = tab,
                onTabSelected = { tab = it },
                modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp),
            )
        }
        when (tab) {
            0 -> uploadTab()
            1 -> dataTab()
            else -> syncTab(context)
        }
        item { LogCard() }
    }
}

/** 连接卡：节点 / 授权 / 握手 + 唤起腕上漫画。 */
@Composable
private fun ConnCard(context: android.content.Context) {
    val state = WearableBridge.state
    val hs = WatchSync.handshake
    val connected = state == WearableBridge.ConnState.READY
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp),
        colors = CardDefaults.defaultColors(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MiuixText("手环连接", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                MiuixText(
                    text = when {
                        state == WearableBridge.ConnState.PKG_MISMATCH -> "包名不匹配"
                        state == WearableBridge.ConnState.SIG_MISMATCH -> "签名不一致"
                        connected && hs == WatchSync.Handshake.READY -> "已握手"
                        connected -> "已连接"
                        state == WearableBridge.ConnState.NO_PERMISSION -> "未授权"
                        state == WearableBridge.ConnState.NO_NODE -> "无节点"
                        else -> "未连接"
                    },
                    fontSize = 13.sp,
                    color = if (connected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Hint("手表应用：腕上漫画（${WearableBridge.WATCH_PKG}）")
            WearableBridge.nodeName?.let { Hint("节点：$it") }
            Hint("本机包名：${WearableBridge.hostPackage}")
            WearableBridge.watchAppInstalled?.let { Hint("手表已装腕上漫画：${if (it) "是" else "否"}") }
            Hint(WatchSync.handshakeMessage)
            WearableBridge.lastError?.let { Hint("错误：$it") }
            if (WearableBridge.packageMismatch) {
                Hint("小米穿戴 SDK 按「本机包名」路由消息，只能投递到手表上同包名的快应用。")
                Hint("解决办法：把 applicationId 改成 ${WearableBridge.WATCH_PKG}（与腕上漫画同包名），" +
                    "或改用 AstroBox 的 BLE 通道（按包名发 thirdparty_app 包）。")
            }
            if (WearableBridge.signatureMismatch) {
                Hint("包名已对齐（${WearableBridge.hostPackage}），但签名指纹与手表快应用不同：" +
                    "小米运动健康要求手机 APK 与手表 RPK 同签名（fingerprint verify failed）。")
                Hint("手表端腕上漫画的签名指纹：${WearableBridge.WATCH_FINGERPRINT}。")
                Hint("可选出路：① 让 AstroBox 里已装好的「腕上漫画同步器」插件走它的 BLE/SPP 通道" +
                    "（thirdparty.send_message，不经过 xms-wearable，因而没有签名校验）；" +
                    "② 拿到同签名证书重签 APK；③ 自行重签腕上漫画 RPK（会改动手表端）。")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        WatchSync.init(context)
                        WearableBridge.refresh()
                    },
                    modifier = Modifier.weight(1f),
                ) { MiuixText("连接手环", fontSize = 13.sp) }
                Button(
                    onClick = { WatchSync.startHandshake(context) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) { MiuixText("握手", fontSize = 13.sp) }
                Button(
                    onClick = { WearableBridge.launchWatchApp() },
                    modifier = Modifier.weight(1f),
                ) { MiuixText("唤起腕上漫画", fontSize = 12.sp) }
            }
        }
    }
}

/** 对应插件 `t::section(title, desc)`。 */
@Composable
private fun SectionHeader(title: String, desc: String) {
    Column(
        modifier = Modifier.padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        MiuixText(text = title, fontSize = 20.sp, fontWeight = FontWeight.Medium)
        MiuixText(text = desc, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

/** 对应插件 `t::panel()`。 */
@Composable
private fun Panel(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        colors = CardDefaults.defaultColors(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

@Composable
private fun Hint(text: String) {
    MiuixText(text = text, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

@Composable
private fun Body(text: String, size: Int = 14) {
    MiuixText(text = text, fontSize = size.sp)
}

// ── 漫画源配置（插件 build_sync_ui）─────────────────────────────
private fun androidx.compose.foundation.lazy.LazyListScope.syncTab(context: android.content.Context) {
    item {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader("漫画源同步", "读取完整配置，选择源并分别设置 Cookie，再发送到设备。")
            Panel {
                Body("漫画源 API 地址")
                var api by remember { mutableStateOf("") }
                TextField(
                    value = api,
                    onValueChange = { api = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = "https://你的漫画源地址",
                )
                Hint("输入完整地址后点击「读取 / 刷新配置」获取 /config；同步复用本次配置。支持域名、IP、localhost、端口及路径前缀，裸地址默认 HTTPS。")
                Button(
                    onClick = { WatchSync.loadCatalog(api) },
                    modifier = Modifier.fillMaxWidth(),
                ) { MiuixText("读取 / 刷新配置", fontSize = 13.sp) }
            }
            Panel {
                Body(WatchSync.catalogMessage, 14)
                if (WatchSync.syncStatus.isNotEmpty()) Hint(WatchSync.syncStatus)
            }
            if (WatchSync.catalog.isNotEmpty()) {
                val valid = WatchSync.catalog.filter { it.valid }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            // 全选有效源：逐个 toggle 到目标状态
                            valid.forEach { e ->
                                if (e.key !in WatchSync.selectedKeys) WatchSync.toggleKey(e.key)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { MiuixText("全选有效源", fontSize = 12.sp) }
                    Button(
                        onClick = {
                            valid.forEach { e ->
                                if (e.key in WatchSync.selectedKeys) WatchSync.toggleKey(e.key)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { MiuixText("清除选择", fontSize = 12.sp) }
                }
                WatchSync.catalog.forEach { e ->
                    val checked = e.key in WatchSync.selectedKeys
                    Panel {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                state = if (checked) ToggleableState.On else ToggleableState.Off,
                                onClick = { if (e.valid) WatchSync.toggleKey(e.key) },
                            )
                            Column {
                                Body(e.name.ifEmpty { e.key }, 15)
                                Hint("Key：${e.key}")
                            }
                        }
                        Hint(e.apiUrl)
                        if (!e.valid) Hint("配置无效：${e.error}")
                        Hint("detailPath ${e.detailPath}")
                        Hint("photoPath ${e.photoPath}")
                        Hint("searchPath ${e.searchPath}")
                    }
                }
            }
            Button(
                onClick = { WatchSync.sendSelectedSources() },
                modifier = Modifier.fillMaxWidth(),
                enabled = WatchSync.selectedKeys.isNotEmpty() && WatchSync.handshake == WatchSync.Handshake.READY,
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) { MiuixText("同步所选源到设备", fontSize = 13.sp) }
            Spacer(Modifier.height(8.dp))
        }
    }
}

// ── 设备书架（插件 build_data_ui）───────────────────────────────
private fun androidx.compose.foundation.lazy.LazyListScope.dataTab() {
    item {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader("设备书架管理", "读取手环已缓存的漫画和漫画源，支持封面回传与内容移除。")
            Panel {
                Body("数据来源与同步状态")
                Hint(WatchSync.deviceStatus)
            }
            Button(
                onClick = { WatchSync.requestDeviceData() },
                modifier = Modifier.fillMaxWidth(),
                enabled = WatchSync.handshake == WatchSync.Handshake.READY,
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) { MiuixText("读取快应用数据", fontSize = 13.sp) }
            if (WatchSync.deviceComics.isNotEmpty()) {
                WatchSync.deviceComics.forEach { c ->
                    Panel {
                        Body(c.name.ifEmpty { "（未命名）" }, 15)
                        Hint("${c.pageCount} 页 · ${c.chapters} 话")
                        if (c.cover != null) Hint("封面已回传（${c.cover.length}B）")
                    }
                }
            }
            if (WatchSync.deviceSources.isNotEmpty()) {
                WatchSync.deviceSources.forEach { s ->
                    Panel {
                        Body(s.name.ifEmpty { s.key }, 15)
                        Hint("Key：${s.key}")
                        Hint(s.apiUrl)
                    }
                }
            }
            if (WatchSync.deviceComics.isEmpty() && WatchSync.deviceSources.isEmpty()) {
                Panel {
                    Body("尚未获取设备数据", 15)
                    Hint("保持手环屏幕亮起并与本机连接，点击上方按钮拉取书架清单。")
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

// ── 本地漫画（插件 upload::overview）───────────────────────────
private fun androidx.compose.foundation.lazy.LazyListScope.uploadTab() {
    item {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            var multi by remember { mutableIntStateOf(0) }
            TabRow(
                tabs = listOf("单本漫画", "多章节漫画"),
                selectedTabIndex = multi,
                onTabSelected = { multi = it },
                modifier = Modifier.padding(horizontal = 12.dp),
            )
            Panel {
                Hint("设备连接 · 传输方式")
                Body("开启局域网高速传输", 15)
                Hint("手机端填一次宿主 IPv4，发送更快；不填则用蓝牙互联。")
            }
            Panel {
                Body("发送目标")
                Hint("当前作品身份：首次新建，再次发送更新同一作品。可在设备书架选择已有本地作品。")
            }
            Panel {
                Hint("待发送草稿（点击编辑名称）")
                Body("未命名漫画（点击设置名称）", 16)
                Hint("单本模式 · 已整理 0 页正文")
            }
            Button(
                onClick = { /* 本地漫画导入：下一轮接 import_comic_header/chunk/done */ },
                modifier = Modifier.fillMaxWidth(),
                enabled = false,
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) { MiuixText("发送整本到设备", fontSize = 13.sp) }
            Hint("请添加至少一页正文图片即可发送。支持 JPG/PNG/WebP/BMP/GIF。")
            Spacer(Modifier.height(8.dp))
        }
    }
}

// ── 同步日志 ────────────────────────────────────────────────────
@Composable
private fun LogCard() {
    val logs = WatchSync.logs
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp),
        colors = CardDefaults.defaultColors(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Body("同步日志", 14)
            if (logs.isEmpty()) {
                Hint("暂无记录")
            } else {
                logs.takeLast(30).forEach { line ->
                    MiuixText(
                        text = line,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
    }
}
