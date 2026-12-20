package dev.mangahost.app.core

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xiaomi.xms.wearable.Wearable
import com.xiaomi.xms.wearable.auth.AuthApi
import com.xiaomi.xms.wearable.auth.Permission
import com.xiaomi.xms.wearable.message.MessageApi
import com.xiaomi.xms.wearable.message.OnMessageReceivedListener
import com.xiaomi.xms.wearable.node.NodeApi
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 小米穿戴 SDK（xms-wearable 1.4）通道封装。
 *
 * ## 关键事实（2026-12-20 实测 + SDK 字节码核对）
 *
 * `MessageApi.sendMessage(nodeId, bytes)` **没有包名参数**，SDK 的 AIDL
 * `IWearableInterface.I(String,[B,IMessageCallback)` 也只收 nodeId。
 * 包名由「小米运动健康」按 `Binder.getCallingUid()` 推出 → **消息只能投递到与
 * 本 App 同包名的手表快应用**。
 *
 * 实测日志：`注册消息监听失败：app not installed` / `发送失败：app not installed`
 * （`Status.RESULT_PACKAGE_NOT_INSTALLED`）。当时的本 App 包名是 `dev.mangahost.app`，
 * 手表上装的是 `moe.yzf.comic`（腕上漫画）→ 投不进去。
 *
 * **已解决（2026-12-20）**：`app/build.gradle.kts` 的 `applicationId` 已改为
 * `moe.yzf.comic`（与手表快应用同包名），`namespace` 保持 `dev.mangahost.app`
 * 不变（源码包/类名不动）。于是 `ctx.packageName == WATCH_PKG`，SDK 路由命中。
 *
 * 同一结论见 NexioSchedule 的注释：「手表 rpk 与 APK 必须同包名（com.haooz.chedule）
 * 且同签名；签名不符时 sendMessage 失败」。
 *
 * 而 AstroBox（桌面/手机宿主）能对任意包名发消息，是因为它走**自研 BLE 协议**
 * （`WearPacket.thirdparty_app` 里带 `package_name` 字段），不走 xms-wearable。
 *
 * ## 所以本类现在做什么
 *
 * 1. 不再每 500ms 刷 `hs_ping`（`app not installed` 时立刻停，不浪费时间/电量）；
 * 2. 把 `app not installed` 翻译成可执行提示（[packageMismatch]）；
 * 3. 用 `isWearAppInstalled(WATCH_PKG)` 区分「手表没装腕上漫画」与「包名不匹配」；
 * 4. 保留节点 / 授权 / 监听 / 唤起 / 收发全套能力。
 *
 * 若将来改回别的 applicationId，`packageMismatch` 会重新置位并提示。
 */
object WearableBridge {
    private const val TAG = "WearableBridge"

    /** 手表端「腕上漫画」快应用包名（`bandcomic/src/manifest.json`）。 */
    const val WATCH_PKG = "moe.yzf.comic"

    /** 唤起手表端用的 hap 链接（`pages/index` 是首页，数据桥在 index.ux 里注册）。 */
    const val WATCH_LAUNCH_URI = "hap://app/$WATCH_PKG/pages/index"

    /**
     * 手表端「腕上漫画」的签名指纹（AstroBox 本地 API `GET /v2/devices/{id}/quick-apps`
     * 返回的 `fingerprint` 字段，base64 SHA-1）。小米运动健康要求手机 APK 与手表 RPK
     * 同指纹，本 App 用自己的 debug 证书签名 → 不一致 → `fingerprint verify failed`。
     */
    const val WATCH_FINGERPRINT = "xSuvBPMlHVb9zmvzgpUgdNL+Eao="

    /** 连接状态（UI 直接读）。 */
    enum class ConnState { IDLE, NO_PERMISSION, NO_NODE, READY, PKG_MISMATCH, SIG_MISMATCH }

    var state: ConnState by mutableStateOf(ConnState.IDLE)
        private set

    /** 已连接节点（显示用）。 */
    var nodeName: String? by mutableStateOf(null)
        private set
    var nodeId: String? by mutableStateOf(null)
        private set

    /** 是否已拿到 DEVICE_MANAGER 授权。 */
    var permissionGranted: Boolean by mutableStateOf(false)
        private set

    /** 最近一次错误（UI 可显示）。 */
    var lastError: String? by mutableStateOf(null)
        private set

    /** 是否已注册消息监听。 */
    var listenerBound: Boolean by mutableStateOf(false)
        private set

    /**
     * 包名不匹配：SDK 按手机包名路由，手表上没有同包名快应用。
     * 为 true 时 UI 应显示可执行提示，而不是继续重试。
     */
    var packageMismatch: Boolean by mutableStateOf(false)
        private set

    /**
     * 签名不匹配：包名已一致（moe.yzf.comic），但小米运动健康比对手机 APK 的
     * 签名指纹与手表快应用的签名指纹不一致 → `RESULT_SIGNATURE_VERIFY_FAILED`
     * （异常文案「fingerprint verify failed」）。
     */
    var signatureMismatch: Boolean by mutableStateOf(false)
        private set

    /** 手表上是否装了腕上漫画（isWearAppInstalled(WATCH_PKG) 的结果，null=未查）。 */
    var watchAppInstalled: Boolean? by mutableStateOf(null)
        private set

    /** 本 App 包名（诊断显示用）。 */
    var hostPackage: String = ""
        private set

    private var appContext: Context? = null
    private var nodeApi: NodeApi? = null
    private var messageApi: MessageApi? = null
    private var authApi: AuthApi? = null
    private var scheduler: ScheduledExecutorService? = null
    private val initialized = AtomicBoolean(false)
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /** 收到手表消息（已转成 UTF-8 字符串）的回调。协议层用 [setOnMessage]。 */
    @Volatile
    private var onMessage: ((String) -> Unit)? = null

    fun setOnMessage(handler: ((String) -> Unit)?) {
        onMessage = handler
    }

    private val messageListener = OnMessageReceivedListener { _, bytes ->
        val text = runCatching { String(bytes, Charsets.UTF_8) }.getOrNull() ?: return@OnMessageReceivedListener
        onMessage?.invoke(text)
    }

    /** 初始化 SDK 并开始找节点（幂等）。 */
    @Synchronized
    fun init(ctx: Context) {
        appContext = ctx.applicationContext
        hostPackage = ctx.packageName
        if (!initialized.compareAndSet(false, true)) {
            resolveNode()
            return
        }
        try {
            val c = appContext!!
            nodeApi = Wearable.getNodeApi(c)
            messageApi = Wearable.getMessageApi(c)
            authApi = Wearable.getAuthApi(c)
        } catch (t: Throwable) {
            AppLog.w(TAG, "xms-wearable 初始化失败：${t.message}")
            lastError = "小米穿戴 SDK 初始化失败：${t.message}"
            initialized.set(false)
            return
        }
        AppLog.i(TAG, "xms-wearable 初始化完成（本机包名 $hostPackage，目标快应用 $WATCH_PKG）")
        resolveNode()
        startNodeWatcher()
    }

    /** 重新扫节点（UI「连接手环」按钮）。 */
    fun refresh() {
        lastError = null
        packageMismatch = false
        signatureMismatch = false
        watchAppInstalled = null
        resolveNode()
    }

    private fun startNodeWatcher() {
        val exec = scheduler ?: Executors.newSingleThreadScheduledExecutor().also { scheduler = it }
        exec.scheduleWithFixedDelay({ runCatching { resolveNode() } }, 5, 30, TimeUnit.SECONDS)
    }

    private fun resolveNode() {
        val api = nodeApi ?: return
        try {
            api.connectedNodes
                .addOnSuccessListener { nodes ->
                    val first = nodes?.firstOrNull()
                    if (first == null) {
                        nodeId = null
                        nodeName = null
                        listenerBound = false
                        registeredNodeId = null
                        state = if (permissionGranted) ConnState.NO_NODE else ConnState.IDLE
                        AppLog.w(TAG, "connectedNodes 为空（手表未连接或小米运动健康未运行）")
                        return@addOnSuccessListener
                    }
                    val changed = nodeId != first.id
                    nodeId = first.id
                    nodeName = first.name
                    if (changed) AppLog.i(TAG, "节点就绪：id=${first.id} name=${first.name}")
                    bindListener(first.id)
                    ensurePermission(first.id) { ok ->
                        if (ok) {
                            state = ConnState.READY
                            probeWatchApp()
                        } else {
                            state = ConnState.NO_PERMISSION
                        }
                    }
                }
                .addOnFailureListener { e ->
                    lastError = "读取手环节点失败：${e.message}"
                    AppLog.w(TAG, "getConnectedNodes 失败：${e.message}")
                }
        } catch (t: Throwable) {
            AppLog.w(TAG, "resolveNode 异常：${t.message}")
        }
    }

    /** 查手表上是否装了腕上漫画（区分「没装」与「包名不匹配」）。 */
    private fun probeWatchApp() {
        if (watchAppInstalled != null) return
        val api = nodeApi ?: return
        runCatching {
            api.isWearAppInstalled(WATCH_PKG)
                .addOnSuccessListener { installed ->
                    watchAppInstalled = installed == true
                    AppLog.i(TAG, "手表是否已装 $WATCH_PKG：$installed")
                }
                .addOnFailureListener { e ->
                    AppLog.w(TAG, "isWearAppInstalled 失败：${e.message}")
                }
        }
    }

    /**
     * 已注册监听的节点 id（**同步**标记，防重复注册）。
     *
     * 原写法用 Compose 状态 `listenerBound` 当护栏，但它只在 `addListener` 的
     * onSuccess 回调里才变 true（异步）；期间 resolveNode() 被多次调用（init + watcher + refresh）
     * 全都能过 `if (listenerBound) return` → addListener 被调 2 次 → 每条手表消息
     * 回调 2 次（日志里 app_data_ack / hs_pong 全部成对出现）。现在注册前同步占位，
     * 失败再回滚，使 `addListener` 对同一节点至多一次。
     */
    @Volatile
    private var registeredNodeId: String? = null

    private fun bindListener(id: String) {
        val api = messageApi ?: return
        // 同步护栏：同一节点只注册一次；换节点才重新注册
        if (registeredNodeId == id) return
        val prev = registeredNodeId
        registeredNodeId = id
        try {
            api.addListener(id, messageListener)
                .addOnSuccessListener {
                    listenerBound = true
                    AppLog.i(TAG, "消息监听已注册：$id")
                }
                .addOnFailureListener { e ->
                    val msg = e.message ?: ""
                    if (msg.contains("registered")) {
                        listenerBound = true
                    } else {
                        // 注册失败：回滚占位，允许后续重试
                        if (registeredNodeId == id) registeredNodeId = prev
                        if (isPackageNotInstalled(msg)) {
                            markPackageMismatch("注册消息监听")
                        } else if (isSignatureVerifyFailed(msg)) {
                            markSignatureMismatch("注册消息监听")
                        } else {
                            AppLog.w(TAG, "注册消息监听失败：$msg")
                        }
                    }
                }
        } catch (t: Throwable) {
            if (registeredNodeId == id) registeredNodeId = prev
            AppLog.w(TAG, "注册消息监听异常：${t.message}")
        }
    }

    private fun isPackageNotInstalled(msg: String): Boolean =
        msg.contains("app not installed", ignoreCase = true) ||
            msg.contains("PACKAGE_NOT_INSTALLED", ignoreCase = true) ||
            msg.contains("package not installed", ignoreCase = true)

    private fun isSignatureVerifyFailed(msg: String): Boolean =
        msg.contains("fingerprint verify failed", ignoreCase = true) ||
            msg.contains("SIGNATURE_VERIFY_FAILED", ignoreCase = true) ||
            msg.contains("signature verify", ignoreCase = true) ||
            msg.contains("fingerprint", ignoreCase = true)

    private fun markSignatureMismatch(where: String) {
        if (signatureMismatch) return
        signatureMismatch = true
        state = ConnState.SIG_MISMATCH
        lastError = "签名指纹不一致：包名已对齐（$hostPackage），但本 APK 的签名指纹与手表快应用的签名不同，" +
            "小米运动健康拒绝投递（$where）"
        AppLog.w(TAG, lastError ?: "")
    }

    private fun markPackageMismatch(where: String) {
        if (packageMismatch) return
        packageMismatch = true
        state = ConnState.PKG_MISMATCH
        lastError = "手表上没有与本机同包名（$hostPackage）的快应用，消息投递被拒（$where）"
        AppLog.w(TAG, lastError ?: "")
    }

    /** 先查 DEVICE_MANAGER，没有再请求；回调 ok。 */
    fun ensurePermission(id: String, onResult: (Boolean) -> Unit) {
        val auth = authApi
        if (auth == null) {
            onResult(false)
            return
        }
        auth.checkPermissions(id, arrayOf(Permission.DEVICE_MANAGER))
            .addOnSuccessListener { flags ->
                val granted = flags.isNotEmpty() && flags[0]
                if (granted) {
                    permissionGranted = true
                    onResult(true)
                    return@addOnSuccessListener
                }
                auth.requestPermission(id, Permission.DEVICE_MANAGER)
                    .addOnSuccessListener { perms ->
                        // 必须按 name 比较：Permission 没重写 equals()
                        val ok = perms.any {
                            it.name.equals(Permission.DEVICE_MANAGER.name, ignoreCase = true)
                        }
                        permissionGranted = ok
                        if (!ok) lastError = "未获得手环授权（DEVICE_MANAGER）"
                        onResult(ok)
                    }
                    .addOnFailureListener { e ->
                        lastError = "申请手环授权失败：${e.message}"
                        onResult(false)
                    }
            }
            .addOnFailureListener { e ->
                lastError = "查询手环授权失败：${e.message}"
                onResult(false)
            }
    }

    /**
     * 发送一条文本消息到手表（UTF-8 JSON）。
     * 失败回调给出可读原因；`app not installed` 会置 [packageMismatch] 并返回专门文案。
     */
    fun send(text: String, onResult: ((Boolean, String) -> Unit)? = null) {
        if (packageMismatch) {
            postResult(onResult, false, "包名不匹配：手表上没有 $hostPackage 的同名快应用")
            return
        }
        if (signatureMismatch) {
            postResult(onResult, false, "签名指纹不一致：本 APK 签名与手表快应用不同")
            return
        }
        val id = nodeId
        val api = messageApi
        if (id == null || api == null) {
            postResult(onResult, false, "手环未连接")
            return
        }
        try {
            val bytes = text.toByteArray(Charsets.UTF_8)
            api.sendMessage(id, bytes)
                .addOnSuccessListener {
                    AppLog.i(TAG, "发送成功 ${bytes.size}B：${text.take(80)}")
                    postResult(onResult, true, "已发送 ${bytes.size}B")
                }
                .addOnFailureListener { e ->
                    val raw = e.message ?: ""
                    if (isPackageNotInstalled(raw)) {
                        markPackageMismatch("发送消息")
                        postResult(onResult, false, "包名不匹配：手表上没有 $hostPackage 的同名快应用")
                    } else if (isSignatureVerifyFailed(raw)) {
                        markSignatureMismatch("发送消息")
                        postResult(onResult, false, "签名指纹不一致：本 APK 签名与手表快应用不同")
                    } else {
                        val msg = "发送失败：$raw"
                        lastError = msg
                        AppLog.w(TAG, "$msg（${bytes.size}B）")
                        postResult(onResult, false, msg)
                    }
                }
        } catch (t: Throwable) {
            val msg = "发送异常：${t.message}"
            lastError = msg
            AppLog.w(TAG, msg)
            postResult(onResult, false, msg)
        }
    }

    /** 唤起手表上的腕上漫画（interconnect 连接随页面建立）。 */
    fun launchWatchApp(onResult: ((Boolean) -> Unit)? = null) {
        val id = nodeId
        val api = nodeApi
        if (id == null || api == null) {
            onResult?.invoke(false)
            return
        }
        val ok = runCatching { api.launchWearApp(id, WATCH_LAUNCH_URI) }.isSuccess
        AppLog.i(TAG, "launchWearApp=$ok node=$id uri=$WATCH_LAUNCH_URI")
        mainHandler.post { onResult?.invoke(ok) }
    }

    /** 查询手表上是否装了腕上漫画。 */
    fun isWatchAppInstalled(onResult: (Boolean) -> Unit) {
        val api = nodeApi
        if (api == null) {
            onResult(false)
            return
        }
        api.isWearAppInstalled(WATCH_PKG)
            .addOnSuccessListener { installed ->
                watchAppInstalled = installed == true
                onResult(installed == true)
            }
            .addOnFailureListener { onResult(false) }
    }

    private fun postResult(onResult: ((Boolean, String) -> Unit)?, ok: Boolean, msg: String) {
        if (onResult == null) return
        if (Looper.myLooper() == Looper.getMainLooper()) onResult(ok, msg)
        else mainHandler.post { onResult(ok, msg) }
    }
}
