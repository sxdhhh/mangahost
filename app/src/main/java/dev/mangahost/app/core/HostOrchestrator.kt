package dev.mangahost.app.core

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * 宿主总编排：按所选仓库启动服务。
 *
 * 用户要求：
 *  - 「做好管理和检测是否已经拉取，拉取了就不重复拉，直接启动服务」
 *  - 「选哪个仓库就启动那个」
 *
 * 流程：
 * ```
 * 选 repoId
 *   → RepoFetcher.ensure(ctx, repoId)   （已拉取则直接返回，不联网）
 *   → 解析入口（node: server.js / index.js；python: 仅标记）
 *   → NodeRuntime.start(工作目录)
 *   → awaitReady
 *   → TunnelManager.start（Cloudflare 隧道）
 *   → Ready(port, localUrl, publicUrl)
 * ```
 *
 * 当前状态：只有 venera-source（node）可运行；7 个 python 仓库能拉取
 * 但内置没有 Python 运行时，状态标注「已拉取（需 Python）」，不启动。
 */
object HostOrchestrator {
    private const val TAG = "Host"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    sealed interface State {
        data object Idle : State
        /** 正在拉取仓库。 */
        data class Fetching(val repoId: String) : State
        /** 正在启动服务。 */
        data class Starting(val repoId: String) : State
        /** 就绪。 */
        data class Ready(
            val repoId: String,
            val port: Int,
            val localUrl: String,
            val publicUrl: String?,
        ) : State
        /** 已拉取但不能运行（如 python 仓库）。 */
        data class FetchedOnly(val repoId: String, val reason: String) : State
        data class Failed(val message: String) : State
    }

    var state: State by mutableStateOf(State.Idle)
        private set

    /** 源模式：官方源 / 镜像源。 */
    enum class SourceMode(val label: String, val mirror: Boolean) {
        OFFICIAL("官方源", false),
        MIRROR("镜像源", true),
    }

    /** 源模式对应的 venera 源列表（给 venera-source 运行用）。 */
    fun enabledSources(mode: SourceMode): String =
        if (mode == SourceMode.OFFICIAL) OFFICIAL_SOURCES else MIRROR_SOURCES

    /**
     * 一键：拉取（如需）→ 启动。
     * @param repoId 所选仓库
     * @param mode   官方源 / 镜像源（同时影响拉取是否走镜像）
     */
    fun startOneClick(ctx: Context, repoId: String, mode: SourceMode) {
        if (state is State.Fetching || state is State.Starting) return
        val info = Repositories.byId(repoId)
        if (info == null) {
            state = State.Failed("未知仓库：$repoId")
            return
        }
        AppLog.i(TAG, "开始：${info.id}（${info.title}），模式=${mode.label}")
        scope.launch {
            try {
                // ① 拉取（幂等：已拉取直接返回）
                state = State.Fetching(repoId)
                val dir = if (info.runnable) {
                    // venera-source：优先用「已拉取的仓库」；如果没有，则用内置 vhost 兜底
                    val fetched = RepoFetcher.ensure(ctx, repoId, mirror = mode.mirror)
                    if (fetched != null && File(fetched, "dist/server.js").exists()) {
                        fetched
                    } else {
                        // 内置 vhost（assets/vhost.zip，去 sharp 精简版）
                        if (!Workspace.ensureReady(ctx)) {
                            state = State.Failed("内置工作区解压失败")
                            return@launch
                        }
                        Workspace.dir(ctx)
                    }
                } else {
                    // python 仓库：只能拉取存档
                    val fetched = RepoFetcher.ensure(ctx, repoId, mirror = mode.mirror)
                    if (fetched == null) {
                        state = State.Failed("拉取失败：$repoId")
                        return@launch
                    }
                    state = State.FetchedOnly(
                        repoId,
                        "已拉取到 ${fetched.absolutePath}（内置无 Python 运行时，需外部启动）",
                    )
                    AppLog.i(TAG, "已拉取（python 仓库，不启动）：$repoId")
                    return@launch
                }

                // ② 启动 Node（venera-source）
                state = State.Starting(repoId)
                AppLog.i(TAG, "启动内置 Node…（workdir=${dir.absolutePath}）")
                val env = mutableMapOf(
                    "ENABLED_SOURCES" to enabledSources(mode),
                    "LEGACY_SOURCE_KEYS" to "1",
                )
                // 如果有 venera 源文件目录（sources/），优先用内置构建里的
                val sourcesDir = File(dir, "sources")
                if (!sourcesDir.exists() || sourcesDir.listFiles()?.isEmpty() != false) {
                    // 尝试拉官方源文件（已存在则不重复下载）
                    RepoFetcher.fetchSources(ctx, sourcesDir, mirror = mode.mirror)
                }

                // server 入口：dist/server.js 或 server.js
                val serverEntry = when {
                    File(dir, "server.js").exists() -> File(dir, "server.js")
                    File(dir, "dist/server.js").exists() -> File(dir, "dist/server.js")
                    else -> null
                }
                if (serverEntry == null) {
                    state = State.Failed("找不到 server.js（$dir）")
                    return@launch
                }

                // NodeRuntime.start 期望目录里含 server.js；若入口在 dist，则调整
                val workDir = serverEntry.parentFile ?: dir
                if (!NodeRuntime.start(ctx, workDir, env)) {
                    state = State.Failed("内置 Node 启动失败")
                    return@launch
                }

                // ③ 等就绪
                AppLog.i(TAG, "等待服务就绪…")
                if (!NodeRuntime.awaitReady()) {
                    state = State.Failed("服务未就绪（超时）")
                    return@launch
                }
                val localUrl = "http://127.0.0.1:${NodeRuntime.port}"
                AppLog.i(TAG, "本机服务就绪：$localUrl")

                // ④ 起隧道
                var publicUrl: String? = null
                if (TunnelManager.available(ctx)) {
                    AppLog.i(TAG, "启动 Cloudflare 隧道…")
                    publicUrl = TunnelManager.start(ctx, NodeRuntime.port)
                } else {
                    AppLog.w(TAG, "cloudflared 不可用，跳过隧道")
                }

                state = State.Ready(repoId, NodeRuntime.port, localUrl, publicUrl)
                AppLog.i(TAG, "完成：本机 $localUrl / 公网 ${publicUrl ?: "无"}")
            } catch (t: Throwable) {
                AppLog.e(TAG, "异常：${t.message}", t)
                state = State.Failed(t.message ?: "未知错误")
            }
        }
    }

    /** 仅拉取（不启动）。 */
    fun fetchOnly(ctx: Context, repoId: String, mode: SourceMode) {
        if (state is State.Fetching || state is State.Starting) return
        scope.launch {
            state = State.Fetching(repoId)
            val dir = RepoFetcher.ensure(ctx, repoId, mirror = mode.mirror)
            state = if (dir != null) {
                AppLog.i(TAG, "拉取完成：$repoId")
                State.Idle
            } else {
                State.Failed("拉取失败：$repoId")
            }
        }
    }

    fun stop() {
        scope.launch {
            TunnelManager.stop()
            NodeRuntime.stop()
            state = State.Idle
        }
    }

    private const val OFFICIAL_SOURCES =
        "copy_manga,manga_dex,nhentai,picacg,ehentai,jm"
    private const val MIRROR_SOURCES =
        "copy_manga,manga_dex,nhentai,picacg,ehentai,jm,comick,hcomic,jcomic"
}