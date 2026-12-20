package dev.mangahost.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Link
import top.yukonga.miuix.kmp.icon.extended.Play
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 同步 Tab —— 手机 ↔ 手表「腕上漫画」（`moe.yzf.comic`）直连同步。
 *
 * 本期落 **完整页面排版**（结构对齐主页 / 设置页：`SmallTitle` + `Card` +
 * `ArrowPreference` / `Button` / `LiquidSwitchRow`）；传输链路
 * （xms-wearable `MessageApi` ↔ 手表 `@system.interconnect`）下一轮接。
 *
 * 版式纪律不变：根 `LazyColumn` 铺 `surface`；`contentPadding.top = LocalTopBarInset`
 * （内容初始在顶栏下方、滚动可穿过）；`contentPadding.bottom = 24.dp +
 * LocalScrollBottomLimit`（底栏是浮层，只抬滚动限位）。
 *
 * ## 页面结构
 * 1. 「腕上漫画」状态卡：连接状态 / 目标设备 / 腕上漫画安装态 + 两个操作按钮
 *    （连接手环 / 唤起腕上漫画）；
 * 2. 「同步内容」：漫画源（`/config`）/ Cookie / 已缓存漫画 / 本地漫画导入（四个入口）；
 * 3. 「选项」：自动同步 / 失败时自动唤起腕上漫画（kyant 液态玻璃开关）；
 * 4. 「同步日志」：最近同步记录（暂空，接链路后写到这里）。
 */
@Composable
fun SyncScreen(modifier: Modifier = Modifier) {
    val topInset = LocalTopBarInset.current
    val bottomLimit = LocalScrollBottomLimit.current

    // 本期先本地态（下一轮由 WearableBridge 的真实状态驱动）
    var connected by remember { mutableStateOf(false) }
    var autoSync by remember { mutableStateOf(true) }
    var autoWake by remember { mutableStateOf(true) }
    val stateColor by animateColorAsState(
        targetValue = if (connected) Color(0xFF2E7D32) else MiuixTheme.colorScheme.onSurfaceVariantSummary,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "syncStateColor",
    )

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MiuixTheme.colorScheme.surface),
        contentPadding = PaddingValues(top = topInset, bottom = 24.dp + bottomLimit),
    ) {
        // ── 1) 状态卡 ───────────────────────────────────────────
        item { SmallTitle("腕上漫画（moe.yzf.comic）") }
        item {
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
                colors = CardDefaults.defaultColors(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MiuixText(
                            text = "连接状态",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.onSurface,
                        )
                        MiuixText(
                            text = if (connected) "已连接" else "未连接",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = stateColor,
                        )
                    }
                    StateLine("目标设备", "小米手环 / 手表（腕上漫画）")
                    StateLine("通道", "小米运动健康 · xms-wearable MessageApi ↔ @system.interconnect")
                    StateLine("授权", "未申请（需 DEVICE_MANAGER）")

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = { /* 下一轮：WearableBridge.connect() */ },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                color = MiuixTheme.colorScheme.primary,
                                contentColor = MiuixTheme.colorScheme.onPrimary,
                            ),
                        ) {
                            Icon(
                                imageVector = MiuixIcons.Link,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            MiuixText(
                                text = "连接手环",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        Button(
                            onClick = { /* 下一轮：WearableBridge.launchWatchApp() */ },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                color = MiuixTheme.colorScheme.secondaryContainer,
                                contentColor = MiuixTheme.colorScheme.onSecondaryContainer,
                            ),
                        ) {
                            Icon(
                                imageVector = MiuixIcons.Play,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            MiuixText(
                                text = "唤起腕上漫画",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }

        // ── 2) 同步内容 ─────────────────────────────────────────
        item { SmallTitle("同步内容") }
        item {
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
                colors = CardDefaults.defaultColors(),
            ) {
                Column {
                    ArrowPreference(
                        title = "漫画源（/config）",
                        summary = "把 MangaHost 的源清单（源 key / 名称 / apiUrl / 搜索与详情路径）下发到手表",
                        onClick = { /* 下一轮 */ },
                    )
                    ArrowPreference(
                        title = "Cookie",
                        summary = "按源选择「保留 / 更新 / 清空」，只下发变化的源",
                        onClick = { /* 下一轮 */ },
                    )
                    ArrowPreference(
                        title = "已缓存漫画（书架）",
                        summary = "查看手表端已缓存漫画与源列表，可在设备端删除",
                        onClick = { /* 下一轮 */ },
                    )
                    ArrowPreference(
                        title = "本地漫画导入",
                        summary = "选图片按设备规格（JPEG/PNG/LVGL/RLE）分片发送到手表",
                        onClick = { /* 下一轮 */ },
                    )
                }
            }
        }

        // ── 3) 选项 ─────────────────────────────────────────────
        item { SmallTitle("选项") }
        item {
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
                colors = CardDefaults.defaultColors(),
            ) {
                Column {
                    LiquidSwitchRow(
                        title = "自动同步",
                        summary = "启动 App 或源/书签变化时自动尝试同步（失败静默）",
                        checked = autoSync,
                        onCheckedChange = { autoSync = it },
                    )
                    LiquidSwitchRow(
                        title = "失败时自动唤起腕上漫画",
                        summary = "手环端 App 不在前台时 interconnect 建立不起来，自动唤起后重试",
                        checked = autoWake,
                        onCheckedChange = { autoWake = it },
                    )
                }
            }
        }

        // ── 4) 同步日志 ─────────────────────────────────────────
        item { SmallTitle("同步日志") }
        item {
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
                colors = CardDefaults.defaultColors(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (syncLogs.isEmpty()) {
                        MiuixText(
                            text = "暂无同步记录",
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    } else {
                        syncLogs.forEach { line ->
                            MiuixText(
                                text = line,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(
                            text = "清空",
                            onClick = { /* 下一轮 */ },
                        )
                    }
                }
            }
        }
    }
}

/** 一行「标签 + 值」（状态卡内用）。 */
@Composable
private fun StateLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MiuixText(
            text = label,
            fontSize = 12.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        MiuixText(
            text = value,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            color = MiuixTheme.colorScheme.primary,
        )
    }
}

/** 同步日志（本期空；接链路后由 WearableBridge 写入）。 */
private val syncLogs: List<String> = emptyList()
