package dev.mangahost.app.ui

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mangahost.app.core.AppLog
import dev.mangahost.app.core.HostOrchestrator
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 主界面 —— 按用户描述的布局：
 *   1) 仓库（作者：bandcomic/RESTful-venera-source）—— 可拉取
 *   2) 官方源 / 镜像源 选项
 *   3) 一键起服务
 *   4) 日志框（丝滑滚动，同「逆向系老叟」）
 *   5) 显示 Cloudflare 隧道 URL 与 本机 IP 访问地址
 */
@Composable
fun MainScreen() {
    val context = LocalContext.current

    // 仓库
    var repo by remember { mutableStateOf("bandcomic/RESTful-venera-source") }
    // 源模式
    var sourceMode by remember { mutableStateOf(HostOrchestrator.SourceMode.OFFICIAL) }
    // 日志刷新 token
    var logToken by remember { mutableIntStateOf(0) }
    // 收集日志：轮询 AppLog 快照（简单可靠）
    var logs by remember { mutableStateOf(AppLog.snapshot()) }
    LaunchedEffect(logToken) {
        logs = AppLog.snapshot()
        // 轮询 600ms，只在新条目时更新
        while (true) {
            kotlinx.coroutines.delay(600)
            val fresh = AppLog.snapshot()
            if (fresh.size != logs.size) logs = fresh
        }
    }

    // 丝滑滚动
    val listState = rememberLazyListState()
    AutoFollowScrollLazy(lazyState = listState, itemCount = logs.size)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // ---- 标题 ----
        MiuixText(
            text = "漫画宿主",
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = MiuixTheme.colorScheme.onSurface,
        )

        // ---- 1) 仓库 ----
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.defaultColors()) {
            Column(Modifier.padding(12.dp)) {
                MiuixText("仓库", fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurfaceContainer)
                MiuixText(repo, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                    color = MiuixTheme.colorScheme.onSurfaceContainerVariant)
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = {
                    AppLog.i("UI", "准备拉取仓库：$repo")
                    // 实际拉取放到后台（简化：直接日志提示，真实执行在 Orchestrator）
                    // TODO: 调用 RepoFetcher
                }, colors = ButtonDefaults.textButtonColors()) { MiuixText("拉取代码") }
            }
        }

        // ---- 2) 源选择 ----
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.defaultColors()) {
            Column(Modifier.padding(12.dp)) {
                MiuixText("源", fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurfaceContainer)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SourceChip("官方源", sourceMode == HostOrchestrator.SourceMode.OFFICIAL) {
                        sourceMode = HostOrchestrator.SourceMode.OFFICIAL
                    }
                    SourceChip("镜像源", sourceMode == HostOrchestrator.SourceMode.MIRROR) {
                        sourceMode = HostOrchestrator.SourceMode.MIRROR
                    }
                }
            }
        }

        // ---- 3) 一键起服务 ----
        TextButton(
            onClick = { HostOrchestrator.startOneClick(context, sourceMode) },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.textButtonColors(),
        ) {
            MiuixText(
                text = if (HostOrchestrator.state is HostOrchestrator.State.Starting) "启动中…"
                else "一键起服务",
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        // ---- 4) 状态显示：公网隧道 + 本机地址 ----
        when (val s = HostOrchestrator.state) {
            is HostOrchestrator.State.Ready -> {
                Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.defaultColors()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SelectableRow("本机地址", s.localUrl)
                        SelectableRow("隧道 URL", s.publicUrl ?: "(隧道不可用)")
                    }
                }
            }
            is HostOrchestrator.State.Failed -> {
                MiuixText("失败：${s.message}", color = MiuixTheme.colorScheme.error)
            }
            else -> {}
        }

        // ---- 5) 日志框（丝滑滚动）----
        Card(modifier = Modifier.weight(1f).fillMaxWidth(), colors = CardDefaults.defaultColors()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(logs) { e ->
                    SelectionContainer {
                        MiuixText(
                            text = "${e.time} ${e.level}/${e.tag}: ${e.message}",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = when (e.level) {
                                "E" -> MiuixTheme.colorScheme.error
                                "W" -> MiuixTheme.colorScheme.tertiary
                                else -> MiuixTheme.colorScheme.onSurfaceContainerVariant
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectableRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MiuixText(label, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceContainerVariant)
        SelectionContainer {
            MiuixText(value, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                color = MiuixTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun SourceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, colors = ButtonDefaults.textButtonColors()) {
        MiuixText(label, fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}