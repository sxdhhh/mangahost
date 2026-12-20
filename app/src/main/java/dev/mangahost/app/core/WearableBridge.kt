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
 * 小米穿戴 SDK（xms-wearable 1.4）通道封装 —— 手机侧与手表「腕上漫画」（`moe.yzf.comic`）直连。
 *
 * 通道：`MessageApi` ↔ 手表 `@system.interconnect`，经手机上安装的「小米运动健康」转发。
 * 结构直接照搬 NexioSchedule `wearable/WearableScheduleSync.kt`（同一个 SDK、同一套坑）：
 *
 *  - 必须先 `AuthApi.checkPermissions/requestPermission(DEVICE_MANAGER)`，否则 bind/send 报 permission denied；
 *  - **权限必须按 `Permission.name` 比较**：SDK 的 `Permission` 没有重写 `equals()`，
 *    `requestPermission` 回传的是 AIDL 反序列化出的新实例，`it == Permission.DEVICE_MANAGER` 恒 false；
 *  - 节点用 `NodeApi.connectedNodes` 取第一个；`node.id` 是消息路由用的节点 id，`node.name` 是显示名；
 *  - `MessageApi.addListener(id, listener)` 注册后，`OnMessageReceivedListener { nodeId, bytes }` 收手表消息；
 *  - 手表端 interconnect 连接随页面建立，App 不在前台时 `sendMessage` 会失败 →
 *    `NodeApi.launchWearApp(id, "hap://app/moe.yzf.comic/pages/index")` 唤起它。
 *
 * 本类只负责「通道」（节点 / 授权 / 收发 / 唤起），协议在 [WatchSync]。
 *
 * 状态全部是 Compose `mutableStateOf`，UI 直接读即可重组。
 */
object WearableBridge {
    private const val TAG = "WearableBridge"

    /** 手表端「腕上漫画」快应用包名（`bandcomic/src/manifest.json`）。 */
    const val WATCH_PKG = "moe.yzf.comic"

    /** 唤起手表端用的 hap 链接（`pages/index` 是首页，数据桥在 index.ux 里注册）。 */
    const val WATCH_LAUNCH_URI = "hap://app/$WATCH_PKG/pages/index"

    /** 连接状态（UI 直接读）。 */
    enum class ConnState { IDLE, NO_PERMISSION, NO_NODE, READY }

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
        if (!initialized.compareAndSet(false, true)) {
            // 已初始化：只重新扫一次节点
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
        resolveNode()
        startNodeWatcher()
        AppLog.i(TAG, "xms-wearable 初始化完成")
    }

    /** 重新扫节点（UI「连接手环」按钮）。 */
    fun refresh() {
        lastError = null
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
                        state = if (permissionGranted) ConnState.NO_NODE else ConnState.IDLE
                        AppLog.w(TAG, "connectedNodes 为空（手表未连接或小米运动健康未运行）")
                        return@addOnSuccessListener
                    }
                    val changed = nodeId != first.id
                    nodeId = first.id
                    nodeName = first.name
                    AppLog.i(TAG, "节点就绪：id=${first.id} name=${first.name} changed=$changed")
                    bindListener(first.id)
                    ensurePermission(first.id) { ok ->
                        if (ok) state = ConnState.READY else state = ConnState.NO_PERMISSION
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

    private fun bindListener(id: String) {
        val api = messageApi ?: return
        if (listenerBound) return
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
                        AppLog.i(TAG, "消息监听已注册（重复注册）")
                    } else {
                        AppLog.w(TAG, "注册消息监听失败：$msg")
                    }
                }
        } catch (t: Throwable) {
            AppLog.w(TAG, "注册消息监听异常：${t.message}")
        }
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
     * 失败回调给出可读原因；不自动唤起（唤起由协议层按需调用 [launchWatchApp]）。
     */
    fun send(text: String, onResult: ((Boolean, String) -> Unit)? = null) {
        val id = nodeId
        val api = messageApi
        if (id == null || api == null) {
            val msg = "手环未连接"
            postResult(onResult, false, msg)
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
                    val msg = "发送失败：${e.message}"
                    lastError = msg
                    AppLog.w(TAG, "$msg（${bytes.size}B）")
                    postResult(onResult, false, msg)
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
            .addOnSuccessListener { installed -> onResult(installed == true) }
            .addOnFailureListener { onResult(false) }
    }

    private fun postResult(onResult: ((Boolean, String) -> Unit)?, ok: Boolean, msg: String) {
        if (onResult == null) return
        if (Looper.myLooper() == Looper.getMainLooper()) onResult(ok, msg)
        else mainHandler.post { onResult(ok, msg) }
    }
}
