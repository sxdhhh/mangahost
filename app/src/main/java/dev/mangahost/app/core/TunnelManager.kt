package dev.mangahost.app.core

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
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
 * ## 生命周期（2026-12-20 关键修复，用户报「换源后 429 限流」）
 *
 * 旧行为每次换源都会：
 *    `stopRuntimes()` → `TunnelManager.stop()` 杀掉 cloudflared 进程
 *    → `finishReady` 又起一条新的 quick tunnel → **每次换源都向 Cloudflare 申请一条**
 * 匿名 quick tunnel 按 IP 计申请数，换几次源就撞 429。
 *
 * 而且旧 `stop()` 只 destroy process，`startWithRetry()` 里的 `Thread.sleep` 和
 * `start()` 里的 `latch.await` **都不是协程/线程取消点** → 旧 loop 还会继续申请，
 * 形成「停了又起」的僵尸申请。
 *
 * 现在：
 *  - `generation`（AtomicLong）令牌：`stop()` 递增它并 interrupt 等待；`start()` /
 *    `startWithRetry()` 每一步都检查自己的 gen 是否还是当前 → 变了就立刻返回，不再申请；
 *  - `stop()` 等待 reader 线程退出，不留下竞争；
 *  - 更换服务（Node↔Python）时，由 HostOrchestrator 决定是否复用已有 URL：
 *    端口固定（8780/8890）→ 存活隧道可以直接复用，**不重新申请**。
 *  - 429 退避改为指数（20s → 40s → 80s），最多 3 次，避免每 20s 锤一次。
 */
object TunnelManager {
    private const val TAG = "Tunnel"
    private val URL_RE = Regex("""(https://[a-z0-9][a-z0-9-]*\.trycloudflare\.com)""", RegexOption.IGNORE_CASE)
    private val FAIL_RE = Regex("""provisioning failed with status (\d+)""", RegexOption.IGNORE_CASE)

    /** 当前有效的「运行代次」；stop() 会 +1，让旧 loop 自检退出。 */
    private val generation = AtomicLong(0)

    @Volatile
    private var process: Process? = null

    @Volatile
    private var readerThread: Thread? = null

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

    /** 隧道成功建立时指向的本地端口（用于判断能否复用）。 */
    @Volatile
    var targetPort: Int = 0
        private set

    val isRunning: Boolean
        get() = process?.let { runCatching { it.isAlive }.getOrDefault(false) } ?: false

    private fun cloudflaredExe(ctx: Context): File =
        File(ctx.applicationInfo.nativeLibraryDir, "libcloudflared.so")

    fun available(ctx: Context): Boolean = cloudflaredExe(ctx).exists()

    /** 已有隧道且仍存活、端口一致 → 可直接复用，不重新申请。 */
    fun reusable(port: Int): Boolean =
        isRunning && url != null && targetPort == port && lastError == null

    private fun currentGen(): Long = generation.get()

    /** 等待 latch 但能被 generation 变化打断（每 100ms 巡一次）。 */
    private fun awaitInterruptible(latch: CountDownLatch, timeoutMs: Long, gen: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (generation.get() != gen) return false
            if (latch.await(100, TimeUnit.MILLISECONDS)) return true
        }
        return latch.count == 0L
    }

    /**
     * 启动一次隧道（阻塞直到拿到 url / 明确失败 / 超时 / 被取代）。
     * @param localPort 本地服务端口
     * @param timeoutMs 等待 url 的超时
     * @return 公网 URL，失败返回 null（看 [lastError]）
     */
    fun start(ctx: Context, localPort: Int, timeoutMs: Long = 40_000): String? {
        // 复用：进程活着、端口一致、已有 URL → 直接返回，不再向 Cloudflare 申请
        if (isRunning && url != null && targetPort == localPort && lastError == null) return url
        val exe = cloudflaredExe(ctx)
        if (!exe.exists()) {
            lastError = "找不到 cloudflared：${exe.absolutePath}"
            AppLog.e(TAG, lastError!!)
            return null
        }
        lastError = null
        rateLimited = false
        url = null
        targetPort = localPort
        val myGen = currentGen()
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
                // 2026-12-22 日志：cloudflared 在 Android 上用 Go resolver 走 [::1]:53
                // → read udp [::1]:53 connection refused（_v2-origintunneld SRV 解析失败）。
                // 强制走 cgo（Android bionic 的 getaddrinfo → netd）即可解析成功。
                put("GODEBUG", "netdns=cgo")
            }
            pb.redirectErrorStream(true)
            val p = pb.start()
            // 启动前若 generation 已被 stop() 推进（并发换源），立刻撤销这次申请
            if (currentGen() != myGen) {
                runCatching { p.destroyForcibly() }
                lastError = "已被取代"
                return null
            }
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
                                } else if (code == "401") {
                                    rlRef.set(true)
                                    errRef.set("Cloudflare 401（匿名隧道不再可用，不再重试）")
                                } else {
                                    errRef.set("Cloudflare 返回 $code")
                                }
                                latch.countDown()
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; name = "tunnel-reader" }.also { readerThread = it }.start()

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

            val got = awaitInterruptible(latch, timeoutMs, myGen)
            if (currentGen() != myGen) {
                // 被 stop()/新一次 start() 取代：不要动 url/lastError（可能是新隧道写下的）
                AppLog.i(TAG, "隧道启动已被新的操作取代，提前结束")
                return null
            }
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
     * 带指数退避的启动：429 通常几十秒~几分钟后恢复。
     * 每一步都检查 generation → 被 stop() 取代时立刻退出，不再申请。
     *
     * @param attempts  最多尝试次数
     * @param backoffMs 首次等待；之后 2 倍递增（20s → 40s → 80s）
     */
    fun startWithRetry(
        ctx: Context,
        localPort: Int,
        attempts: Int = 3,
        backoffMs: Long = 20_000,
        timeoutMs: Long = 40_000,
    ): String? {
        val myGen = currentGen()
        var last: String? = null
        var wait = backoffMs
        for (i in 1..attempts) {
            if (currentGen() != myGen) return null
            val u = start(ctx, localPort, timeoutMs)
            if (u != null) return u
            if (currentGen() != myGen) return null
            last = lastError
            if (rateLimited) break
            if (i < attempts) {
                AppLog.w(TAG, "隧道第 $i 次失败（${last ?: "未知"}），${wait / 1000}s 后重试…")
                // 分段 sleep，可被 stop() 打断
                val end = System.currentTimeMillis() + wait
                while (System.currentTimeMillis() < end) {
                    if (currentGen() != myGen) return null
                    runCatching { Thread.sleep(100) }
                }
                wait *= 2
            }
        }
        lastError = last
        return null
    }

    /**
     * 停止隧道（可打断正在等待的 start/startWithRetry）。
     * @param clearUrl 是否清空公网 URL（默认 true；换源复用场景由调用方决定）
     */
    fun stop(clearUrl: Boolean = true) {
        generation.incrementAndGet()          // 让旧 loop 自检退出
        val p = process
        process = null
        if (p != null) {
            runCatching {
                p.destroy()
                if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly()
            }
        }
        readerThread?.interrupt()
        readerThread = null
        if (clearUrl) {
            url = null
            targetPort = 0
            AppLog.i(TAG, "隧道已停止")
        } else {
            AppLog.i(TAG, "隧道等待被中断（保留 URL 复用）")
        }
    }
}