package dev.mangahost.app.core

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Cloudflare 快速隧道（trycloudflare.com）。
 *
 * 机制与 pk-node 的 tunnel.js 一致：
 *  - cloudflared 用 **Termux GOOS=android 构建**（DNS 走 bionic getaddrinfo → netd）
 *    打包成 libcloudflared.so 放 jniLibs（W^X 下 nativeLibraryDir 才能执行）
 *  - `tunnel --url http://127.0.0.1:<port> --no-autoupdate --edge-ip-version 4 --protocol http2`
 *  - 从 stdout/stderr 正则抓 `https://xxx.trycloudflare.com`
 *
 * ## ★ 2026-12-19 修（用户日志：429 之后干等 40 秒）
 *
 * 旧实现只认「URL 行」→ Cloudflare 回 `quick tunnel provisioning failed with
 * status 429`（匿名 quick tunnel 按 IP 限流）时识别不到，只能等满
 * `latch.await(40s)` 才返回 → 日志里 21:38:04 429、21:38:44 才「完成：公网 无」。
 *
 * 现在：读流线程同时识别 **429 / 其它 ERROR / 进程退出** → 立即 countDown 快速失败，
 * `lastError` 写明原因；`startWithRetry()` 带退避重试（429 通常几十秒后恢复）。
 */
object TunnelManager {
    private const val TAG = "Tunnel"
    private val URL_RE = Regex("""(https://[a-z0-9][a-z0-9-]*\.trycloudflare\.com)""", RegexOption.IGNORE_CASE)
    private val FAIL_RE = Regex("""provisioning failed with status (\d+)""", RegexOption.IGNORE_CASE)

    @Volatile
    private var process: Process? = null

    @Volatile
    var url: String? = null
        private set

    @Volatile
    var lastError: String? = null
        private set

    /** 是否被 Cloudflare 限流（429）。UI / 重试逻辑用。 */
    @Volatile
    var rateLimited: Boolean = false
        private set

    val isRunning: Boolean
        get() = process?.let { runCatching { it.isAlive }.getOrDefault(false) } ?: false

    private fun cloudflaredExe(ctx: Context): File =
        File(ctx.applicationInfo.nativeLibraryDir, "libcloudflared.so")

    fun available(ctx: Context): Boolean = cloudflaredExe(ctx).exists()

    /**
     * 启动一次隧道（阻塞直到拿到 url / 明确失败 / 超时）。
     * @param localPort 本地服务端口
     * @param timeoutMs 等待 url 的超时
     * @return 公网 URL，失败返回 null（看 [lastError]）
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
        rateLimited = false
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
                for (k in listOf("HTTPS_PROXY", "https_proxy", "HTTP_PROXY", "http_proxy", "ALL_PROXY", "all_proxy")) {
                    remove(k)
                }
            }
            pb.redirectErrorStream(true)
            val p = pb.start()
            process = p

            val latch = CountDownLatch(1)
            val errRef = AtomicReference<String?>(null)
            val rlRef = AtomicReference(false)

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
                                return@forEachLine
                            }
                        }
                        if (latch.count > 0) {
                            // ① 429 限流（或其它 status 失败）→ 快速失败
                            FAIL_RE.find(line)?.let { m ->
                                val code = m.groupValues[1]
                                if (code == "429") {
                                    rlRef.set(true)
                                    errRef.set("Cloudflare 限流 429（匿名 quick tunnel 配额用尽，稍后重试）")
                                } else {
                                    errRef.set("Cloudflare 返回 $code")
                                }
                                latch.countDown()
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; name = "tunnel-reader" }.start()

            // 进程退出也要唤醒（否则同样干等满 timeout）
            Thread {
                runCatching {
                    val code = p.waitFor()
                    if (latch.count > 0) {
                        errRef.compareAndSet(null, "cloudflared 已退出（exit=$code）")
                        latch.countDown()
                    }
                }
            }.apply { isDaemon = true; name = "tunnel-wait" }.start()

            val got = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            if (got) {
                val e = errRef.get()
                if (e != null) {
                    lastError = e
                    rateLimited = rlRef.get()
                    AppLog.w(TAG, "隧道失败：$e")
                }
            } else {
                lastError = "等待隧道超时（${timeoutMs}ms）"
                AppLog.w(TAG, lastError!!)
            }
            url
        }.getOrElse {
            lastError = "启动隧道失败：${it.message}"
            AppLog.e(TAG, lastError!!, it)
            null
        }
    }

    /**
     * 带退避重试的启动：429 通常几十秒后恢复。
     * @param attempts  最多尝试次数
     * @param backoffMs 每次失败后的等待（线性递增）
     */
    fun startWithRetry(
        ctx: Context,
        localPort: Int,
        attempts: Int = 3,
        backoffMs: Long = 20_000,
        timeoutMs: Long = 40_000,
    ): String? {
        var last: String? = null
        for (i in 1..attempts) {
            val u = start(ctx, localPort, timeoutMs)
            if (u != null) return u
            last = lastError
            if (i < attempts) {
                val wait = backoffMs * i
                AppLog.w(TAG, "隧道第 $i 次失败（${last ?: "未知"}），${wait / 1000}s 后重试…")
                runCatching { Thread.sleep(wait) }
            }
        }
        lastError = last
        return null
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