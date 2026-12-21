package dev.mangahost.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mangahost.app.core.DeployedSources
import dev.mangahost.app.core.RepoUpdater
import dev.mangahost.app.core.Repositories
import dev.mangahost.app.core.RepoStore
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.FloatingActionButton
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Add
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
fun SourcesPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var deployed by remember { mutableStateOf(DeployedSources.list()) }
    var adding by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    AppScaffold(
        title = "源列表",
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = { RepoUpdater.checkNow(ctx) }) {
                Icon(
                    imageVector = MiuixIcons.Refresh,
                    contentDescription = "检查更新",
                    tint = MiuixTheme.colorScheme.onSurface,
                )
            }
        },
    ) { _ ->
        val topInset = LocalTopBarInset.current
        val bottomLimit = LocalScrollBottomLimit.current
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().overScrollVertical(),
                contentPadding = PaddingValues(top = topInset + 8.dp, bottom = bottomLimit + 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item { SmallTitle("内置源（${Repositories.ALL.size}）") }
                items(Repositories.ALL.size) { i ->
                    val info = Repositories.ALL[i]
                    val state = RepoUpdater.states[info.id]
                    val local = RepoStore.localSha(ctx, info.id)
                    val summary = when {
                        state == true -> "有更新，正在拉取…"
                        state == false -> "已是最新" + (local?.let { " @${it.take(7)}" } ?: "")
                        local != null -> "未检查 @${local.take(7)}"
                        else -> "未拉取"
                    }
                    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            MiuixText(info.title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            MiuixText(summary, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        }
                    }
                }
                item { SmallTitle("已部署源（${deployed.size}）") }
                if (deployed.isEmpty()) {
                    item {
                        MiuixText(
                            "点右下角 + 添加已部署源（填 https://… 地址，自动读取它的 /config）。",
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                items(deployed.size) { i ->
                    val url = deployed[i]
                    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                                MiuixText(url, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                MiuixText("已部署源", fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                            }
                            IconButton(onClick = {
                                DeployedSources.remove(url)
                                deployed = DeployedSources.list()
                            }) {
                                Icon(
                                    imageVector = MiuixIcons.Delete,
                                    contentDescription = "删除",
                                    tint = MiuixTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
            FloatingActionButton(
                onClick = { adding = true; input = ""; message = null },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = bottomLimit + 16.dp),
                containerColor = MiuixTheme.colorScheme.primary,
            ) {
                Icon(imageVector = MiuixIcons.Add, contentDescription = "添加源", tint = MiuixTheme.colorScheme.onPrimary)
            }
        }
    }

    AppDialog(
        visible = adding,
        title = "添加已部署源",
        summary = "填你部署好的源的地址（读取它的 /config）",
        onDismissRequest = { adding = false },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = "https://example.com",
            )
            message?.let {
                MiuixText(it, fontSize = 12.sp, color = MiuixTheme.colorScheme.error)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { adding = false }, modifier = Modifier.weight(1f)) {
                    MiuixText("取消", fontSize = 14.sp)
                }
                Button(
                    onClick = {
                        scope.launch {
                            val ok = DeployedSources.add(input.trim())
                            if (!ok) {
                                message = "地址不合法"
                            } else {
                                deployed = DeployedSources.list()
                                adding = false
                                input = ""
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) { MiuixText("添加", fontSize = 14.sp) }
            }
        }
    }
}
