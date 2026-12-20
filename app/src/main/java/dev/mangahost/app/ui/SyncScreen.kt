package dev.mangahost.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 同步 Tab —— 手机 ↔ 手表「腕上漫画」（`moe.yzf.comic`）直连同步。
 *
 * 本期先落 **页面骨架 + 功能清单**（用户要求：先把想加的功能列出来给他看）。
 * 实际传输链路（xms-wearable `MessageApi` ↔ 手表 `@system.interconnect`）下一轮接。
 *
 * 版式遵守既有纪律：根 `LazyColumn` 铺 `surface`；
 * `contentPadding.top = LocalTopBarInset`（内容初始在顶栏下方、滚动可穿过）；
 * `contentPadding.bottom = 24.dp + LocalScrollBottomLimit`（底栏是浮层，只抬滚动限位）。
 */
@Composable
fun SyncScreen(modifier: Modifier = Modifier) {
    val topInset = LocalTopBarInset.current
    val bottomLimit = LocalScrollBottomLimit.current

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MiuixTheme.colorScheme.surface),
        contentPadding = PaddingValues(top = topInset, bottom = 24.dp + bottomLimit),
    ) {
        item { SmallTitle("手表同步（腕上漫画）") }
        item {
            Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MiuixText(
                        text = "连接状态：未连接",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                    MiuixText(
                        text = "目标设备：小米手环 / 手表上的「腕上漫画」（moe.yzf.comic）",
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    MiuixText(
                        text = "链路：小米运动健康 → xms-wearable MessageApi ↔ 手表 @system.interconnect（不改手表端）",
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }

        item { SmallTitle("计划功能（待选）") }
        item {
            Card(modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                Column {
                    planItems.forEach { item ->
                        ArrowPreference(
                            title = item.first,
                            summary = item.second,
                            onClick = { /* 本期仅为清单展示 */ },
                        )
                    }
                }
            }
        }
    }
}

/** 本期功能候选清单（用户确认后再落实现）。 */
private val planItems: List<Pair<String, String>> = listOf(
    "连接与授权" to "申请手环 DEVICE_MANAGER 权限、查找已连接节点、绑定消息监听";
    "连接状态 / 心跳" to "显示手环是否在前台；主动唤起腕上漫画（hap://app/moe.yzf.comic/...）";
    "漫画源同步（/config）" to "把 MangaHost 的源清单（源 key / 名称 / apiUrl / 搜索与详情路径）下发手表";
    "Cookie 同步" to "按源选择保留 / 更新 / 清空，下发鉴权 Cookie";
    "书架 / 源数据" to "拉取手表已缓存漫画与源列表，支持设备端删除";
    "本地漫画导入" to "手机图片按设备规格（JPEG/PNG/LVGL/RLE）分片发送到手表";
    "网桥 fetch" to "手表借手机联网（__hs__ 握手 + fetch/fetch-chunk + ACK）";
    "同步日志" to "显示每次同步的消息数、结果与失败原因";
)
