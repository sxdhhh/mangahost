package dev.mangahost.app.ui

import androidx.compose.foundation.layout.Arrangement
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
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
fun SourcesPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var deployed by remember { mutableStateOf(DeployedSources.list()) }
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
        LazyColumn(
            modifier = Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = topInset + 8.dp, bottom = bottomLimit + 24.dp),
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
                    state == null -> if (local != null) "未检查 @${local.take(7)}" else "未拉取"
                    else -> "未检查"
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
                        "还没有添加已部署源。在漫画页的源选择里点「添加已部署源」。",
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
    }
}
