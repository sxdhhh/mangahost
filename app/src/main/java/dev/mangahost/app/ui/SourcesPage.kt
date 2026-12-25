package dev.mangahost.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import dev.mangahost.app.core.RepoCatalog
import dev.mangahost.app.core.RepoInfo
import dev.mangahost.app.core.RepoStore
import dev.mangahost.app.core.RepoUpdater
import dev.mangahost.app.core.Repositories
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.FloatingActionButton
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Add
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 源列表 / 仓库管理。
 *
 * 用户要求（2026-12-25）：
 *  - 仓库列表改为**从阿里云 / GitHub 的 JSON 拉取**（[RepoCatalog]，阿里云优先，GitHub 其次）；
 *  - JSON 里可以增/改仓库；本地也支持新增与修改（覆盖远端同名项）；
 *  - 设置页的源列表要接上这套仓库清单。
 */
@Composable
fun SourcesPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var deployed by remember { mutableStateOf(DeployedSources.list()) }
    var adding by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    // 仓库编辑（本地覆盖）
    var editing by remember { mutableStateOf(false) }
    var editId by remember { mutableStateOf("") }
    var editTitle by remember { mutableStateOf("") }
    var editDesc by remember { mutableStateOf("") }
    var editBranch by remember { mutableStateOf("main") }
    var editOwner by remember { mutableStateOf(Repositories.DEFAULT_OWNER) }
    var editRepo by remember { mutableStateOf("") }
    var editLanguage by remember { mutableStateOf("python") }
    var editError by remember { mutableStateOf<String?>(null) }

    var refreshing by remember { mutableStateOf(false) }
    val localIds = remember(RepoCatalog.repos) { RepoCatalog.localIds() }

    AppScaffold(
        title = "源列表",
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = {
                if (refreshing) return@IconButton
                refreshing = true
                scope.launch {
                    withContext(Dispatchers.IO) { RepoCatalog.refresh() }
                    refreshing = false
                    RepoUpdater.checkNow(ctx)
                }
            }) {
                Icon(
                    imageVector = MiuixIcons.Refresh,
                    contentDescription = "刷新仓库清单",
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
                // ── 仓库清单来源 ──
                item {
                    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            MiuixText("仓库清单", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            MiuixText(RepoCatalog.status, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                            MiuixText(
                                "拉取顺序：阿里云 → GitHub（raw → 镜像）；可在 JSON 中增删改，也可在本地覆盖",
                                fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                            if (refreshing) {
                                MiuixText("正在刷新…", fontSize = 11.sp, color = MiuixTheme.colorScheme.primary)
                            }
                        }
                    }
                }

                // ── 仓库列表 ──
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        SmallTitle("仓库（${RepoCatalog.repos.size}）")
                        TextButton(text = "新增仓库", onClick = {
                            editId = ""; editTitle = ""; editDesc = ""
                            editBranch = "main"
                            editOwner = Repositories.DEFAULT_OWNER
                            editRepo = ""; editLanguage = "python"
                            editError = null
                            editing = true
                        })
                    }
                }
                items(RepoCatalog.repos.size) { i ->
                    val info = RepoCatalog.repos[i]
                    val state = RepoUpdater.states[info.id]
                    val local = RepoStore.localSha(ctx, info.id)
                    val summary = when {
                        state == true -> "有更新，正在拉取…"
                        state == false -> "已是最新" + (local?.let { " @${it.take(7)}" } ?: "")
                        local != null -> "未检查 @${local.take(7)}"
                        else -> "未拉取"
                    }
                    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.defaultColors()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    MiuixText(
                                        info.title,
                                        fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                        color = if (info.enabled) MiuixTheme.colorScheme.onSurface
                                        else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    )
                                    MiuixText(
                                        "owner=${info.owner} · repo=${info.repo} · ${info.language} · ${info.branch}" +
                                            (if (!info.enabled) " · 已禁用" else "") +
                                            (if (info.id in localIds) " · 本地" else ""),
                                        fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    )
                                    MiuixText(summary, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                                }
                                TextButton(
                                    text = "编辑",
                                    onClick = {
                                        editId = info.id
                                        editTitle = info.title
                                        editDesc = info.desc
                                        editBranch = info.branch
                                        editOwner = info.owner
                                        editRepo = info.repo
                                        editLanguage = info.language
                                        editError = null
                                        editing = true
                                    },
                                )
                                if (info.id in localIds) {
                                    IconButton(onClick = {
                                        RepoCatalog.removeLocal(info.id)
                                    }) {
                                        Icon(
                                            imageVector = MiuixIcons.Delete,
                                            contentDescription = "删除本地覆盖",
                                            tint = MiuixTheme.colorScheme.error,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                            if (info.desc.isNotBlank()) {
                                MiuixText(info.desc, fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                            }
                        }
                    }
                }

                // ── 已部署源 ──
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
                Icon(imageVector = MiuixIcons.Add, contentDescription = "添加已部署源", tint = MiuixTheme.colorScheme.onPrimary)
            }
        }
    }

    // ── 编辑/新增仓库（本地覆盖） ──
    AppDialog(
        visible = editing,
        title = if (editId.isBlank()) "新增仓库" else "修改仓库（本地覆盖）",
        summary = "保存后立即生效，并覆盖远端清单里的同名条目",
        onDismissRequest = { editing = false },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextField(
                value = editId, onValueChange = { editId = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = "id（本地目录名，唯一）",
            )
            TextField(
                value = editTitle, onValueChange = { editTitle = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = "标题",
            )
            TextField(
                value = editOwner, onValueChange = { editOwner = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = "GitHub owner",
            )
            TextField(
                value = editRepo, onValueChange = { editRepo = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = "GitHub repo（留空 = 用 id）",
            )
            TextField(
                value = editBranch, onValueChange = { editBranch = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = "分支（main / master）",
            )
            TextField(
                value = editLanguage, onValueChange = { editLanguage = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = "语言（python / node）",
            )
            TextField(
                value = editDesc, onValueChange = { editDesc = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = "说明（可选）",
            )
            editError?.let {
                MiuixText(it, fontSize = 12.sp, color = MiuixTheme.colorScheme.error)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { editing = false }, modifier = Modifier.weight(1f)) {
                    MiuixText("取消", fontSize = 14.sp)
                }
                Button(
                    onClick = {
                        val id = editId.trim()
                        if (id.isEmpty()) { editError = "id 不能为空"; return@Button }
                        if (id.contains('/') || id.contains(' ')) { editError = "id 不能含空格或 /"; return@Button }
                        RepoCatalog.upsertLocal(
                            RepoInfo(
                                id = id,
                                title = editTitle.trim().ifBlank { id },
                                language = editLanguage.trim().ifBlank { "python" },
                                runnable = true,
                                sourceKey = RepoCatalog.byId(id)?.sourceKey,
                                desc = editDesc.trim(),
                                branch = editBranch.trim().ifBlank { "main" },
                                owner = editOwner.trim().ifBlank { Repositories.DEFAULT_OWNER },
                                repo = editRepo.trim().ifBlank { id },
                                enabled = RepoCatalog.byId(id)?.enabled ?: true,
                            )
                        )
                        editing = false
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) { MiuixText("保存", fontSize = 14.sp) }
            }
        }
    }

    // ── 添加已部署源 ──
    AppDialog(
        visible = adding,
        title = "添加已部署源",
        summary = "填你部署好的源的地址（读取它的 /config）",
        onDismissRequest = { adding = false },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TextField(
                value = input, onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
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