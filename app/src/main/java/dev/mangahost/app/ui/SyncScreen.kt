package dev.mangahost.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 同步 Tab —— 1:1 移植 AstroBox 插件「腕上漫画同步器」的三段式界面。
 *
 * 源参考（逐块对应，不自己发挥）：
 *  - `bandcomic_AstroBox-Plugin/src/ui/build.rs`
 *    · `build_main_ui` 顶部三段导航：本地漫画 / 设备书架 / 漫画源配置
 *    · `build_sync_ui` 漫画源配置：API 地址 → 读取 / 刷新配置 → 状态卡 → 源目录
 *      （全选有效源 / 清除选择 / 每源：勾选 + Key + apiUrl + 保留/更新/清空 Cookie）
 *      → 同步所选源到设备
 *    · `build_data_ui` 设备书架：数据来源与同步状态 → 读取快应用数据 →
 *      数据概览 → 漫画列表 / 漫画源列表
 *  - `ui/upload.rs` `overview` 本地漫画：单本/多章节 → 设备连接 → 发送目标 →
 *    待发送草稿 → 正文页面 / 封面 → 发送整本到设备
 *
 * 控件换成 MangaHost 的 miuix 原生组件（插件的 segmented_control → miuix `TabRow`，
 * panel → `Card`，input → `TextField`，button → `Button`）。
 *
 * 版式纪律：根 `LazyColumn` 铺 `surface`；`contentPadding.top = LocalTopBarInset`；
 * `contentPadding.bottom = 24.dp + LocalScrollBottomLimit`。
 *
 * 本版只移植排版；动作（读取配置 / 同步 / 读取设备数据 / 发送）留给下一轮
 * 的 `WearableBridge`（xms-wearable `MessageApi` ↔ 手表 `@system.interconnect`）。
 */
@Composable
fun SyncScreen(modifier: Modifier = Modifier) {
    val topInset = LocalTopBarInset.current
    val bottomLimit = LocalScrollBottomLimit.current
    var tab by remember { mutableIntStateOf(0) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MiuixTheme.colorScheme.surface),
        contentPadding = PaddingValues(top = topInset, bottom = 24.dp + bottomLimit),
    ) {
        // 顶部主导航（插件 segmented_control）
        item {
            TabRow(
                tabs = listOf("本地漫画", "设备书架", "漫画源配置"),
                selectedTabIndex = tab,
                onTabSelected = { tab = it },
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            )
        }
        when (tab) {
            0 -> uploadTab()
            1 -> dataTab()
            else -> syncTab()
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
        MiuixText(
            text = desc,
            fontSize = 12.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

/** 对应插件 `t::panel()`。 */
@Composable
private fun Panel(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        colors = CardDefaults.defaultColors(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) { content() }
    }
}

/** 对应插件 `t::hint()`。 */
@Composable
private fun Hint(text: String) {
    MiuixText(
        text = text,
        fontSize = 12.sp,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
}

/** 对应插件 `t::text(value, size, TEXT)`。 */
@Composable
private fun Body(text: String, size: Int = 14) {
    MiuixText(text = text, fontSize = size.sp)
}

// ── 漫画源配置（插件 build_sync_ui）─────────────────────────────
private fun androidx.compose.foundation.lazy.LazyListScope.syncTab() {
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
                    onClick = { /* WearableBridge: fetchSourceCatalog(api) */ },
                    modifier = Modifier.fillMaxWidth(),
                ) { MiuixText("读取 / 刷新配置", fontSize = 13.sp) }
            }
            Panel {
                Body("尚未就绪", 14)
                Hint("请输入漫画源 API 地址")
            }
            Button(
                onClick = { /* WearableBridge: syncSelectedSources() */ },
                modifier = Modifier.fillMaxWidth(),
                enabled = false,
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
                Hint("尚未取得设备书架快照")
            }
            Button(
                onClick = { /* WearableBridge: fetchAppData() */ },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) { MiuixText("读取快应用数据", fontSize = 13.sp) }
            Panel {
                Body("尚未获取设备数据", 15)
                Hint("保持手环屏幕亮起并与 AstroBox 连接，点击上方按钮拉取书架清单。")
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
                onClick = { /* WearableBridge: sendToDevice() */ },
                modifier = Modifier.fillMaxWidth(),
                enabled = false,
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) { MiuixText("发送整本到设备", fontSize = 13.sp) }
            Hint("请添加至少一页正文图片即可发送。支持 JPG/PNG/WebP/BMP/GIF。")
            Spacer(Modifier.height(8.dp))
        }
    }
}
