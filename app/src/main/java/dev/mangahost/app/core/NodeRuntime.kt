package dev.mangahost.app.core

import android.content.Context
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * 内置 Node 运行时 —— 运行 venera-source-converter 的纯 JS 服务。
 *
 * 与 cn.apixiaoyuan.app 的 NodeRuntime.kt 同源机制（同一套 libnode.so 方案）：
 *  - libnode.so 是 Termux 编译的 Android 版 node（ELF 解释器 /system/bin/linker64）
 *  - W^X 只允许从 nativeLibraryDir 执行，故打包成 libnode.so 放 jniLibs
 *  - LD_LIBRARY_PATH 必须带 /system/lib64（否则 DNS 解析 SIGABRT）
 *  - 端口动态挑（默认 8780 起），避免被占
 *
 * 服务本体：venera-source-converter（作者 bandcomic 的多源聚合器）
 *  - 运行时只需要 fastify / @fastify/cors / cheerio（纯 JS）
 *  - **sharp 已移除**（原生模块，x86_64 linux 产物在 Android arm64 用不了）
 *  - 依赖随 APK assets 打包，首次启动解压到 filesDir
 */
object NodeRuntime {
    private const val TAG = "NodeRuntime"
    const val DEFAULT_PORT = 8780

    @Volatile
    var port: Int = DEFAULT_PORT
        private set

    @Volatile
    private var process: Process? = null

    /** 当前运行的 workspace 目录（venera-source-converter 解压位置）。 */
    @Volatile
    var workspaceDir: File? = null
        private set

    val isRunning: Boolean
        get() = process?.let { runCatching { it.isAlive }.getOrDefault(false) } ?: false

    private fun nativeLibDir(ctx: Context): String = ctx.applicationInfo.nativeLibraryDir

    private fun libPath(ctx: Context): String = nativeLibDir(ctx) + ":/system/lib64"

    private fun nodeExe(ctx: Context): File = File(nativeLibDir(ctx), "libnode.so")

    /** 找空闲端口（从 DEFAULT_PORT 往上找）。 */
    private fun pickFreePort(): Int {
        var p = DEFAULT_PORT
        while (p < DEFAULT_PORT + 40) {
            val ok = runCatching {
                java.net.ServerSocket().use { s ->
                    s.bind(java.net.InetSocketAddress("127.0.0.1", p))
                    true
                }
            }.getOrDefault(false)
            if (ok) return p
            p++
        }
        return DEFAULT_PORT
    }

    /**
     * 启动内置 Node 服务。
     * @param workspaceDir 含 server.js 的目录
     * @param env 额外环境变量（如 ENABLED_SOURCES）
     */

    /** 读 Android 系统 HTTP 代理（`Settings.Global.HTTP_PROXY`，形如 `host:port`）→ `http://host:port`。 */
    private fun systemProxyUrl(ctx: Context): String? = runCatching {
        val raw = android.provider.Settings.Global.getString(ctx.contentResolver, android.provider.Settings.Global.HTTP_PROXY)
        if (raw.isNullOrBlank() || raw == ":0" || raw.startsWith("|")) return null
        val hostPort = raw.substringBefore("|")
        if (hostPort.isBlank() || hostPort.startsWith(":")) null else "http://$hostPort"
    }.getOrNull()

    fun start(ctx: Context, workspaceDir: File, env: Map<String, String> = emptyMap()): Boolean {
        if (isRunning) return true
        val exe = nodeExe(ctx)
        if (!exe.exists()) {
            logE("找不到 node 可执行文件：${exe.absolutePath}")
            return false
        }
        val server = File(workspaceDir, "server.js")
        if (!server.exists()) {
            logE("找不到 server.js：${server.absolutePath}")
            return false
        }
        val chosenPort = pickFreePort()
        port = chosenPort
        this.workspaceDir = workspaceDir
        return runCatching {
            val pb = ProcessBuilder(exe.absolutePath, server.absolutePath)
            pb.directory(workspaceDir)
            pb.environment().apply {
                put("LD_LIBRARY_PATH", libPath(ctx))
                put("NODE_ENV", "production")
                put("DEPLOY_TARGET", "server")
                put("PORT", chosenPort.toString())
                put("PUBLIC_URL", "http://127.0.0.1:$chosenPort")
                put("CACHE_DRIVER", "memory")
                put("IMAGE_CACHE_DRIVER", "none")
                put("CACHE_DIR", File(workspaceDir, "data/cache").absolutePath)
                put("IMAGE_CACHE_DIR", File(workspaceDir, "data/images").absolutePath)
                put("STORAGE_DIR", File(workspaceDir, "data/storage").absolutePath)
                put("ENABLE_RELOAD", "true")
                put("LEGACY_SOURCE_KEYS", "1")
                // TZ：Android 没有 /usr/share/zoneinfo，留给 bionic
                put("TZ", java.util.TimeZone.getDefault().id)
                // NODE_OPTIONS 限制堆，手机内存紧
                put("NODE_OPTIONS", "--max-old-space-size=256")
                // vhost 内部 fetch 的超时（默认 8s，开代理时容易 502）→ 放宽到 20s
                put("NETWORK_TIMEOUT_MS", "20000")
                // 如果系统设了 HTTP 代理（如 mihomo 的「系统代理」模式），把代理传给 node：
                // Node 24 的 fetch（undici）默认不读 HTTP_PROXY，要 NODE_USE_ENV_PROXY=1。
                systemProxyUrl(ctx)?.let { proxy ->
                    put("HTTP_PROXY", proxy)
                    put("HTTPS_PROXY", proxy)
                    put("NO_PROXY", "127.0.0.1,localhost,::1")
                    put("NODE_USE_ENV_PROXY", "1")
                }
                // 用户选定的源清单（官方 / 镜像）
                for ((k, v) in env) put(k, v)
            }
            pb.redirectErrorStream(true)
            val p = pb.start()
            process = p
            // stdout/stderr → logcat + 文件日志
            Thread {
                runCatching {
                    p.inputStream.bufferedReader().forEachLine { line ->
                        Log.i(TAG, line)
                        AppLog.i(TAG, line)
                    }
                }
            }.apply { isDaemon = true; name = "venera-stdout" }.start()
            Thread {
                runCatching {
                    val code = p.waitFor()
                    AppLog.w(TAG, "内置 node 已退出：exitCode=$code")
                }
            }.apply { isDaemon = true; name = "venera-wait" }.start()
            logI("内置 node 已启动：alive=${isAlive(p)} port=$chosenPort dir=${workspaceDir.absolutePath}")
            true
        }.getOrElse {
            logE("启动内置 node 失败：${it.message}", it)
            false
        }
    }

    fun stop() {
        val p = process ?: return
        process = null
        runCatching {
            p.destroy()
            if (!waitFor(p, 3, TimeUnit.SECONDS)) p.destroyForcibly()
        }
        logI("内置 node 已停止")
    }

    /** 等就绪：探 /config（venera-source-converter 的配置端点，200 即就绪）。 */
    fun awaitReady(timeoutMs: Long = 25_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        var lastCode = -1
        while (System.currentTimeMillis() < deadline) {
            if (!isRunning) {
                logE("等待就绪期间 node 进程已退出")
                return false
            }
            lastCode = probe("/config")
            if (lastCode == 200) return true
            runCatching { Thread.sleep(400) }
        }
        logE("等待就绪超时（${timeoutMs}ms），最后探测返回=$lastCode")
        return false
    }

    private fun probe(path: String): Int = runCatching {
        val conn = (URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection).apply {
            connectTimeout = 1500
            readTimeout = 2000
            requestMethod = "GET"
        }
        try {
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(-1)

    private fun isAlive(p: Process): Boolean = runCatching { p.isAlive }.getOrDefault(false)

    private fun waitFor(p: Process, t: Long, unit: TimeUnit): Boolean =
        runCatching { p.waitFor(t, unit) }.getOrDefault(false)

    private fun logI(msg: String) {
        Log.i(TAG, msg)
        AppLog.i(TAG, msg)
    }

    private fun logE(msg: String, t: Throwable? = null) {
        Log.e(TAG, msg, t)
        AppLog.e(TAG, msg, t)
    }
}