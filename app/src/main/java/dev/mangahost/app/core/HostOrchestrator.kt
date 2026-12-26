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
 * 宿主总编排：按所选仓库启动对应服务。
 *
 * 用户要求：
 *  - 「作者的每个仓库应该都可以（拉）」
 *  - 「检测是否已经拉取，拉取了就不重复拉，直接启动服务」
 *  - 「选哪个仓库就启动那个」
 *
 * 两类仓库：
 *  - node（RESTful-venera-source）：内置 Node 跑 dist/server.js
 *  - python（其余 7 个 bandcomic 仓库）：内置 Python（Termux 3.14）跑 index.py
 *
 * 流程：
 * ```
 * 选 repoId
 *   → RepoFetcher.ensureWithUpdateCheck  启动前查上游更新；无更新用本地副本
 *   → node  → NodeRuntime.start(...)   → awaitReady("/config")
 *   → python → PythonRuntime.start(...) → awaitReady("/")
 *   → TunnelManager.start(port)
 *   → Ready(repoId, port, localUrl, publicUrl)
 * ```
 */
object HostOrchestrator {
    private const val TAG = "Host"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tunnelJob: kotlinx.coroutines.Job? = null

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
            val lanUrl: String? = null,
        ) : State
        /** 已拉取但当前无法运行（例如缺入口/缺依赖）。 */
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
     * 一键：拉取（如需）→ 启动所选仓库对应的服务。
     * @param repoId 所选仓库
     * @param mode   官方源 / 镜像源（同时影响拉取是否走镜像）
     */
    fun startOneClick(ctx: Context, repoId: String, mode: SourceMode) {
        if (state is State.Fetching || state is State.Starting) return
        val info = RepoCatalog.byId(repoId)
        if (info == null) {
            state = State.Failed("未知仓库：$repoId")
            return
        }
        AppLog.i(TAG, "开始：${info.id}（${info.title}），${info.language}，模式=${mode.label}")
        // ★ 2026-12-20：换源只停 Node/Python，**不停隧道**。
        //   隧道固定在 LocalForwarder 的 8790 上；换源只 retarget 转发目标，
        //   老 URL 继续可用 → 不会每换一次源就向 Cloudflare 申请新隧道（429 根因）。
        stopServices()
        scope.launch {
            try {
                // ① 拉取前先检查上游是否更新（有更新自动拉）；无更新直接用本地
                state = State.Fetching(repoId)
                val fetched = RepoFetcher.ensureWithUpdateCheck(ctx, repoId, mirror = mode.mirror)
                if (fetched == null) {
                    state = State.Failed("拉取失败：$repoId")
                    return@launch
                }
                AppLog.i(TAG, "仓库就绪：${fetched.absolutePath}")

                // ② 按语言选运行时
                state = State.Starting(repoId)
                when (info.language) {
                    "node" -> startNode(ctx, info, fetched, mode)
                    "python" -> startPython(ctx, info, fetched)
                    else -> {
                        state = State.FetchedOnly(repoId, "不支持的仓库类型：${info.language}")
                        return@launch
                    }
                }
            } catch (t: Throwable) {
                AppLog.e(TAG, "异常：${t.message}", t)
                state = State.Failed(t.message ?: "未知错误")
            }
        }
    }

    private suspend fun startNode(ctx: Context, info: RepoInfo, dir: File, mode: SourceMode) {
        // 入口：优先用「已拉取的仓库」—— 但 GitHub 上的 venera-source 仓库
        // 既没有 dist/（需要 tsc 编译）也没有 node_modules，
        // 所以拉取的副本通常不可直接运行 → 回退到内置 vhost.zip（已带
        // dist + node_modules + sources，去 sharp 的精简构建）。
        val fetchedRunnable = File(dir, "dist/server.js").exists() &&
                File(dir, "node_modules").exists()
        val workDir: File
        if (fetchedRunnable) {
            workDir = dir
            AppLog.i(TAG, "使用已拉取的 venera-source（含 dist + node_modules）")
        } else {
            AppLog.i(TAG, "拉取的仓库缺 dist/node_modules → 使用内置 vhost.zip")
            if (!Workspace.ensureReady(ctx)) {
                state = State.Failed("内置工作区解压失败")
                return
            }
            workDir = Workspace.dir(ctx)
        }
        val env = mutableMapOf(
            "ENABLED_SOURCES" to enabledSources(mode),
            "LEGACY_SOURCE_KEYS" to "1",
        )
        // venera 的源文件（sources/ 目录）；已存在则不重复下载
        val sourcesDir = File(workDir, "sources")
        if (!sourcesDir.exists() || sourcesDir.listFiles()?.isEmpty() != false) {
            RepoFetcher.fetchSources(ctx, sourcesDir, mirror = mode.mirror)
        }
        if (!NodeRuntime.start(ctx, workDir, env)) {
            state = State.Failed("内置 Node 启动失败")
            return
        }
        AppLog.i(TAG, "等待 Node 服务就绪…")
        if (!NodeRuntime.awaitReady()) {
            state = State.Failed("Node 服务未就绪（超时）")
            return
        }
        finishReady(ctx, info.id, NodeRuntime.port)
    }

    private suspend fun startPython(ctx: Context, info: RepoInfo, dir: File) {
        // 入口：index.py（Flask app 定义在 cloud-functions/backend.py）
        val entry = when {
            File(dir, "index.py").exists() -> "index.py"
            File(dir, "cloud-functions/backend.py").exists() -> "cloud-functions/backend.py"
            else -> null
        }
        if (entry == null) {
            state = State.FetchedOnly(info.id, "找不到 index.py（${dir.absolutePath}）")
            return
        }
        AppLog.i(TAG, "启动内置 Python…（${dir.absolutePath}/$entry）")
        val jmDomains = if (info.id.contains("jmcomic")) {
            env("mangahost_jm")
        } else emptyMap()
        if (!PythonRuntime.start(ctx, dir, entry, jmDomains)) {
            state = State.Failed("内置 Python 启动失败")
            return
        }
        AppLog.i(TAG, "等待 Python 服务就绪…")
        // 聚合源有启动门：/config 在子源起来前不会返 200，所以用严格判定探 /config。
        // 单源（有 cloud-functions/backend.py）探 / 即可（这些源没有 / 路由，404 也算已监听）。
        val isAggregator = File(dir, "cloud-functions/aggregator.py").isFile
        val ok = if (isAggregator) {
            PythonRuntime.awaitReady(probePath = "/config", strictConfig = true, timeoutMs = 60_000)
        } else {
            PythonRuntime.awaitReady(probePath = "/")
        }
        if (!ok) {
            state = State.Failed("Python 服务未就绪（超时）")
            return
        }
        finishReady(ctx, info.id, PythonRuntime.port)
    }

    private suspend fun finishReady(ctx: Context, repoId: String, port: Int) {
        val localUrl = "http://127.0.0.1:$port"
        val lanUrl = lanAddress(port)
        AppLog.i(TAG, "本机服务就绪：$localUrl")

        // ★ 2026-12-20：隧道永远指向 LocalForwarder 的固定端口（8790）。
        //   换源只改转发目标，隧道进程与公网 URL 都不动 → 不再重复申请（429 根因）。
        val tunnelTarget = LocalForwarder.LISTEN_PORT
        if (!LocalForwarder.ensureStarted(tunnelTarget)) {
            AppLog.w(TAG, "本机转发启动失败，跳过隧道")
            state = State.Ready(repoId, port, localUrl, null, lanUrl)
            return
        }
        LocalForwarder.retarget(port)

        // 已有可用隧道且目标端口一致 → 直接复用，不再向 Cloudflare 申请
        val oldUrl = TunnelManager.url
        if (TunnelManager.reusable(tunnelTarget) && oldUrl != null) {
            AppLog.i(TAG, "复用已有隧道：$oldUrl（不重新申请）")
            state = State.Ready(repoId, port, localUrl, oldUrl, lanUrl)
            return
        }

        // ★ 先把本机/局域网用起来，隧道后台申请（429 重试可能很慢）
        state = State.Ready(repoId, port, localUrl, null, lanUrl)
        AppLog.i(TAG, "完成：本机 $localUrl / 局域网 ${lanUrl ?: "无"} / 公网 隧道后台申请中…")

        if (!TunnelManager.available(ctx)) {
            AppLog.w(TAG, "cloudflared 不可用，跳过隧道")
            return
        }
        AppLog.i(TAG, "启动 Cloudflare 隧道（→ 127.0.0.1:$tunnelTarget）…")
        tunnelJob?.cancel()
        tunnelJob = scope.launch {
            val publicUrl = TunnelManager.startWithRetry(ctx, tunnelTarget)
            if (publicUrl != null) {
                val cur = state as? State.Ready
                if (cur != null && cur.repoId == repoId && cur.port == port) {
                    state = State.Ready(repoId, port, localUrl, publicUrl, lanUrl)
                }
                AppLog.i(TAG, "公网就绪：$publicUrl")
            } else {
                AppLog.w(TAG, "隧道未拿到（${TunnelManager.lastError ?: "未知"}），仅本机/局域网可用")
            }
        }
    }

    /** 本机 IP 访问地址（只认 Wi-Fi），拿不到返回 null。
     *
     * 旧实现取「第一个非回环 IPv4」，在开了 VPN/代理的手机会拿到 tun 网段
     * （实测 `Meta` → `198.18.0.1/30`）或蜂窝 `rmnet`，手表根本路由不到。
     * 只认 `wlan*` / `eth*` / `ap*` 这类真正可被同网段设备访问的接口。
     */
    private fun lanAddress(port: Int): String? = runCatching {
        val ifaces = java.net.NetworkInterface.getNetworkInterfaces() ?: return null
        var ip: String? = null
        for (ni in ifaces) {
            if (!ni.isUp || ni.isLoopback) continue
            val name = ni.name
            if (!(name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("ap"))) continue
            for (ia in ni.inetAddresses) {
                if (ia.isLoopbackAddress) continue
                val host = ia.hostAddress ?: continue
                if (host.contains(':')) continue   // 只用 IPv4
                ip = host
                break
            }
            if (ip != null) break
        }
        ip?.let { "http://$it:$port" }
    }.getOrNull()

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

    /** 只停本地服务（换源时用）；**保留隧道与转发器**，URL 可继续复用。 */
    private fun stopServices() {
        runCatching { NodeRuntime.stop() }
        runCatching { PythonRuntime.stop() }
    }

    /** 全停：服务 + 转发器 + 隧道（用户点「停止服务」/ 退出时用）。 */
    private fun stopRuntimes() {
        runCatching { tunnelJob?.cancel() }
        tunnelJob = null
        stopServices()
        runCatching { LocalForwarder.stop() }
        runCatching { TunnelManager.stop() }
    }

    fun stop() {
        scope.launch {
            stopRuntimes()
            state = State.Idle
        }
    }

    private const val OFFICIAL_SOURCES =
        "copy_manga,manga_dex,nhentai,picacg,ehentai,jm"
    private const val MIRROR_SOURCES =
        "copy_manga,manga_dex,nhentai,picacg,ehentai,jm,comick,hcomic,jcomic"

    private val JM_DOMAINS = listOf(
        "www.cdnutc.cc",
        "www.cdngwc.net",
        "www.cdngwc.club",
        "www.cdnutc.me",
    )

    private fun env(key: String): Map<String, String> = when (key) {
        "mangahost_jm" -> mapOf("JM_DOMAINS" to JM_DOMAINS.joinToString(","))
        else -> emptyMap()
    }
}
