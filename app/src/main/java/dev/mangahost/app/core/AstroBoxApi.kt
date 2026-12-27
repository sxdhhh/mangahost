package dev.mangahost.app.core

import android.content.Context
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec

/**
 * AstroBox 本地 API（默认 `http://127.0.0.1:10721`）客户端。
 *
 * 协议取自 `AstroBoxCli`（`src/lib/auth.ts` + `src/lib/api.ts`）：
 *  - `POST /v2/auth/pairing-requests` → 用户在 AstroBox 里点允许；
 *  - 轮询 `GET /v2/auth/pairing-requests/{id}` 直到 `granted`；
 *  - `POST /v2/auth/challenges`（带指纹）→ 用 ed25519 私钥签名 `signingPayload`（base64url 无填充）；
 *  - `POST /v2/auth/sessions` → Bearer token；
 *  - `GET /v2/devices`、`POST /v2/devices/{id}/quick-apps/{pkg}/open`、
 *    `POST /v2/uploads`（multipart，字段 `file`）+ `POST /v2/queue/install` + `POST /v2/queue/{id}/start`。
 *
 * 地址默认 `http://127.0.0.1:10721`（用户不填就用默认，密级要求）。
 * 密钥和 token 存在 `filesDir/astrobox/cred.json`（App 私有目录）。
 */
object AstroBoxApi {
    private const val TAG = "AstroBoxApi"
    private const val PREF = "astrobox_cred"
    private const val KEY_PUB = "pub"
    private const val KEY_PRIV = "priv"
    private const val KEY_TOKEN = "token"
    private const val KEY_EXPIRES = "expires"
    private const val KEY_FP = "fp"

    /** 默认本地 API 地址（用户不填就是这个）。 */
    const val DEFAULT_BASE = "http://127.0.0.1:10721"

    /** 当前状态（UI 读）。 */
    enum class Phase { IDLE, WAITING_APPROVAL, PAIRED, ERROR }

    var phase: Phase by mutableStateOf(Phase.IDLE)
        private set
    var phaseMessage: String by mutableStateOf("未连接")
        private set

    /** 可用设备（`GET /v2/devices`）。 */
    data class Device(val id: String, val name: String, val state: String, val kind: String)
    var devices: List<Device> by mutableStateOf(emptyList())
        private set

    /** 队列进度。 */
    var queueMessage: String by mutableStateOf("")
        private set
    var queueProgress: Float by mutableStateOf(0f)
        private set
    var queueRunning: Boolean by mutableStateOf(false)
        private set

    var baseUrl: String = DEFAULT_BASE
        private set

    private var appContext: Context? = null
    private var prefs: android.content.SharedPreferences? = null

    fun init(ctx: Context) {
        if (appContext != null) return
        appContext = ctx.applicationContext
        prefs = appContext!!.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (prefs!!.getString(KEY_TOKEN, null) != null) phase = Phase.PAIRED
    }

    fun setBaseUrl(url: String) {
        baseUrl = url.trim().trimEnd('/').ifEmpty { DEFAULT_BASE }
    }

    /**
     * 生成 Ed25519 密钥对。
     *
     * ——2026-12-27：部分系统（实测荣耀 MagicOS）的 KeyPairGenerator 在**没调 `initialize()`**
     * 时直接 `generateKeyPair()` 会抛 `IllegalStateException: Not initialized`（页面表现成
     * 「配对异常：Not initialized」）。所以这里显式 initialize。
     *
     * 注意密钥长度：EdDSA 只接受 **255**（不是 256），传 256 会抛
     * `IllegalArgumentException: EdDSA only supports key size 255`。
     * 有的实现不认密钥长度参数（initialize(int) 抛 IAE）→ 退到不带参数的 initialize()，
     * 再退到只调 generateKeyPair()（旧行为，兼容本就正常的系统）。
     */
    private fun generateEd25519(): java.security.KeyPair {
        var last: Throwable? = null
        // 若干次尝试：算法名（Ed25519 / EdDSA）× provider（默认 → 逐个 provider）
        val algs = listOf("Ed25519", "EdDSA")
        for (alg in algs) {
            val gen = runCatching { KeyPairGenerator.getInstance(alg) }.getOrNull() ?: continue
            runCatching { gen.initialize(255, java.security.SecureRandom()) }
                .recoverCatching { gen.initialize(255) }
            runCatching { gen.generateKeyPair() }
                .onSuccess { return it }
                .onFailure { last = it }
        }
        for (alg in algs) {
            for (pv in java.security.Security.getProviders()) {
                val gen = runCatching { KeyPairGenerator.getInstance(alg, pv.name) }.getOrNull()
                    ?: continue
                runCatching { gen.initialize(255, java.security.SecureRandom()) }
                    .recoverCatching { gen.initialize(255) }
                runCatching { gen.generateKeyPair() }
                    .onSuccess { return it }
                    .onFailure { last = it }
            }
        }
        throw last ?: IllegalStateException("没有可用的 Ed25519 provider")
    }

    /** 读取 / 创建 ed25519 凭据（指纹 = sha256(pub) 十六进制）。 */
    private fun ensureKeys(): Triple<String, String, String> {
        val p = prefs ?: error("AstroBoxApi 未初始化")
        var pub = p.getString(KEY_PUB, null)
        var priv = p.getString(KEY_PRIV, null)
        var fp = p.getString(KEY_FP, null)
        if (pub == null || priv == null || fp == null) {
            val kp = generateEd25519()
            val pubBytes = kp.public.encoded
            // x509 SubjectPublicKeyInfo 末 32 字节是公钥原始字节
            val rawPub = pubBytes.takeLast(32).toByteArray()
            pub = Base64.encodeToString(rawPub, Base64.NO_WRAP).trimEnd('=').replace('+', '-').replace('/', '_')
            priv = Base64.encodeToString(kp.private.encoded, Base64.NO_WRAP)
            fp = sha256Hex(rawPub)
            p.edit().putString(KEY_PUB, pub).putString(KEY_PRIV, priv).putString(KEY_FP, fp).apply()
        }
        return Triple(pub, priv, fp)
    }

    private fun sha256Hex(data: ByteArray): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        return md.digest(data).joinToString("") { "%02x".format(it) }
    }

    private fun signPayload(privBase64: String, payload: String): String {
        val der = Base64.decode(privBase64, Base64.NO_WRAP)
        val key: PrivateKey = KeyFactory.getInstance("Ed25519").generatePrivate(PKCS8EncodedKeySpec(der))
        val sig = Signature.getInstance("Ed25519").apply {
            initSign(key)
            update(Base64.decode(payload, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP))
        }
        val out = sig.sign()
        return Base64.encodeToString(out, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    /** 启动配对：建 pairing-requests，然后后台轮询；回调 onPaired(ok)。 */
    suspend fun startPairing(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val (pub, priv, fp) = ensureKeys()
            phase = Phase.WAITING_APPROVAL
            phaseMessage = "等待在 AstroBox 里点允许…"
            val body = JSONObject().apply {
                put("clientName", "MangaHost")
                put("publicKey", pub)
                put("requestedScopes", org.json.JSONArray(listOf(
                    "device.read", "device.control", "resource.read", "resource.control",
                    "resource.install", "queue.read", "queue.control", "provider.read", "provider.control"
                )))
                put("deviceAllowlist", org.json.JSONArray())
            }.toString()
            val r = request("POST", "/v2/auth/pairing-requests", body.toByteArray(), "application/json")
            if (r.first != 202 && r.first != 200) {
                phase = Phase.ERROR
                phaseMessage = "配对请求失败：HTTP ${r.first} ${r.second.take(120)}"
                return@withContext false
            }
            val pairingId = JSONObject(r.second).getString("pairingId")
            var granted = false
            for (i in 0 until 300) {
                Thread.sleep(1000)
                val st = request("GET", "/v2/auth/pairing-requests/${enc(pairingId)}")
                if (st.first == 200) {
                    val s = JSONObject(st.second).optString("state", "")
                    if (s == "granted") { granted = true; break }
                    if (s == "denied") break
                }
            }
            if (!granted) {
                phase = Phase.ERROR
                phaseMessage = "配对未通过（超时或被拒绝）"
                return@withContext false
            }
            // challenge → sign → session
            val ch = request("POST", "/v2/auth/challenges", JSONObject().apply {
                put("fingerprint", fp)
            }.toString().toByteArray(), "application/json")
            if (ch.first != 200) {
                phase = Phase.ERROR
                phaseMessage = "challenge 失败：HTTP ${ch.first}"
                return@withContext false
            }
            val chObj = JSONObject(ch.second)
            val sig = signPayload(priv, chObj.getString("signingPayload"))
            val ses = request("POST", "/v2/auth/sessions", JSONObject().apply {
                put("challengeId", chObj.getString("challengeId"))
                put("signature", sig)
            }.toString().toByteArray(), "application/json")
            if (ses.first != 200) {
                phase = Phase.ERROR
                phaseMessage = "session 失败：HTTP ${ses.first}"
                return@withContext false
            }
            val token = JSONObject(ses.second).getString("token")
            prefs?.edit()?.putString(KEY_TOKEN, token)?.apply()
            phase = Phase.PAIRED
            phaseMessage = "已配对"
            AppLog.i(TAG, "AstroBox 已配对")
            true
        }.getOrElse {
            phase = Phase.ERROR
            phaseMessage = "配对异常：${it.message}"
            AppLog.w(TAG, "pairing exception: ${it.message}")
            false
        }
    }

    /** 拉设备列表（需要 token）。 */
    suspend fun refreshDevices(): Boolean = withContext(Dispatchers.IO) {
        if (!hasToken()) {
            phase = Phase.IDLE
            phaseMessage = "尚未配对：请先点「开始配对」，在 AstroBox 里点允许"
            return@withContext false
        }
        runCatching {
            val r = authRequest("GET", "/v2/devices")
            if (r.first == -1) {
                phase = Phase.IDLE
                phaseMessage = "尚未配对：请先点「开始配对」，在 AstroBox 里点允许"
                return@withContext false
            }
            if (r.first != 200) {
                phaseMessage = "拉设备失败：HTTP ${r.first} ${r.second.take(100)}"
                return@withContext false
            }
            val arr = JSONObject(r.second).optJSONArray("devices") ?: return@withContext false
            val list = ArrayList<Device>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(Device(
                    id = o.optString("deviceId", ""),
                    name = o.optString("name", "").trim(),
                    state = o.optString("connectionState", ""),
                    kind = o.optString("kind", ""),
                ))
            }
            devices = list
            phase = Phase.PAIRED
            phaseMessage = "已配对（${list.size} 个设备）"
            true
        }.getOrElse {
            phase = Phase.ERROR
            // 连不上 AstroBox 本地 API：手机后台把 AstroBox 杀了 / 没开 / 端口不对
            phaseMessage = "拉设备失败：${it.javaClass.simpleName}: ${it.message}\n" +
                "（AstroBox 需在后台运行并监听 $baseUrl；国产系统可能已把它清掉）"
            AppLog.w(TAG, "refreshDevices exception: ${it.message}")
            false
        }
    }

    /**
     * 上传 RPK 并排队安装（异步在 IO 线程执行，进度写 [queueMessage]/[queueProgress]）。
     * @return 任务 id（失败 null）
     */
    suspend fun uploadAndInstall(deviceId: String, file: File): String? = withContext(Dispatchers.IO) {
        runCatching {
            queueRunning = true
            queueProgress = 0f
            queueMessage = "上传中：${file.name}"
            val boundary = "----mangahost${System.nanoTime()}"
            val fileBytes = file.readBytes()
            val head = ("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"${file.name}\"\r\n" +
                "Content-Type: application/octet-stream\r\n\r\n").toByteArray()
            val tail = "\r\n--$boundary--\r\n".toByteArray()
            val body = head + fileBytes + tail
            val token = prefs?.getString(KEY_TOKEN, null) ?: return@withContext null
            val conn = (URL(baseUrl + "/v2/uploads").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000; readTimeout = 120000
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                doOutput = true
            }
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.readBytes()?.toString(Charsets.UTF_8) ?: ""
            conn.disconnect()
            if (code != 201 && code != 200) {
                queueMessage = "上传失败：HTTP $code ${text.take(120)}"
                return@withContext null
            }
            val uploadId = JSONObject(text).getString("uploadId")
            queueProgress = 0.5f
            queueMessage = "已上传，排队安装…"
            val q = authRequest("POST", "/v2/queue/install", JSONObject().apply {
                put("deviceId", deviceId); put("uploadId", uploadId)
            }.toString().toByteArray(), "application/json")
            if (q.first != 200 && q.first != 201) {
                queueMessage = "排队失败：HTTP ${q.first} ${q.second.take(120)}"
                return@withContext null
            }
            val taskId = JSONObject(q.second).getString("taskId")
            authRequest("POST", "/v2/queue/${enc(deviceId)}/start")
            // 轮询任务
            for (i in 0 until 120) {
                Thread.sleep(2000)
                val t = authRequest("GET", "/v2/queue/tasks/${enc(taskId)}")
                if (t.first != 200) continue
                val o = JSONObject(t.second)
                val st = o.optString("status", "")
                val prog = o.optDouble("progress", 0.0).toFloat()
                queueProgress = 0.5f + prog * 0.5f
                queueMessage = "安装中：${"%.0f".format(prog * 100)}%"
                if (st == "succeeded") {
                    queueProgress = 1f
                    queueMessage = "安装完成"
                    queueRunning = false
                    return@withContext taskId
                }
                if (st == "failed" || st == "canceled") {
                    queueMessage = "安装$st：${o.optString("errorDetail", o.optString("progressDesc", ""))}"
                    queueRunning = false
                    return@withContext null
                }
            }
            queueMessage = "安装轮询超时"
            queueRunning = false
            null
        }.getOrElse {
            queueMessage = "上传异常：${it.message}"
            queueRunning = false
            null
        }
    }

    // ── 低层 HTTP ──────────────────────────────────────────────

    private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")

    private fun request(method: String, path: String, body: ByteArray? = null, contentType: String? = null): Pair<Int, String> {
        val conn = (URL(baseUrl + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10000; readTimeout = 30000
            if (contentType != null) setRequestProperty("Content-Type", contentType)
            if (body != null) { doOutput = true; outputStream.use { it.write(body) } }
        }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.readBytes()?.toString(Charsets.UTF_8) ?: ""
        conn.disconnect()
        return code to text
    }

    /** 是否已有配对 token（有 token 才能调 /v2/devices 这类需要鉴权的接口）。 */
    fun hasToken(): Boolean = prefs?.getString(KEY_TOKEN, null) != null

    /**
     * 带 Bearer 的请求。
     * 无 token 时返回 `-1 to ""`（**不是 HTTP 状态码**），调用方要区分「未配对」和真正的网络失败。
     * 之前这里返回 `0`，UI 把 `0` 当成 HTTP 状态码直接打印，于是页面上永远只看到
     * 「拉设备失败：HTTP 0」，真正的原因（连不上 AstroBox / 被拒 / 超时）全被盖掉了。
     */
    private fun authRequest(method: String, path: String, body: ByteArray? = null, contentType: String? = null): Pair<Int, String> {
        val token = prefs?.getString(KEY_TOKEN, null) ?: return -1 to ""
        val conn = (URL(baseUrl + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10000; readTimeout = 30000
            setRequestProperty("Authorization", "Bearer $token")
            if (contentType != null) setRequestProperty("Content-Type", contentType)
            if (body != null) { doOutput = true; outputStream.use { it.write(body) } }
        }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.readBytes()?.toString(Charsets.UTF_8) ?: ""
        conn.disconnect()
        return code to text
    }
}
