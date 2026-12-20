package dev.mangahost.app.core

import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

/**
 * 本机端口转发器（透明 TCP 代理）。
 *
 * ## 为什么需要它（2026-12-20，用户报「换源后 Cloudflare 429 限流」）
 *
 * Cloudflare `trycloudflare` 的匿名 quick tunnel：
 *  - 一条隧道绑定一个 `--url`，**运行中不能改**；
 *  - 按 IP 限制「新建隧道」次数；每换一次源就申请一条 → 几次就 429。
 *
 * 而本 App 换源时本地服务端口也会变（Node=8780，Python=8890）：
 *  换源 → 停旧服务 → 起新服务（新端口）→ 隧道 `--url` 失效 → 只能重建 → 429。
 *
 * 解法：**隧道永远指向固定端口（8790）**，本类把 8790 透明转发到
 * 「当前正在跑的那个服务端口」。换源只 `retarget(newPort)`，
 * 隧道进程和公网 URL 原封不动 → **不再重新申请 quick tunnel**。
 *
 * 实现：`accept()` 循环 + 每连接两条 copy 线程（纯阻塞 BIO，日志一条几十行级别，
 * 走的是云隧道的低速公网链路，BIO 完全够；不引入 Netty 等重依赖）。
 */
object LocalForwarder {
    private const val TAG = "Forwarder"

    /** 隧道固定的接入端口（避开 8780/8890）。 */
    const val LISTEN_PORT = 8790

    @Volatile
    private var server: ServerSocket? = null

    @Volatile
    private var acceptThread: Thread? = null

    /** 当前转发目标（Node 8780 / Python 8890 ...）。 */
    @Volatile
    var targetPort: Int = 0
        private set

    val isRunning: Boolean
        get() = server?.let { runCatching { !it.isClosed }.getOrDefault(false) } ?: false

    private val connSeq = AtomicInteger(0)

    /**
     * 确保监听已启动（幂等）。
     * @param port 目标服务端口（默认取当前 targetPort）
     * @return 是否监听成功
     */
    fun ensureStarted(port: Int = LISTEN_PORT): Boolean {
        if (isRunning) return true
        return runCatching {
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress("127.0.0.1", port))
            server = ss
            acceptThread = Thread({ acceptLoop(ss) }, "fwd-accept").apply {
                isDaemon = true
                start()
            }
            AppLog.i(TAG, "本机转发已启动：127.0.0.1:$port → 目标端口待设置")
            true
        }.getOrElse {
            AppLog.e(TAG, "本机转发启动失败：${it.message}", it)
            false
        }
    }

    /** 换源时只改转发目标，不动隧道。 */
    fun retarget(port: Int) {
        targetPort = port
        AppLog.i(TAG, "转发目标 → 127.0.0.1:$port")
    }

    fun stop() {
        val ss = server
        server = null
        runCatching { ss?.close() }
        acceptThread?.interrupt()
        acceptThread = null
        targetPort = 0
        AppLog.i(TAG, "本机转发已停止")
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (!ss.isClosed) {
            val client = runCatching { ss.accept() }.getOrNull() ?: break
            val dst = targetPort
            if (dst <= 0) {
                runCatching { client.close() }
                continue
            }
            val id = connSeq.incrementAndGet()
            Thread({ pipe(client, dst, id) }, "fwd-conn-$id").apply { isDaemon = true }.start()
        }
    }

    /** 单条连接：建到目标端口的 socket，然后双向 copy。 */
    private fun pipe(client: Socket, dstPort: Int, id: Int) {
        val upstream = runCatching {
            Socket().apply {
                tcpNoDelay = true
                connect(InetSocketAddress("127.0.0.1", dstPort), 3000)
            }
        }.getOrNull()
        if (upstream == null) {
            runCatching { client.close() }
            return
        }
        val t1 = Thread({ copy(client, upstream, id) }, "fwd-c2u-$id").apply { isDaemon = true }
        val t2 = Thread({ copy(upstream, client, id) }, "fwd-u2c-$id").apply { isDaemon = true }
        t1.start(); t2.start()
    }

    private fun copy(from: Socket, to: Socket, id: Int) {
        runCatching {
            val i: InputStream = from.getInputStream()
            val o: OutputStream = to.getOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = i.read(buf)
                if (n < 0) break
                o.write(buf, 0, n)
                o.flush()
            }
        }
        runCatching { to.shutdownOutput() }
        runCatching { from.close() }
        runCatching { to.close() }
    }
}