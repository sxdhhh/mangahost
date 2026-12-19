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
import dev.mangahost.app.core.RepoFetcher
import dev.mangahost.app.core.RepoStore
import dev.mangahost.app.core.Repositories
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 主界面 —— 布局（按用户描述）：
 *   1) 仓库列表（bandcomic 8 个仓库，可勾选；显示「已拉取」状态）
 *   2) 官方源 / 镜像源 选项
 *   3) 一键起服务
 *   4) 状态（本机地址 / 隧道 URL）
 *   5) 日志框（丝滑滚动，与「逆向系老叟」同款）
 */
@Composable
fun MainScreen() {
    val context = LocalContext.current

    // 选中的仓库（默认 venera-source）
    var selectedRepo by remember { mutableStateOf(Repositories.DEFAULT.id) }
    // 源模式
    var sourceMode by remember { mutableStateOf(HostOrchestrator.SourceMode.OFFICIAL) }
    // 已拉取状态（刷新用）
    var fetchedVersion by remember { mutableIntStateOf(0) }
    val fetched = remember(fetchedVersion) { Repositories.ALL.filter { RepoStore.isFetched(context, it.id) } }
    // 日志
    var logs by remember { mutableStateOf(AppLog.snapshot()) }
    LaunchedEffect(Unit) {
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

        // ---- 1) 仓库选择 ----
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.defaultColors()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MiuixText("仓库（bandcomic 作者的 8 个源，选哪个启哪个）",
                    fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurfaceContainer)
                for (r in Repositories.ALL) {
                    val isFetched = fetched.any { it.id == r.id }
                    val isSelected = selectedRepo == r.id
                    TextButton(
                        onClick = { selectedRepo = r.id },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColors(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                MiuixText(
                                    text = (if (isSelected) "● " else "○ ") + r.title,
                                    fontSize = 13.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) MiuixTheme.colorScheme.primary
                                    else MiuixTheme.colorScheme.onSurfaceContainer,
                                )
                                MiuixText(
                                    text = r.language + (if (r.runnable) "" else "（仅拉取）"),
                                    fontSize = 10.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                                )
                            }
                            MiuixText(
                                text = if (isFetched) "已拉取" else "未拉取",
                                fontSize = 11.sp,
                                color = if (isFetched) MiuixTheme.colorScheme.primary
                                else MiuixTheme.colorScheme.onSurfaceContainerVariant,
                            )
                        }
                    }
                }
            }
        }

        // ---- 2) 源模式 ----
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.defaultColors()) {
            Column(Modifier.padding(12.dp)) {
                MiuixText("源", fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurfaceContainer)
                Spacer(Modifier.height(6.dp))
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
        val busy = HostOrchestrator.state is HostOrchestrator.State.Fetching ||
                HostOrchestrator.state is HostOrchestrator.State.Starting
        TextButton(
            onClick = {
                HostOrchestrator.startOneClick(context, selectedRepo, sourceMode)
                fetchedVersion++
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.textButtonColors(),
        ) {
            MiuixText(
                text = if (busy) "处理中…" else "一键起服务",
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        // ---- 4) 状态 ----
        when (val s = HostOrchestrator.state) {
            is HostOrchestrator.State.Ready -> {
                Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.defaultColors()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SelectableRow("本机地址", s.localUrl)
                        SelectableRow("隧道 URL", s.publicUrl ?: "(隧道不可用)")
                    }
                }
            }
            is HostOrchestrator.State.FetchedOnly -> {
                MiuixText("已拉取：${s.reason}", fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.primary)
            }
            is HostOrchestrator.State.Failed -> {
                MiuixText("失败：${s.message}", fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.error)
            }
            is HostOrchestrator.State.Fetching -> {
                MiuixText("拉取中：${s.repoId}…", fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceContainerVariant)
            }
            is HostOrchestrator.State.Starting -> {
                MiuixText("启动中：${s.repoId}…", fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceContainerVariant)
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
                                "W" -> MiuixTheme.colorScheme.tertiaryContainer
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