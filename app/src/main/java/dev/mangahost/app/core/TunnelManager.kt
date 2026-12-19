package dev.mangahost.app.core

import android.content.Context
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Cloudflare 快速隧道（trycloudflare.com）。
 *
 * 机制与 pk-node 的 tunnel.js 一致：
 *  - cloudflared 用 **Termux GOOS=android 构建**（DNS 走 bionic getaddrinfo → netd）
 *    打包成 libcloudflared.so 放 jniLibs（W^X 下 nativeLibraryDir 才能执行）
 *  - `tunnel --url http://127.0.0.1:<port> --no-autoupdate --edge-ip-version 4 --protocol http2`
 *  - 从 stdout/stderr 正则抓 `https://xxx.trycloudflare.com`
 *
 * 与 pk-node 的差异：本应用**不解析证书/不需要令牌**，纯出一条可访问的公网 URL。
 */
object TunnelManager {
    private const val TAG = "Tunnel"
    private val URL_RE = Regex("""(https://[a-z0-9][a-z0-9-]*\.trycloudflare\.com)""", RegexOption.IGNORE_CASE)

    @Volatile
    private var process: Process? = null

    @Volatile
    var url: String? = null
        private set

    @Volatile
    var lastError: String? = null
        private set

    val isRunning: Boolean
        get() = process?.let { runCatching { it.isAlive }.getOrDefault(false) } ?: false

    private fun cloudflaredExe(ctx: Context): File =
        File(ctx.applicationInfo.nativeLibraryDir, "libcloudflared.so")

    fun available(ctx: Context): Boolean = cloudflaredExe(ctx).exists()

    /**
     * 启动隧道（阻塞直到拿到 url 或超时）。
     * @param localPort 本地 Node 服务端口
     * @param timeoutMs 等待 url 的超时
     * @return 公网 URL，失败返回 null
     */
    fun start(ctx: Context, localPort: Int, timeoutMs: Long = 40_000): String? {
        if (isRunning && url != null) return url
        val exe = cloudflaredExe(ctx)
        if (!exe.exists()) {
            lastError = "找不到 cloudflared：${exe.absolutePath}"
            AppLog.e(TAG, lastError!!)
            return null
        }
        lastError = null
        url = null
        return runCatching {
            val target = "http://127.0.0.1:$localPort"
            val pb = ProcessBuilder(
                exe.absolutePath,
                "tunnel", "--url", target,
                "--no-autoupdate",
                "--edge-ip-version", "4",
                "--protocol", "http2",
            )
            pb.environment().apply {
                put("LD_LIBRARY_PATH", ctx.applicationInfo.nativeLibraryDir + ":/system/lib64")
                // 清掉任何代理，避免残留影响直连
                for (k in listOf("HTTPS_PROXY", "https_proxy", "HTTP_PROXY", "http_proxy", "ALL_PROXY", "all_proxy")) {
                    remove(k)
                }
            }
            pb.redirectErrorStream(true)
            val p = pb.start()
            process = p

            // 读输出抓 URL（阻塞在独立线程上，这里用 latch 等）
            val latch = java.util.concurrent.CountDownLatch(1)
            Thread {
                runCatching {
                    p.inputStream.bufferedReader().forEachLine { line ->
                        Log.i(TAG, line)
                        AppLog.i(TAG, line)
                        if (url == null) {
                            URL_RE.find(line)?.groupValues?.get(1)?.let { found ->
                                url = found
                                AppLog.i(TAG, "隧道已就绪：$found")
                                latch.countDown()
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; name = "tunnel-reader" }.start()

            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            url
        }.getOrElse {
            lastError = "启动隧道失败：${it.message}"
            AppLog.e(TAG, lastError!!, it)
            null
        }
    }

    fun stop() {
        val p = process ?: return
        process = null
        runCatching {
            p.destroy()
            if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly()
        }
        url = null
        AppLog.i(TAG, "隧道已停止")
    }
}