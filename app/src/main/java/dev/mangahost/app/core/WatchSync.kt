package dev.mangahost.app.core

import android.content.Context
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 手表「腕上漫画」（`moe.yzf.comic`）协议对端 —— 手机侧扮演 AstroBox 插件
 * 「腕上漫画同步器」（`bandcomic_AstroBox-Plugin`）的角色，但**不改手表端任何代码**。
 *
 * 协议全部照手表端源码实现（`bandcomic/src/components/`）：
 *
 *  1. **tag 命名空间**（`interconnfetch.js`）—— 网桥 fetch：
 *     - 手表发 `{tag:"__hs__", count:0, caps:{...}}`，本端回 `count+1` 直到 ≥2；
 *     - 手表发 `{tag:"fetch", id, url, options}`，本端做 HTTP 后回 `{tag:"fetch", id, resp}`；
 *     - 大响应走 `fetch-chunk` 分片 + 手表回 `fetch-ack`（ack = 下一个期望 seq）。
 *  2. **type 命名空间**（`dataBridge.js`）—— 数据桥：
 *     - 握手：本端发 `{type:"hs_ping", session, caps}`，手表回 `{type:"hs_pong", session, settings, caps}`；
 *     - 下发源：`{type:"source_config", configs:[{key:{name,apiUrl,detailPath,photoPath,searchPath}}]}`
 *       与 `{type:"cookie", key:value, ...}`；
 *     - 拉书架：本端发 `{type:"request_data"}`，手表依次回 `app_data_header` →
 *       `app_data_comic` → `app_data_source` → `app_data_done` → `cover_data_chunk` → `cover_done`，
 *       每条需本端回 `app_data_ack {index}` / `cover_ack {name}`（停等协议）。
 *
 * 注：本端 `hs_ping` 的 caps **不声明 `syncWindow`** —— 手表看到没有 syncWindow 就走
 * `sendAppDataBatched`（逐条停等 + app_data_ack），比滑窗简单且与旧版插件兼容。
 * 也不声明 `httpDataSync`、不传 `request_data.http` —— 全程走蓝牙互联，不依赖局域网。
 */
object WatchSync {
    private const val TAG = "WatchSync"

    /** 单个漫画源（/config 的一条）。 */
    data class SourceEntry(
        val key: String,
        val name: String,
        val apiUrl: String,
        val detailPath: String,
        val photoPath: String,
        val searchPath: String,
        val type: String?,
        val error: String?,
    ) {
        val valid: Boolean get() = error == null
    }

    data class DeviceComic(val id: String, val name: String, val pageCount: Int, val chapters: Int, val cover: String?)
    data class DeviceSource(val key: String, val name: String, val apiUrl: String)

    enum class Handshake { IDLE, PINGING, READY, FAILED }

    var handshake: Handshake by mutableStateOf(Handshake.IDLE)
        private set
    var handshakeMessage: String by mutableStateOf("未握手")
        private set
    var logs: List<String> by mutableStateOf(emptyList())
        private set
    var catalog: List<SourceEntry> by mutableStateOf(emptyList())
        private set
    var catalogMessage: String by mutableStateOf("请输入漫画源 API 地址")
        private set
    var catalogEndpoint: String? by mutableStateOf(null)
        private set
    var selectedKeys: Set<String> by mutableStateOf(emptySet())
        private set
    var deviceComics: List<DeviceComic> by mutableStateOf(emptyList())
        private set
    var deviceSources: List<DeviceSource> by mutableStateOf(emptyList())
        private set
    var deviceStatus: String by mutableStateOf("尚未取得设备书架快照")
        private set

    /**
     * 手表快应用设置里的 `preferBridge`（从 hs_pong.settings 读）。
     *
     * 手表 `@system.fetch` 直连手机 HTTP 需要「手表能访问到手机地址」（同一局域网/热点）；
     * 访问不到时（手机只有移动数据、wlan 关闭）只能让手表开网桥（preferBridge=true）
     * → `interconnfetch` 把请求经 interconnect 发回手机，由 [handleFetch] 做 HTTP。
     */
    var watchPreferBridge: Boolean? by mutableStateOf(null)
        private set

    /**
     * 手表握手声明的能力（hs_pong.caps）与设置（hs_pong.settings）。
     *
     * 官方插件（bandcomic_AstroBox-Plugin event_handler.rs）就是按这些值决定上传方式：
     *  - `importWindow`：滑窗接收窗口（1..16，手表默认 4）；无此字段 = 旧版，走逐片停等
     *  - `importChapterProtocol`：是否支持 importChapterProtocol 事务
     *  - `imageSize` / `imageQuality`：手表端图片设置（默认 480 / 50），上传前按它压缩
     */
    var watchImportWindow: Int by mutableStateOf(0)
        private set
    var watchImportChapterProtocol: Boolean by mutableStateOf(false)
        private set
    var watchImageSize: Int by mutableStateOf(480)
        private set
    var watchImageQuality: Int by mutableStateOf(50)
        private set
    /** 握手代次：每次收到 hs_pong 递增。手表重启/重连后 stage 目录会被清，断点必须作废。 */
    var handshakeGeneration: Int by mutableStateOf(0)
        private set

    /** 本次 /config 下发的 apiUrl 是否被改写过（回环 → 手机 LAN 地址）。 */
    var catalogRewritten: Boolean by mutableStateOf(false)
        private set
    var syncStatus: String by mutableStateOf("")
        private set
    /**
     * 额外消息渲染钩子（上传协议 import_* 回执等）。
     * 返回 true 表示已消费此消息，[onMessage] 不再走内置 type 分派。
     */
    @Volatile
    var extraMessageHandler: ((JSONObject) -> Boolean)? = null

    /** 供 [WatchUploader] 等调用：直接往手表发一条原始文本消息（不记 WatchSync 的日志）。 */
    fun selfSendRaw(text: String, onResult: ((Boolean, String) -> Unit)? = null) {
        WearableBridge.send(text, onResult)
    }
    /** 删除请求进度（UI 显示；对话框取消时可回写「已取消」）。 */
    var deleteStatus: String by mutableStateOf("")
        internal set
    var busy: Boolean by mutableStateOf(false)
        private set

    /** 正在等待回执的删除请求（requestId -> 状态字符串）。 */
    private val pendingDeletes = HashMap<String, String>()
    private val deleteLock = Any()
    private var deleteSeq = 0
    /** 删除回执的等待超时（每 1s 查一次，最多 20 次）。 */
    private val deleteTimers = HashMap<String, java.util.concurrent.ScheduledFuture<*>>()

    /**
     * 分片原始字节上限（base64 字符数的一半 ≈ 原始字节）。
     *
     * 真机实测：帧 31299B 能发、33252B 必失败 → xms-wearable `sendMessage`
     * 的帧上限落在 31.3–33.2KB 之间。旧值 24576 字节原始分片 base64 后
     * 32768 字符 → 整帧 33252B，正好越过上限，fetch-chunk 死锁在 seq0。
     * 取 16384 字节 → 整帧 ≈ 21.9KB，留足余量。
     */
    private const val MAX_CHUNK = 16384
    private const val ACK_WINDOW = 4

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val initialized = AtomicBoolean(false)
    private var scheduler: ScheduledExecutorService? = null

    @Volatile private var session: String = ""
    @Volatile private var pingJob: java.util.concurrent.ScheduledFuture<*>? = null
    @Volatile private var pingStartedAt: Long = 0L
    @Volatile private var deviceComicCount = 0
    @Volatile private var deviceSourceCount = 0

    // 封面分片累加：name -> (total, Map<index, data>)
    private val coverChunks = HashMap<String, Pair<Int, HashMap<Int, String>>>()
    private val coverLock = Any()

    // fetch 分片发送：id -> 已 ack 的 seq
    private val fetchAck = HashMap<String, Int>()
    private val fetchLock = Any()

    private fun log(line: String) {
        AppLog.i(TAG, line)
        main.post {
            logs = (logs + line).takeLast(200)
        }
    }

    /** 初始化（幂等）：接上 WearableBridge 的消息回调。 */
    fun init(ctx: Context) {
        if (!initialized.compareAndSet(false, true)) return
        WearableBridge.setOnMessage { text -> onMessage(text) }
        WearableBridge.init(ctx)
        log("已初始化（等待手环连接）")
    }

    /** 包名不匹配时的可执行提示（xms-wearable 按本机包名路由，见 [WearableBridge] 注释）。 */
    fun packageMismatchHint(): String =
        "小米穿戴 SDK 只能向「与本机同包名」的手表快应用发消息（本机 ${WearableBridge.hostPackage}，" +
            "手表上是 ${WearableBridge.WATCH_PKG}）。要么把 applicationId 改成 ${WearableBridge.WATCH_PKG}，" +
            "要么改用 AstroBox 的 BLE 通道（它按包名发 thirdparty_app 包）。"

    /** 签名指纹不一致时的提示。 */
    fun signatureMismatchHint(): String =
        "包名已对齐（${WearableBridge.hostPackage}），但签名指纹与手表快应用不同：" +
            "小米运动健康要求手机 APK 与手表 RPK 同签名（fingerprint verify failed）。" +
            "需要同证书签名（或换用 AstroBox 的 BLE 通道）。"

    /** 握手：唤起腕上漫画 → 每 500ms 发 hs_ping → 等 hs_pong。 */
    fun startHandshake(ctx: Context) {
        init(ctx)
        if (handshake == Handshake.PINGING) return
        // 包名不匹配（SDK 按本机包名路由，手表上没有同名快应用）：直接给提示，不刷 hs_ping
        if (WearableBridge.packageMismatch) {
            handshake = Handshake.FAILED
            handshakeMessage = packageMismatchHint()
            log("握手跳过：${WearableBridge.lastError ?: "包名不匹配"}")
            return
        }
        if (WearableBridge.signatureMismatch) {
            handshake = Handshake.FAILED
            handshakeMessage = signatureMismatchHint()
            log("握手跳过：${WearableBridge.lastError ?: "签名不一致"}")
            return
        }
        session = "hs" + System.nanoTime()
        handshake = Handshake.PINGING
        handshakeMessage = "正在连接快应用…"
        log("开始握手 session=$session")
        WearableBridge.launchWatchApp()
        val ping = JSONObject().apply {
            put("type", "hs_ping")
            put("session", session)
            put("caps", JSONObject().apply {
                put("syncSession", true)
                put("deleteProtocol", 1)
                put("lvgl", 9)
            })
        }.toString()
        pingStartedAt = System.currentTimeMillis()
        val exec = scheduler ?: Executors.newSingleThreadScheduledExecutor().also { scheduler = it }
        pingJob?.cancel(false)
        pingJob = exec.scheduleAtFixedRate({
            if (handshake != Handshake.PINGING) return@scheduleAtFixedRate
            val waited = System.currentTimeMillis() - pingStartedAt
            if (waited > 10_000) {
                handshake = Handshake.FAILED
                handshakeMessage = "握手超时（请确认手表上腕上漫画已打开）"
                log("握手超时")
                return@scheduleAtFixedRate
            }
            WearableBridge.send(ping) { ok, _ ->
                if (!ok) {
                    // 包名不匹配 / 无节点：停掉轮询，不每 500ms 刷日志
                    if (WearableBridge.packageMismatch || WearableBridge.signatureMismatch || WearableBridge.nodeId == null) {
                        pingJob?.cancel(false)
                        pingJob = null
                        handshake = Handshake.FAILED
                        handshakeMessage = when {
                            WearableBridge.packageMismatch -> packageMismatchHint()
                            WearableBridge.signatureMismatch -> signatureMismatchHint()
                            else -> "手环未连接"
                        }
                        log("握手中止：${WearableBridge.lastError ?: handshakeMessage}")
                    }
                }
            }
        }, 1, 500, TimeUnit.MILLISECONDS)
    }

    /** 手动停止握手。 */
    fun stopHandshake() {
        pingJob?.cancel(false)
        pingJob = null
        if (handshake == Handshake.PINGING) {
            handshake = Handshake.IDLE
            handshakeMessage = "已停止"
        }
    }

    /** 读取 /config 并解析（与插件 source_config.rs 同规则）。 */
    fun loadCatalog(endpointInput: String) {
        val endpoint = normalizeEndpoint(endpointInput) ?: run {
            catalogMessage = "地址错误：请输入 HTTP/HTTPS 地址"
            return
        }
        catalogEndpoint = endpoint
        catalogMessage = "正在读取 /config…"
        Thread {
            try {
                val body = httpGetText("$endpoint/config")
                val obj = JSONObject(body)
                val keys = obj.keys()
                val out = ArrayList<SourceEntry>()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val raw = obj.optJSONObject(key) ?: continue
                    val name = raw.optString("name", key)
                    // 保留 /config 原始 apiUrl（如 http://127.0.0.1:8890）。
                    // 是否改写为 LAN 地址在发送时按手表网桥状态决定（见 sendSelectedSources）。
                    val apiUrl = raw.optString("apiUrl", "")
                    val detail = raw.optString("detailPath", "")
                    val photo = raw.optString("photoPath", "")
                    val search = raw.optString("searchPath", "")
                    val type = raw.optString("type", "").takeIf { it.isNotEmpty() }
                    val err = validateEntry(key, raw)
                    out.add(SourceEntry(key, name, apiUrl, detail, photo, search, type, err))
                }
                val valid = out.count { it.valid }
                main.post {
                    catalog = out
                    selectedKeys = if (out.size == 1 && out[0].valid) setOf(out[0].key) else emptySet()
                    catalogMessage = "已读取 ${out.size} 个源，$valid 个可同步；${out.size - valid} 个配置无效"
                }
                log("读取 /config 成功：${out.size} 个源（$valid 有效）")
            } catch (t: Throwable) {
                main.post {
                    catalog = emptyList()
                    catalogMessage = "读取配置失败：${t.message}"
                }
                log("读取 /config 失败：${t.message}")
            }
        }.start()
    }

    /**
     * 发给手表时该用哪个 apiUrl。
     *
     * - 手表网桥已开（preferBridge=true）：手表请求经 tag:fetch 转给手机，由手机代发 HTTP；
     *   127.0.0.1 就是手机本机服务，必须原样保留（此前把回环改成手机 LAN 地址，导致 JM 等源连不上）。
     * - 手表直连（preferBridge=false）：手表自己的 127.0.0.1 是手表自己，才需要把回环改写成手机 LAN 地址。
     */
    private fun apiUrlForWatch(apiUrl: String, preferBridge: Boolean): String {
        if (preferBridge) return apiUrl
        return lanRewrite(apiUrl)
    }

    /** 仅直连模式用：loopback → 手机 LAN 地址。 */
    private fun lanRewrite(apiUrl: String): String {
        val u = runCatching { java.net.URL(apiUrl) }.getOrNull() ?: return apiUrl
        val host = u.host.lowercase()
        if (host != "127.0.0.1" && host != "localhost" && host != "0.0.0.0" && host != "::1") return apiUrl
        val ready = HostOrchestrator.state as? HostOrchestrator.State.Ready ?: return apiUrl
        val lan = ready.lanUrl ?: return apiUrl
        val lanHost = runCatching { java.net.URL(lan).host }.getOrNull() ?: return apiUrl
        if (lanHost.isEmpty() || lanHost == host) return apiUrl
        val portPart = if (u.port > 0) ":${u.port}" else ""
        return "${u.protocol}://$lanHost$portPart${u.path}"
    }

    fun toggleKey(key: String) {
        selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
    }

    /** 把选中的源（+ 可选 Cookie）下发给手表。 */
    fun sendSelectedSources(cookies: Map<String, String> = emptyMap()) {
        val chosen = catalog.filter { it.valid && it.key in selectedKeys }
        if (chosen.isEmpty()) {
            syncStatus = "请先勾选至少一个有效漫画源"
            return
        }
        if (handshake != Handshake.READY) {
            syncStatus = "尚未握手（先点「连接手环 / 握手」）"
            return
        }
        val preferBridge = watchPreferBridge == true
        var rewritten = false
        val configs = JSONArray()
        for (e in chosen) {
            val useUrl = apiUrlForWatch(e.apiUrl, preferBridge)
            if (useUrl != e.apiUrl) rewritten = true
            val cfg = JSONObject().apply {
                put("name", e.name)
                put("apiUrl", useUrl)
                put("detailPath", e.detailPath)
                put("photoPath", e.photoPath)
                put("searchPath", e.searchPath)
                if (e.type != null) put("type", e.type)
            }
            configs.put(JSONObject().apply { put(e.key, cfg) })
        }
        catalogRewritten = rewritten
        val msg = JSONObject().apply {
            put("type", "source_config")
            put("configs", configs)
        }.toString()
        if (msg.toByteArray().size > 64 * 1024) {
            syncStatus = "控制消息超过 64KiB，请减少一次选择的源"
            return
        }
        syncStatus = "正在发送 ${chosen.size} 个源配置…"
        WearableBridge.send(msg) { ok, detail ->
            if (!ok) {
                syncStatus = "发送失败：$detail"
                log("source_config 发送失败：$detail")
                return@send
            }
            log("已发送 source_config（${chosen.size} 个源，${msg.toByteArray().size}B）")
            val ck = cookies.filterKeys { it in selectedKeys && it.isNotEmpty() }
            if (ck.isNotEmpty()) {
                val ckMsg = JSONObject().apply {
                    put("type", "cookie")
                    ck.forEach { (k, v) -> put(k, v) }
                }.toString()
                WearableBridge.send(ckMsg) { ok2, d2 ->
                    syncStatus = if (ok2) "已发送 ${chosen.size} 个源配置及 ${ck.size} 项 Cookie"
                    else "源配置已发，Cookie 发送失败：$d2"
                }
            } else {
                syncStatus = "已发送 ${chosen.size} 个源配置（设备保存结果待核实）"
            }
        }
    }

    /** 向手表要书架数据（request_data → app_data_* / cover_*）。 */
    fun requestDeviceData() {
        if (handshake != Handshake.READY) {
            deviceStatus = "尚未握手（先点「连接手环 / 握手」）"
            return
        }
        deviceComics = emptyList()
        deviceSources = emptyList()
        deviceComicCount = 0
        deviceSourceCount = 0
        synchronized(coverLock) { coverChunks.clear() }
        deviceStatus = "已请求设备数据，等待回传…"
        val req = JSONObject().apply {
            put("type", "request_data")
            if (session.isNotEmpty()) put("session", session)
        }.toString()
        WearableBridge.send(req) { ok, detail ->
            if (!ok) deviceStatus = "请求失败：$detail"
        }
        log("已发 request_data")
    }

    // ───────────────────────── 删除（DATA_DELETE_PROTOCOL.md）─────────────────────────

    /** 新鲜的 requestId（字母数字下划线连字符，≤128）。 */
    private fun nextRequestId(): String {
        val n = ++deleteSeq
        return "del_${System.currentTimeMillis()}_$n"
    }

    /** 删除设备上的一本漫画。 */
    fun deleteComic(comicId: String, name: String) {
        if (handshake != Handshake.READY) {
            deleteStatus = "尚未握手（先点「连接手环 / 握手」）"
            return
        }
        sendDelete(kind = "comic", comicId = comicId, sourceKey = null, name = name)
    }

    /** 删除设备上的一个漫画源。 */
    fun deleteSource(sourceKey: String) {
        if (handshake != Handshake.READY) {
            deleteStatus = "尚未握手（先点「连接手环 / 握手」）"
            return
        }
        sendDelete(kind = "source", comicId = null, sourceKey = sourceKey, name = sourceKey)
    }

    private fun sendDelete(kind: String, comicId: String?, sourceKey: String?, name: String) {
        val rid = nextRequestId()
        val msg = JSONObject().apply {
            put("type", "delete_item")
            put("protocol", 1)
            put("session", session)
            put("requestId", rid)
            put("kind", kind)
            if (comicId != null) put("comicId", comicId)
            if (sourceKey != null) put("sourceKey", sourceKey)
            put("name", name)
        }.toString()
        synchronized(deleteLock) { pendingDeletes[rid] = "sending" }
        deleteStatus = "正在发送删除请求（$kind：$name）…"
        log("delete_item -> $rid ($kind $name)")
        WearableBridge.send(msg) { ok, detail ->
            if (!ok) {
                synchronized(deleteLock) { pendingDeletes.remove(rid) }
                deleteStatus = "删除请求发送失败：$detail"
                log("delete_item 发送失败：$detail")
                return@send
            }
            synchronized(deleteLock) { pendingDeletes[rid] = "sent" }
            deleteStatus = "已发送删除请求，等待设备回执…"
            // 20 秒内没收到结果就返查 requestId（DELETE协议）
            val exec = scheduler ?: Executors.newSingleThreadScheduledExecutor().also { scheduler = it }
            var tries = 0
            val fut = exec.scheduleAtFixedRate({
                val still = synchronized(deleteLock) { pendingDeletes.containsKey(rid) }
                if (!still) return@scheduleAtFixedRate
                tries++
                if (tries > 20) {
                    synchronized(deleteLock) { pendingDeletes.remove(rid) }
                    deleteStatus = "删除结果超时，请重新读取书架核实"
                    log("delete_status 超时：$rid")
                    return@scheduleAtFixedRate
                }
                queryDelete(rid, kind, comicId, sourceKey)
            }, 1, 1, TimeUnit.SECONDS)
            synchronized(deleteLock) { deleteTimers[rid] = fut }
        }
    }

    private fun queryDelete(requestId: String, kind: String, comicId: String?, sourceKey: String?) {
        val q = JSONObject().apply {
            put("type", "delete_status")
            put("protocol", 1)
            put("session", session)
            put("requestSession", session)
            put("requestId", requestId)
            put("kind", kind)
            if (comicId != null) put("comicId", comicId)
            if (sourceKey != null) put("sourceKey", sourceKey)
        }.toString()
        WearableBridge.send(q)
    }

    private fun onDeleteResult(obj: JSONObject) {
        val rid = obj.optString("requestId", "")
        val status = obj.optString("status", "")
        val kind = obj.optString("kind", "")
        val message = obj.optString("message", "")
        val comicId = obj.optString("comicId", "")
        val sourceKey = obj.optString("sourceKey", "")
        if (rid.isEmpty()) return
        val done = status == "success" || status == "failed" || status == "partial" || status == "unknown"
        if (!done) return
        synchronized(deleteLock) {
            pendingDeletes.remove(rid)
            deleteTimers.remove(rid)?.cancel(false)
        }
        val label = if (kind == "comic") comicId else sourceKey
        if (status == "success") {
            main.post {
                if (kind == "comic") deviceComics = deviceComics.filterNot { it.id == comicId }
                else deviceSources = deviceSources.filterNot { it.key == sourceKey }
            }
            deleteStatus = "已删除：$label" + (if (message.isNotEmpty()) "（$message）" else "")
            log("delete_result success: $kind $label")
        } else {
            deleteStatus = "删除$status：$label" + (if (message.isNotEmpty()) "（$message）" else "")
            log("delete_result $status: $kind $label $message")
        }
    }

    // ───────────────────────── 收消息 ─────────────────────────

    private fun onMessage(text: String) {
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: run {
            log("丢弃非 JSON 消息：${text.take(40)}")
            return
        }
        val tag = obj.optString("tag", "")
        if (tag.isNotEmpty()) {
            onTagMessage(tag, obj)
            return
        }
        // 上传协议的 ack/result 优先给 WatchUploader
        if (extraMessageHandler?.invoke(obj) == true) return
        when (obj.optString("type", "")) {
            "hs_pong" -> onHsPong(obj)
            "app_data_header" -> onAppDataHeader(obj)
            "app_data_comic" -> onAppDataComic(obj)
            "app_data_source" -> onAppDataSource(obj)
            "app_data_done" -> onAppDataDone()
            "cover_data_chunk" -> onCoverChunk(obj)
            "cover_done" -> onCoverDone()
            "delete_result" -> onDeleteResult(obj)
            "delete_status" -> onDeleteResult(obj)
            else -> log("未知 type：${obj.optString("type")}")
        }
    }

    private fun onHsPong(obj: JSONObject) {
        val s = obj.optString("session", "")
        if (s.isNotEmpty() && s != session) {
            log("忽略迟到 hs_pong（session=$s）")
            return
        }
        if (handshake == Handshake.READY) return
        pingJob?.cancel(false)
        pingJob = null
        handshake = Handshake.READY
        val settings = obj.optJSONObject("settings")
        val prefer = settings?.optBoolean("preferBridge", false) ?: false
        watchPreferBridge = prefer
        // 手表能力与图片设置（官方插件同款读取）
        val caps = obj.optJSONObject("caps")
        watchImportWindow = (caps?.optInt("importWindow", 0) ?: 0).coerceIn(0, 16)
        watchImportChapterProtocol = (caps?.optInt("importChapterProtocol", 0) ?: 0) == 1
        watchImageSize = (settings?.optString("imageSize", "")?.toIntOrNull() ?: 480).coerceIn(120, 2048)
        watchImageQuality = (settings?.optString("imageQuality", "")?.toIntOrNull() ?: 50).coerceIn(10, 100)
        handshakeGeneration += 1
        handshakeMessage = if (prefer) "已握手（手表已开网桥）"
        else "已握手（手表直连模式；手表看得到手机地址才能取数据，否则请开网桥）"
        log("握手成功（收到 hs_pong）preferBridge=$prefer")
    }

    private fun onAppDataHeader(obj: JSONObject) {
        deviceComicCount = obj.optInt("comic_count", 0)
        deviceSourceCount = obj.optInt("source_count", 0)
        deviceStatus = "正在接收列表：漫画 $deviceComicCount 个，源 $deviceSourceCount 个"
        ackAppData(0)
    }

    private fun onAppDataComic(obj: JSONObject) {
        val index = obj.optInt("index", 0)
        val c = obj.optJSONObject("comic") ?: return
        val item = DeviceComic(
            id = c.optString("id", ""),
            name = c.optString("name", ""),
            pageCount = c.optInt("page_count", 0),
            chapters = c.optInt("chapters", 1),
            cover = null,
        )
        main.post {
            val list = deviceComics.toMutableList()
            while (list.size <= index) list.add(DeviceComic("", "", 0, 1, null))
            list[index] = item
            deviceComics = list
        }
        ackAppData(1 + index)
    }

    private fun onAppDataSource(obj: JSONObject) {
        val index = obj.optInt("index", 0)
        val s = obj.optJSONObject("source") ?: return
        val item = DeviceSource(
            key = s.optString("key", ""),
            name = s.optString("name", ""),
            apiUrl = s.optString("apiUrl", ""),
        )
        main.post {
            val list = deviceSources.toMutableList()
            while (list.size <= index) list.add(DeviceSource("", "", ""))
            list[index] = item
            deviceSources = list
        }
        ackAppData(1 + deviceComicCount + index)
    }

    private fun onAppDataDone() {
        deviceStatus = "列表接收完成（漫画 ${deviceComics.size} 个），等待封面…"
        ackAppData(1 + deviceComicCount + deviceSourceCount)
    }

    private fun ackAppData(index: Int) {
        val msg = JSONObject().apply {
            put("type", "app_data_ack")
            put("index", index)
        }.toString()
        WearableBridge.send(msg)
    }

    private fun onCoverChunk(obj: JSONObject) {
        val name = obj.optString("name", "")
        val index = obj.optInt("index", 0)
        val total = obj.optInt("total", 1)
        val data = obj.optString("data", "")
        if (name.isEmpty() || data.isEmpty()) return
        var done = false
        synchronized(coverLock) {
            val cur = coverChunks[name]
            val entry = if (cur == null || cur.first != total) {
                Pair(total, HashMap<Int, String>())
            } else cur
            entry.second[index] = data
            coverChunks[name] = entry
            if (entry.second.size >= total) done = true
        }
        if (done) {
            val uri = synchronized(coverLock) {
                val e = coverChunks.remove(name) ?: return@synchronized null
                val sb = StringBuilder()
                for (i in 0 until e.first) sb.append(e.second[i] ?: "")
                sb.toString()
            }
            if (uri != null) {
                main.post {
                    deviceComics = deviceComics.map { if (it.name == name) it.copy(cover = uri) else it }
                }
            }
            val ack = JSONObject().apply {
                put("type", "cover_ack")
                put("name", name)
            }.toString()
            WearableBridge.send(ack)
        }
    }

    private fun onCoverDone() {
        deviceStatus = "同步完成：书架 ${deviceComics.size} 个漫画，${deviceSources.size} 个源"
        log("收到 cover_done，书架同步完成")
    }

    // ───────────────────────── tag 协议（网桥 fetch）─────────────────────────

    private fun onTagMessage(tag: String, obj: JSONObject) {
        when (tag) {
            "__hs__" -> {
                val count = obj.optInt("count", 0)
                if (count < 2) {
                    val reply = JSONObject().apply {
                        put("tag", "__hs__")
                        put("count", count + 1)
                        put("caps", localCaps())
                    }.toString()
                    WearableBridge.send(reply)
                }
            }
            "fetch" -> {
                val id = obj.optString("id", "")
                val url = obj.optString("url", "")
                val options = obj.optJSONObject("options") ?: JSONObject()
                Thread { handleFetch(id, url, options) }.start()
            }
            "fetch-ack" -> {
                val id = obj.optString("id", "")
                val ack = obj.optInt("ack", 0)
                synchronized(fetchLock) { fetchAck[id] = ack }
            }
            else -> log("未知 tag：$tag")
        }
    }

    private fun localCaps(): JSONObject = JSONObject().apply {
        put("version", 4)
        put("chunk", true)
        put("maxChunkSize", MAX_CHUNK)
        put("encodings", JSONArray().put("text").put("base64").put("hex"))
        put("compressions", JSONArray().put("none"))
        put("ack", true)
        put("ackWindow", ACK_WINDOW)
        put("stream", true)
    }

    /** 手表网桥请求的 URL 兜底改写。
     *
     * 手表 `preferBridge` 只在握手时读一次（`hs_pong.settings`）；用户在表上开关它
     * 不会重新握手，手机仍会按旧值下发 LAN 地址（可能是 VPN tun `198.18.x.x`
     * 或蜂窝 `10.x`）。网桥请求是由手机代发的 HTTP，这些地址手机自己也连不上
     * → `Failed to connect`。这里把「私网/VPN 地址 + 端口等于本地服务端口」的
     * 请求改回 `127.0.0.1:<port>`，保证桥模式永远可用。
     */
    private fun rewriteBridgeUrl(url: String): String {
        val u = runCatching { java.net.URL(url) }.getOrNull() ?: return url
        val host = u.host.lowercase()
        if (host == "127.0.0.1" || host == "localhost" || host == "::1") return url
        val private = host.startsWith("198.18.") ||
            host.startsWith("10.") ||
            host.startsWith("192.168.") ||
            (host.startsWith("172.") && host.split(".").getOrNull(1)?.toIntOrNull() in 16..31)
        if (!private) return url
        val ready = HostOrchestrator.state as? HostOrchestrator.State.Ready ?: return url
        val port = u.port
        if (port <= 0 || port != ready.port) return url
        return "${u.protocol}://127.0.0.1:$port${u.path}" + (if (u.query != null) "?${u.query}" else "")
    }
    private fun handleFetch(id: String, url: String, options: JSONObject) {
        try {
            val target = rewriteBridgeUrl(url).also { if (it != url) log("桥请求改写：$url → $it") }
            val method = options.optString("method", "GET").uppercase()
            val headers = options.optJSONObject("headers") ?: JSONObject()
            val body = options.optString("body", "")
            val raw = options.optBoolean("raw", false)
            val conn = (URL(target).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 15000
                readTimeout = 20000
                instanceFollowRedirects = true
                val it = headers.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    setRequestProperty(k, headers.optString(k, ""))
                }
            }
            if (method != "GET" && method != "HEAD" && body.isNotEmpty()) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val bytes = stream?.use { readAll(it) } ?: ByteArray(0)
            val respHeaders = JSONObject()
            conn.headerFields.forEach { (k, v) ->
                if (k != null && v.isNotEmpty()) respHeaders.put(k.lowercase(), v.joinToString(", "))
            }
            conn.disconnect()
            sendFetchResponse(id, status, respHeaders, bytes, raw)
        } catch (t: Throwable) {
            val err = JSONObject().apply {
                put("tag", "fetch")
                put("id", id)
                put("resp", JSONObject().apply {
                    put("ok", false)
                    put("status", 0)
                    put("statusText", t.message ?: "fetch failed")
                    put("body", JSONObject.NULL)
                })
            }.toString()
            WearableBridge.send(err)
        }
    }

    private fun sendFetchResponse(id: String, status: Int, headers: JSONObject, bytes: ByteArray, raw: Boolean) {
        // 单帧阈值与分片上限同源：base64 后 16KiB→21.8K 字符，加 JSON 外壳仍压在
        // 实测 31.3KB 安全线内（旧值 24KiB 会拼出 32–33KB 的单条帧，必失败）。
        if (bytes.size <= MAX_CHUNK) {
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            val resp = JSONObject().apply {
                put("tag", "fetch")
                put("id", id)
                put("resp", JSONObject().apply {
                    put("status", status)
                    put("statusCode", status)
                    put("statusText", "")
                    put("headers", headers)
                    put("body", b64)
                    put("bodyEncoding", "base64")
                    put("raw", raw)
                })
            }.toString()
            WearableBridge.send(resp)
            return
        }
        val chunkCount = (bytes.size + MAX_CHUNK - 1) / MAX_CHUNK
        val resp = JSONObject().apply {
            put("tag", "fetch")
            put("id", id)
            put("resp", JSONObject().apply {
                put("status", status)
                put("statusCode", status)
                put("statusText", "")
                put("headers", headers)
                put("chunked", true)
                put("chunkCount", chunkCount)
                put("chunkSize", MAX_CHUNK)
                put("bodyEncoding", "base64")
                put("ack", true)
                put("raw", raw)
            })
        }.toString()
        WearableBridge.send(resp)
        synchronized(fetchLock) { fetchAck[id] = 0 }
        var next = 0
        var lastAck = 0
        var lastProgressAt = System.currentTimeMillis()
        var retries = 0
        while (true) {
            val acked = synchronized(fetchLock) { fetchAck[id] ?: 0 }
            if (acked < 0) break
            if (acked >= chunkCount) break
            if (acked > lastAck) {
                lastAck = acked
                lastProgressAt = System.currentTimeMillis()
                retries = 0
            }
            // 窗口 [acked, acked + ACK_WINDOW)；next 已发过但未 ack 的也要算在内
            val windowEnd = minOf(chunkCount, acked + ACK_WINDOW)
            // 首次发送：把 next 推进到窗口尾
            while (next < windowEnd) {
                val from = next * MAX_CHUNK
                val to = minOf(from + MAX_CHUNK, bytes.size)
                val frame = JSONObject().apply {
                    put("tag", "fetch-chunk")
                    put("id", id)
                    put("seq", next)
                    put("data", Base64.encodeToString(bytes.copyOfRange(from, to), Base64.NO_WRAP))
                }.toString()
                WearableBridge.send(frame)
                next++
            }
            Thread.sleep(20)
            // 看门狗：1.5 秒没有任何 ack 推进 → go-back-N 重发窗口（最多 6 轮）
            if (System.currentTimeMillis() - lastProgressAt > 1500) {
                if (retries >= 6) {
                    log("fetch 分片重发超限，放弃 id=$id acked=$acked/$chunkCount")
                    break
                }
                retries++
                log("fetch 分片重发（第 $retries 轮）id=$id acked=$acked/$chunkCount")
                var seq = acked
                while (seq < windowEnd) {
                    val from = seq * MAX_CHUNK
                    val to = minOf(from + MAX_CHUNK, bytes.size)
                    val frame = JSONObject().apply {
                        put("tag", "fetch-chunk")
                        put("id", id)
                        put("seq", seq)
                        put("data", Base64.encodeToString(bytes.copyOfRange(from, to), Base64.NO_WRAP))
                    }.toString()
                    WearableBridge.send(frame)
                    seq++
                }
                lastProgressAt = System.currentTimeMillis()
            }
        }
    }

    // ───────────────────────── 工具 ─────────────────────────

    private fun readAll(input: java.io.InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun httpGetText(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 10000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode != 200) throw RuntimeException("HTTP ${conn.responseCode}")
            return conn.inputStream.use { String(readAll(it), Charsets.UTF_8) }
        } finally {
            conn.disconnect()
        }
    }

    private fun normalizeEndpoint(input: String): String? {
        val t = input.trim()
        if (t.isEmpty()) return null
        val cand = if (t.contains("://")) t else "https://$t"
        val u = runCatching { URL(cand) }.getOrNull() ?: return null
        if (u.protocol != "http" && u.protocol != "https") return null
        return cand.trimEnd('/')
    }

    private fun validateEntry(key: String, raw: JSONObject): String? {
        if (key.isBlank() || key.trim() != key || key.length > 512) return "key 非法"
        if (key in setOf("using", "type", "__proto__", "constructor", "prototype")) return "key 与保留字段冲突"
        if (key.contains('/') || key.contains('\\')) return "key 含路径分隔符"
        val name = raw.optString("name", "").trim()
        if (name.isEmpty()) return "name 为空"
        val api = raw.optString("apiUrl", "")
        if (normalizeEndpoint(api) == null) return "apiUrl 非法"
        fun checkPath(field: String, required: List<String>): String? {
            val p = raw.optString(field, "")
            if (!p.startsWith("/") || p.startsWith("//")) return "$field 非法"
            for (r in required) if (!p.contains("<$r>")) return "$field 缺少 <$r>"
            return null
        }
        checkPath("detailPath", listOf("id"))?.let { return it }
        checkPath("photoPath", listOf("id"))?.let { return it }
        checkPath("searchPath", listOf("text", "page"))?.let { return it }
        return null
    }
}
