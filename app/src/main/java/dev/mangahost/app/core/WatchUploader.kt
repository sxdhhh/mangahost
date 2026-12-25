package dev.mangahost.app.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * 上传到手表（bandcomic `import_comic_*` 协议；**不改 bandcomic**）。
 *
 * ## 协议（对齐官方插件 bandcomic_AstroBox-Plugin `event_handler.rs`）
 *
 * ```
 * ① header  {type:import_comic_header, sessionId, name, mode, files 或 chapters,
 *            importChapterProtocol:1, operation, bookId, stageId, revision,
 *            wchunks:<总片数>}                       ← 滑窗会话标记
 *    ← import_header_ack {type,name,sessionId,session}
 * ② chunk   {type:import_comic_chunk, sessionId, name, file, index, total, gseq, data}
 *    ← import_chunk_ack {type,name,sessionId,ack}   ← 累计 ACK：ack = 下一个仍缺失的 gseq
 * ③ done    {type:import_comic_done, sessionId, name}
 *    ← import_comic_result {type,sessionId,name,success,savedPages,totalPages,failedFiles,indexSuccess,error}
 * ```
 *
 * ## 为什么用滑窗（官方同款）
 *
 * 手表端 `handleImportComicChunk` 收到分片**立刻回 ack，不等写盘**（`startImportWrite`
 * 异步无背压）。逐片停等时每片都要等一次 BLE 往返，慢；而全速发片又会把解码/写盘队列
 * 堆爆内存触发重启。官方插件的解法是**滑窗 + 累计 ACK**：任一时刻最多 `window` 帧在途，
 * 接收方按 `gseq` 乱序缓存、按连续前沿消费，每收一帧回一个累计 ACK（`ack` = 下一个仍缺失
 * 的 gseq）。窗口大小由手表握手 `caps.importWindow` 声明（bandcomic 默认 4）。
 *
 * ## 为什么按手表设置压缩
 *
 * 官方插件按 `hs_pong.settings.imageSize / imageQuality`（bandcomic 默认 480 / 50）压缩，
 * 我们之前固定 720p / 85，单页体积大 4~8 倍 → 分片数、解码内存、写盘耗时全部放大。
 *
 * ## 为什么不做跨会话续传
 *
 * 手表端 `cancelCurrentImport` 会 `abortComicImport` 删掉旧 stage 目录，重启后
 * `cleanTempFiles` 也会清掉不在 comics.json 里的孤儿目录（`protectDir` 只在内存里）。
 * 所以「跳过已传页」必然导致手表 stage 为空 → `commitComicImport` 校验失败 →
 * 「索引更新失败：文件未完整保存，旧章节已保留」。官方插件重启后也是**全量重传**。
 */
object WatchUploader {
    /**
     * 上传分辨率。
     * - [FOLLOW_WATCH]：跟随手表设置（`hs_pong.settings.imageSize/imageQuality`，官方同款，默认）
     * - 其余：手动指定目标宽度（质量 85）
     */
    enum class Resolution(val label: String, val widthPx: Int?, val quality: Int?) {
        FOLLOW_WATCH("跟随手表", null, null),
        ORIGINAL("原图", null, null),
        W1080("1080p", 1080, 85),
        W720("720p", 720, 85),
        W480("480p", 480, 85),
    }

    var resolution: Resolution by mutableStateOf(Resolution.FOLLOW_WATCH)

    /**
     * 上传节流档位（页间停顿）。
     *
     * 手表端 `handleImportComicChunk` 收到分片**立刻回 ack，不等写盘**
     * （`startImportWrite` 的 `inflightWrites` 无上限），所以「累计 ACK 前进」只代表
     * base64 进了 JS 堆，不代表 `writeArrayBuffer` 完成。窗口再小也挡不住
     * 「整页连发」——唯一有效的是**页闸**：当前页的片全部 ACK 完，再停 [pageGapMs]
     * 才放行下一页（见 [sendWindowed] 的 pageCap）。这一停给 `join("")` 峰值内存
     * 释放 + GC + 写盘留出时间，是长期上传不触发手表重启的关键。
     */
    enum class Pace(val label: String, val pageGapMs: Long) {
        SAFE("安全（每页停 1.2s）", 1200L),
        BALANCED("均衡（每页停 0.6s）", 600L),
        FAST("快速（每页停 0.2s）", 200L),
    }

    var pace: Pace by mutableStateOf(Pace.SAFE)

    private const val TAG = "Upload"
    /**
     * 分片大小（base64 字符）。
     *
     * 官方 32768；xms-wearable 的 sendMessage 实测帧上限 31.3–33.2KB：
     * 32768 字符 → 整帧 ≈ 33.2KB 必失败（日志 `sendMessage failed（33252B）`）。
     * 16384 → 整帧 ≈ 21.9KB，稳定。
     */
    private const val CHUNK_CHARS = 16384
    /** header ack 后等手表建目录（handleImportComicHeader 的 mkdir 是异步的）。 */
    private const val DIR_SETTLE_MS = 400L
    private const val ACK_TIMEOUT_MS = 5000L
    private const val CHUNK_ACK_TIMEOUT_MS = 1500L
    private const val CHUNK_MAX_ROUNDS = 4
    private const val HEADER_MAX_ROUNDS = 3
    /** 滑窗：单次 ACK 等待（官方 ackTimeout 3000ms）。 */
    private const val WINDOW_ACK_TIMEOUT_MS = 3000L
    /** 滑窗：ACK 超时/停滞的最大重发次数（官方 maxRetry 5）。 */
    private const val WINDOW_MAX_RETRY = 5
    /** 滑窗：窗口上限（官方 clamp 1..16；手表默认 4）。 */
    private const val WINDOW_MAX = 16
    /** 每页发完后的节流间隔（逐片停等路径用）。 */
    private const val PAGE_GAP_MS = 800L
    /** 手表端 `importChapterProtocol` 常量（bandcomic `comicImport.js`）。 */
    private const val CHAPTER_IMPORT_PROTOCOL = 1
    /** 断点记录文件名（仅用于 UI 提示「存在未完成的上传」，不再用于跳过已传页）。 */
    private const val CHECKPOINT_FILE = "watch_upload_checkpoint.json"

    /** 上传进度快照（UI 观察）。 */
    data class Snapshot(
        val running: Boolean = false,
        val title: String = "",
        val donePages: Int = 0,
        val totalPages: Int = 0,
        val doneBooks: Int = 0,
        val totalBooks: Int = 0,
        val resumedPages: Int = 0,
        val error: String? = null,
        val finished: Boolean = false,
        /** 本次是否走滑窗协议（false = 手表未声明 importWindow，走逐片停等）。 */
        val windowed: Boolean = false,
        /** 本次窗口大小。 */
        val window: Int = 0,
        /** 本次实际使用的压缩参数（宽 / 质量）。 */
        val imageWidth: Int = 0,
        val imageQuality: Int = 0,
        /** 本次节流档位标签。 */
        val paceLabel: String = "",
    )

    var snapshot: Snapshot by mutableStateOf(Snapshot())
        private set

    /** 上传日志（UI 显示；同时写 AppLog Category.POST）。 */
    var logs: List<String> by mutableStateOf(emptyList())
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val pending = ConcurrentHashMap<String, (JSONObject) -> Unit>()
    /** 滑窗累计 ACK 通道（每次上传新建）。 */
    @Volatile private var ackChannel: Channel<Int>? = null
    @Volatile private var ackSession: String = ""

    /** 在 App.onCreate 或页面进入时调用：挂上 [WatchSync.extraMessageHandler]。 */
    fun install() {
        WatchSync.extraMessageHandler = { obj -> dispatch(obj) }
    }

    private fun dispatch(obj: JSONObject): Boolean {
        val t = obj.optString("type", "")
        if (t != "import_header_ack" && t != "import_chunk_ack" && t != "import_comic_result") return false
        val sid = obj.optString("sessionId", obj.optString("session", ""))
        if (t == "import_chunk_ack") {
            // 滑窗会话：ack 是累计值（下一个仍缺失的 gseq），没有 file/index
            if (obj.has("ack") && sid == ackSession) {
                val ack = obj.optInt("ack", -1)
                if (ack >= 0) ackChannel?.trySend(ack)
                return true
            }
            val key = "ack-chunk:$sid:" + obj.optString("file", "") + ":" + obj.optInt("index", -1)
            pending.remove(key)?.invoke(obj)
            return true
        }
        val key = if (t == "import_header_ack") "ack-header:$sid" else "result:$sid"
        val waiter = pending.remove(key)
        if (waiter != null) {
            waiter(obj)
        } else if (t == "import_comic_result") {
            AppLog.i(TAG, "收到 import_comic_result：${obj.optString("error", "")}", AppLog.Category.POST)
        }
        return true
    }

    /** 当前是否在跑。 */
    fun isRunning(): Boolean = snapshot.running

    /** 取消：停止发片。 */
    fun cancel() {
        job?.cancel()
        job = null
        pending.clear()
        ackChannel?.close()
        ackChannel = null
        snapshot = snapshot.copy(running = false)
        addLog("已取消上传")
    }

    /** 清空断点记录（放弃提示）。 */
    fun clearCheckpoint(ctx: Context) {
        runCatching { File(ctx.filesDir, CHECKPOINT_FILE).delete() }
    }

    /** 是否有未完成的上传记录（仅提示用；下次上传仍会全量重传）。 */
    fun hasCheckpoint(ctx: Context): Boolean = runCatching {
        File(ctx.filesDir, CHECKPOINT_FILE).let { it.isFile && it.length() > 0L }
    }.getOrDefault(false)

    /**
     * 开始上传（纯本地，不依赖任何源）。
     *
     * @param uploadSource 是否先下发源配置（WatchSync.sendSelectedSources，可选）
     */
    fun start(
        ctx: Context,
        comicIds: List<String>,
        uploadSource: Boolean = false,
        sourceKeyHint: String? = null,
        /** 线上上传：本地没有已下载页时，从源（[MangaSource]）拉取。默认 false = 纯本地。 */
        online: Boolean = false,
        /** 线上上传用的源（online=true 时必填）。 */
        src: MangaSource? = null,
    ) {
        if (snapshot.running) return
        install()
        job = scope.launch {
            snapshot = Snapshot(running = true, totalBooks = comicIds.size)
            logs = emptyList()
            addLog("开始上传 ${comicIds.size} 本（${if (online) "线上：源 ${src?.name ?: "?"}" else "本地已下载"}）")
            if (uploadSource) {
                addLog("先下发源配置到手表…")
                runCatching { WatchSync.sendSelectedSources() }
            }
            var doneBooks = 0
            for (cid in comicIds) {
                if (!snapshot.running) break
                val ok = runCatching {
                    if (online && src != null) uploadOnline(ctx, src, cid)
                    else uploadLocal(ctx, cid, sourceKeyHint)
                }.getOrElse { t ->
                    addLog("异常：${t.message}")
                    false
                }
                if (ok) doneBooks++
                snapshot = snapshot.copy(doneBooks = doneBooks)
            }
            snapshot = snapshot.copy(running = false, finished = true)
            addLog("上传结束：成功 $doneBooks / ${comicIds.size}")
        }
    }

    /**
     * 线上上传（保留的旧路径）：本地没有下载时从源拉详情/章节图，再走同一套滑窗协议。
     *
     * 用户要求「线上上传的话应该还要保留」：默认走本地，只有显式选线上才用这条。
     */
    private suspend fun uploadOnline(ctx: Context, src: MangaSource, comicId: String): Boolean {
        val d = MangaRepository.detail(src, comicId).getOrNull()
        if (d == null) { addLog("详情失败：$comicId"); return false }
        snapshot = snapshot.copy(title = d.name)
        val sessionId = "mh_" + System.currentTimeMillis() + "_" + (0..9999).random()
        if (d.totalChapters <= 0) { addLog("该漫画没有可上传章节：${d.name}"); return false }
        val totalChapters = d.totalChapters
        if (totalChapters > 1) {
            val chapters = ArrayList<Pair<Int, ChapterImages>>()
            for (ch in 1..totalChapters) {
                val ci = MangaRepository.chapterImages(src, comicId, ch).getOrNull()
                if (ci == null) { addLog("章节 $ch 列表失败"); continue }
                chapters.add(ch to ci)
            }
            if (chapters.isEmpty()) { addLog("没有任何可上传章节：${d.name}"); return false }
            val chJson = JSONArray()
            val allFiles = ArrayList<Pair<String, File>>()
            val tmpRoot = File(ctx.cacheDir, "upload_online/$comicId")
            for ((num, ci) in chapters) {
                val rawTitle = ci.title.trim().ifBlank { "第${num}章" }
                val cleanTitle = rawTitle.map { if (it in "\\/:*?\"<>|") '_' else it }.joinToString("")
                val chapName = num.toString() + "　" + cleanTitle
                val files = ci.urls.indices.map { (it + 1).toString() }
                chJson.put(JSONObject().apply {
                    put("chapterNum", num)
                    put("title", cleanTitle)
                    put("name", chapName)
                    put("pageCount", ci.urls.size)
                    put("files", JSONArray(files))
                })
                ci.urls.forEachIndexed { i, u ->
                    val f = File(tmpRoot, "$num/${i + 1}.jpg")
                    if (!f.isFile || f.length() == 0L) {
                        f.parentFile?.mkdirs()
                        val bytes = fetchBytes(u)
                        if (bytes != null) f.writeBytes(bytes)
                    }
                    allFiles.add((chapName + "/" + (i + 1)) to f)
                }
            }
            val header = JSONObject().apply {
                put("type", "import_comic_header")
                put("sessionId", sessionId)
                put("name", d.name)
                put("mode", "multi")
                put("chapters", chJson)
            }
            return doUploadFiles(ctx, src.key, comicId, d.name, allFiles, sessionId, header)
        }
        val images = MangaRepository.chapterImages(src, comicId, 1).getOrNull()
        if (images == null) { addLog("章节图列表失败：${d.name}"); return false }
        val files = images.urls.indices.map { (it + 1).toString() }
        val header = JSONObject().apply {
            put("type", "import_comic_header")
            put("sessionId", sessionId)
            put("name", d.name)
            put("mode", "single")
            put("files", JSONArray(files))
        }
        val tmpRoot = File(ctx.cacheDir, "upload_online/$comicId/1")
        val all = images.urls.mapIndexed { i, u ->
            val f = File(tmpRoot, "${i + 1}.jpg")
            if (!f.isFile || f.length() == 0L) {
                f.parentFile?.mkdirs()
                val bytes = fetchBytes(u)
                if (bytes != null) f.writeBytes(bytes)
            }
            (i + 1).toString() to f
        }
        return doUploadFiles(ctx, src.key, comicId, d.name, all, sessionId, header)
    }

    /** 线上上传用：HTTP 取字节。 */
    private fun fetchBytes(url: String): ByteArray? = runCatching {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 30000
        c.setRequestProperty("Accept-Encoding", "identity")
        c.setRequestProperty("User-Agent", "Mozilla/5.0 mangahost")
        try { if (c.responseCode == 200) c.inputStream.use { it.readBytes() } else null } finally { runCatching { c.disconnect() } }
    }.getOrNull()

    private fun addLog(msg: String) {
        logs = logs + msg
        AppLog.i(TAG, msg, AppLog.Category.POST)
    }

    /**
     * 纯本地上传：从 [DownloadStore] 读本地已下载的漫画。
     *
     * 目录约定：filesDir/comics/<sourceKey>/<comicId>/
     *   meta.json、cover.jpg、chapters/<n>/001.jpg…
     */
    private suspend fun uploadLocal(ctx: Context, comicId: String, sourceKeyHint: String?): Boolean {
        val task = DownloadStore.tasks().firstOrNull {
            it.comicId == comicId && (sourceKeyHint == null || it.sourceKey == sourceKeyHint)
        }
        val sourceKey = task?.sourceKey ?: sourceKeyHint
        if (sourceKey == null) {
            addLog("找不到本地下载记录：$comicId")
            return false
        }
        val dir = DownloadStore.comicDir(ctx, sourceKey, comicId)
        if (!dir.isDirectory) { addLog("本地目录不存在：$comicId"); return false }
        val meta = LocalMeta.load(dir)
        val name = meta?.name?.ifBlank { null } ?: task?.name?.ifBlank { null } ?: comicId
        snapshot = snapshot.copy(title = name)
        val chapDirs = File(dir, "chapters").listFiles()
            ?.filter { it.isDirectory && it.name.toIntOrNull() != null }
            ?.map { it.name.toInt() }
            ?.sorted()
            ?: emptyList()
        if (chapDirs.isEmpty()) { addLog("本地没有可上传的章节：$name"); return false }
        val sessionId = "mh_" + System.currentTimeMillis() + "_" + (0..9999).random()
        val titleMap = meta?.chapterTitles ?: emptyMap()
        return if (chapDirs.size > 1) uploadLocalMulti(ctx, sourceKey, comicId, name, chapDirs, titleMap, sessionId)
        else uploadLocalSingle(ctx, sourceKey, comicId, name, chapDirs.first(), sessionId)
    }

    private fun localPages(ctx: Context, sourceKey: String, comicId: String, chapter: Int): List<File> {
        val dir = DownloadStore.chapterDir(ctx, sourceKey, comicId, chapter)
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && it.length() > 0L && it.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") }
            ?.sortedBy { it.name }
            ?: emptyList()
    }

    /** 单章：mode=single，files=["1","2",…] */
    private suspend fun uploadLocalSingle(
        ctx: Context, sourceKey: String, comicId: String, name: String, chapter: Int, sessionId: String,
    ): Boolean {
        val pages = localPages(ctx, sourceKey, comicId, chapter)
        if (pages.isEmpty()) { addLog("本地没有页：$name 第${chapter}章"); return false }
        val files = pages.indices.map { (it + 1).toString() }
        val header = JSONObject().apply {
            put("type", "import_comic_header")
            put("sessionId", sessionId)
            put("name", name)
            put("mode", "single")
            put("files", JSONArray(files))
        }
        val all = pages.mapIndexed { i, f -> (i + 1).toString() to f }
        return doUploadFiles(ctx, sourceKey, comicId, name, all, sessionId, header)
    }

    /** 多章：mode=multi，chapters[].name = "<num>　<清洗后的标题>" */
    private suspend fun uploadLocalMulti(
        ctx: Context, sourceKey: String, comicId: String, name: String, chapters: List<Int>,
        titleMap: Map<Int, String>, sessionId: String,
    ): Boolean {
        val chJson = JSONArray()
        val allFiles = ArrayList<Pair<String, File>>()
        for (num in chapters) {
            val pages = localPages(ctx, sourceKey, comicId, num)
            if (pages.isEmpty()) { addLog("章节 $num 本地为空，跳过"); continue }
            val rawTitle = (titleMap[num] ?: "").trim().ifBlank { "第${num}章" }
            // 手表端 legacyComicImportPlan 严格校验：
            //   c.name === c.chapterNum + "　" + sanitizeFolderName(c.title.trim() || "第N章")
            val cleanTitle = rawTitle.map { if (it in "\\/:*?\"<>|") '_' else it }.joinToString("")
            val chapName = num.toString() + "　" + cleanTitle
            val files = pages.indices.map { (it + 1).toString() }
            chJson.put(JSONObject().apply {
                put("chapterNum", num)
                put("title", cleanTitle)
                put("name", chapName)
                put("pageCount", pages.size)
                put("files", JSONArray(files))
            })
            pages.forEachIndexed { i, f -> allFiles.add((chapName + "/" + (i + 1)) to f) }
        }
        if (allFiles.isEmpty()) { addLog("没有任何可上传章节：$name"); return false }
        val header = JSONObject().apply {
            put("type", "import_comic_header")
            put("sessionId", sessionId)
            put("name", name)
            put("mode", "multi")
            put("chapters", chJson)
        }
        return doUploadFiles(ctx, sourceKey, comicId, name, allFiles, sessionId, header)
    }

    /** 本次上传实际使用的压缩参数。 */
    private fun effectiveImage(): Pair<Int?, Int> {
        val r = resolution
        return when (r) {
            Resolution.FOLLOW_WATCH -> WatchSync.watchImageSize to WatchSync.watchImageQuality
            Resolution.ORIGINAL -> null to 100
            else -> r.widthPx to (r.quality ?: 85)
        }
    }

    /**
     * 发 header → 等 ack → 发分片（滑窗 / 逐片停等）→ done → 等 result。
     *
     * 每次上传都用**新的 stageId**（手表端 stage 目录在重启/取消后会被清，跨会话续传不成立）。
     */
    private suspend fun doUploadFiles(
        ctx: Context, sourceKey: String, comicId: String, name: String,
        allFiles: List<Pair<String, File>>, sessionId: String, header: JSONObject,
    ): Boolean {
        val bookId = bookIdOf(sourceKey, comicId)
        val stageId = newStageId()
        val (imgW, imgQ) = effectiveImage()
        val window = WatchSync.watchImportWindow.coerceIn(0, WINDOW_MAX)
        val windowed = window > 0
        snapshot = snapshot.copy(
            windowed = windowed, window = window,
            imageWidth = imgW ?: 0, imageQuality = imgQ,
            paceLabel = pace.label,
        )
        addLog(
            "协议：${if (windowed) "滑窗 window=$window" else "逐片停等（手表未声明 importWindow）"}" +
                " · 压缩 ${imgW?.let { "宽${it}px" } ?: "原图"}/q$imgQ · 节流 ${pace.label}",
        )

        // ① 预编码：读本地 → 压缩 → base64 → 切片（滑窗需要先知道总片数 wchunks）
        val chunked = ArrayList<Pair<String, List<String>>>()
        var totalChunks = 0
        var readFail = 0
        for ((fileKey, f) in allFiles) {
            val raw = f.takeIf { it.isFile && it.length() > 0L }?.let { runCatching { it.readBytes() }.getOrNull() }
            if (raw == null) { addLog("本地文件读取失败：$fileKey"); readFail++; continue }
            val bytes = shrink(raw, imgW, imgQ) ?: raw
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            val parts = ArrayList<String>((b64.length + CHUNK_CHARS - 1) / CHUNK_CHARS)
            var i = 0
            while (i < b64.length) {
                parts.add(b64.substring(i, minOf(b64.length, i + CHUNK_CHARS)))
                i += CHUNK_CHARS
            }
            chunked.add(fileKey to parts)
            totalChunks += parts.size
        }
        if (chunked.isEmpty()) { addLog("没有可发送的页：$name"); return false }
        if (readFail > 0) addLog("有 $readFail 页本地读取失败（已跳过）")

        // ② header 补事务字段 + 滑窗标记
        header.put("importChapterProtocol", CHAPTER_IMPORT_PROTOCOL)
        header.put("operation", "replace_book")
        header.put("bookId", bookId)
        header.put("stageId", stageId)
        header.put("revision", revisionTag(imgW, imgQ))
        if (windowed) header.put("wchunks", totalChunks)

        if (!sendHeaderWithAck(sessionId, header)) {
            addLog("header 无 ack（$name）")
            return false
        }

        // ③ 发分片
        val totalPages = chunked.size
        snapshot = snapshot.copy(donePages = 0, totalPages = totalPages)
        val ok = if (windowed) {
            sendWindowed(sessionId, name, chunked, window, totalChunks)
        } else {
            sendStopAndWait(sessionId, name, chunked)
        }
        if (!ok) {
            addLog("分片发送中断（$name）")
            return false
        }

        // ④ done + result
        val done = JSONObject().apply {
            put("type", "import_comic_done")
            put("sessionId", sessionId)
            put("name", name)
        }
        val result = sendWait("result:$sessionId", done, ACK_TIMEOUT_MS * 4)
        if (result == null) {
            addLog("done 无 result（$name）")
            return false
        }
        val success = result.optBoolean("success", false)
        val err = result.optString("error", "")
        if (success) {
            addLog("上传成功：$name（${result.optInt("savedPages")} 页）")
            clearCheckpoint(ctx)
        } else {
            addLog("手表拒绝：$name → $err")
            snapshot = snapshot.copy(error = err.ifBlank { "手表拒绝" })
        }
        return success
    }

    /**
     * 滑窗发送（官方 `windowedSender.js` / `transfer.rs` 同款）：
     * 任一时刻最多 [window] 帧在途；收到累计 ACK（ack = 下一个仍缺失的 gseq）→ 窗口前移；
     * ACK 停滞（重复 ACK）→ go-back-N 整窗重发一次；ACK 超时 → 整窗重发。
     */
    private suspend fun sendWindowed(
        sessionId: String, name: String, chunked: List<Pair<String, List<String>>>,
        window: Int, totalChunks: Int,
    ): Boolean {
// 全局顺序：按文件顺序、文件内按片序
        val order = ArrayList<Triple<String, Int, Int>>(totalChunks) // (fileKey, index, total)
        // 每页独占的 gseq 区间终点（exclusive）：窗口右边界会被它截断，
        // 保证同一时刻只有 1 页在手表侧落盘（dataBridge.inflightWrites 无上限）。
        val pageEnd = ArrayList<Int>(chunked.size)
        for ((fileKey, parts) in chunked) {
            for (ci in parts.indices) order.add(Triple(fileKey, ci, parts.size))
            pageEnd.add(order.size)
        }
        val ch = Channel<Int>(Channel.UNLIMITED)
        ackChannel = ch
        ackSession = sessionId
        var base = 0          // 首个未确认 gseq（= 对端累计 ACK）
        var next = 0          // 下一个待发 gseq
        var retry = 0
        var retxBase = -1
        var pagesDone = 0
        var page = 0          // 当前正在传的页（pageEnd 下标）
        var aborted = false
        var abortReason = ""

        suspend fun pump() {
            // 页闸：窗口右边界 = min(累计ACK + window, 当前页末)。下一页的片绝不提前发。
            val pageCap = pageEnd.getOrElse(page) { totalChunks }
            val limit = minOf(base + window, pageCap, totalChunks)
            while (!aborted && next < limit) {
                if (!snapshot.running) return
                val g = next
                val (fileKey, ci, total) = order[g]
                val msg = JSONObject().apply {
                    put("type", "import_comic_chunk")
                    put("sessionId", sessionId)
                    put("name", name)
                    put("file", fileKey)
                    put("index", ci)
                    put("total", total)
                    put("gseq", g)
                    put("data", chunked.first { it.first == fileKey }.second[ci])
                }
                next++
                // 等 transport 回执：不等的话 sendMessage 会瞬间堆一堆，手表侧直接压爆
                val sent = sendRawAwait(msg.toString())
                if (!sent) {
                    aborted = true
                    abortReason = "发送失败（第 $g/$totalChunks 片，手表可能已重启）"
                    return
                }
            }
        }

        try {
            // header ack 后手表还在异步 mkdir，等它建完目录再发首片
            if (DIR_SETTLE_MS > 0L) delay(DIR_SETTLE_MS)
            pump()
            while (base < totalChunks) {
                if (!snapshot.running) return false
                if (aborted) {
                    addLog(abortReason.ifBlank { "发送中断" })
                    return false
                }
                val ack = withTimeoutOrNull(WINDOW_ACK_TIMEOUT_MS) { ch.receive() }
                if (ack == null) {
                    // ACK 超时：整窗重发（整窗全丢时没有重复 ACK 可依赖）
                    retry++
                    if (retry > WINDOW_MAX_RETRY) {
                        addLog("滑窗 ACK 超时重发超限（base=$base/$totalChunks）")
                        return false
                    }
                    next = base
                    pump()
                    if (aborted) {
                        addLog(abortReason.ifBlank { "发送中断" })
                        return false
                    }
                    continue
                }
                if (ack > base) {
                    base = ack.coerceAtMost(totalChunks)
                    next = maxOf(next, base)
                    retry = 0
                    retxBase = -1
                    // 页闸推进：累计 ACK 越过整页区间才放下一页，并给写盘/GC 让时间
                    // （手表 ack 不等写盘，inflightWrites 无上限 → 只能靠发送方闸住）。
                    var advanced = false
                    while (page < pageEnd.size && base >= pageEnd[page]) {
                        page++
                        advanced = true
                    }
                    val doneFiles = page.coerceAtMost(chunked.size)
                    if (doneFiles != pagesDone) {
                        pagesDone = doneFiles
                        snapshot = snapshot.copy(donePages = pagesDone, totalPages = chunked.size)
                    }
                    if (advanced && page < pageEnd.size && pace.pageGapMs > 0L) {
                        delay(pace.pageGapMs)
                    }
                    pump()
                } else if (ack == base && next > base && retxBase != base) {
                    // 严格重复 ACK = 停滞 → go-back-N 整窗重发（同一停滞点只重传一次）
                    retxBase = base
                    next = base
                    pump()
                }
            }
            // 最后一页也要落盘：收尾前给一次停顿
            if (pace.pageGapMs > 0L) delay(pace.pageGapMs)
            snapshot = snapshot.copy(donePages = chunked.size, totalPages = chunked.size)
            return true
        } finally {
            ackChannel = null
            ackSession = ""
            ch.close()
        }
    }

    /** 逐片停等（手表未声明 importWindow 时的旧协议）。 */
    private suspend fun sendStopAndWait(
        sessionId: String, name: String, chunked: List<Pair<String, List<String>>>,
    ): Boolean {
        var pagesDone = 0
        for ((fileKey, parts) in chunked) {
            if (!snapshot.running) return false
            var ok = true
            for (idx in parts.indices) {
                val msg = JSONObject().apply {
                    put("type", "import_comic_chunk")
                    put("sessionId", sessionId)
                    put("name", name)
                    put("file", fileKey)
                    put("index", idx)
                    put("total", parts.size)
                    put("data", parts[idx])
                }
                if (!sendChunkWithAck(sessionId, fileKey, idx, msg)) {
                    ok = false
                    addLog("分片无 ack：$fileKey#$idx")
                    break
                }
            }
            if (!ok) return false
            pagesDone++
            snapshot = snapshot.copy(donePages = pagesDone, totalPages = chunked.size)
            delay(PAGE_GAP_MS)
        }
        return true
    }

    private suspend fun sendHeaderWithAck(sessionId: String, header: JSONObject): Boolean {
        val key = "ack-header:$sessionId"
        for (round in 0 until HEADER_MAX_ROUNDS) {
            val ack = sendWait(key, header, ACK_TIMEOUT_MS)
            if (ack != null) return true
            addLog("header ack 超时，重发（第 ${round + 1} 次）")
        }
        return false
    }

    private suspend fun sendChunkWithAck(sessionId: String, fileKey: String, idx: Int, msg: JSONObject): Boolean {
        val key = "ack-chunk:$sessionId:$fileKey:$idx"
        for (round in 0 until CHUNK_MAX_ROUNDS) {
            val ack = sendWait(key, msg, CHUNK_ACK_TIMEOUT_MS)
            if (ack != null) return true
        }
        return false
    }

    /** 发一条消息并等 transport 回执（避免把 sendMessage 队列堆满）。 */
    private suspend fun sendRawAwait(text: String, timeoutMs: Long = 6000L): Boolean =
        suspendCancellableCoroutine { cont ->
            var done = false
            WatchSync.selfSendRaw(text) { ok, _ ->
                if (!done) {
                    done = true
                    if (cont.isActive) cont.resume(ok)
                }
            }
            scope.launch {
                delay(timeoutMs)
                if (!done) {
                    done = true
                    if (cont.isActive) cont.resume(false)
                }
            }
        }

    /** 发消息 + 等指定 key 的回执（超时返回 null）。 */
    private suspend fun sendWait(key: String, msg: JSONObject, timeoutMs: Long): JSONObject? =
        suspendCancellableCoroutine { cont ->
            var done = false
            pending[key] = { obj ->
                if (!done) { done = true; cont.resume(obj) }
            }
            WatchSync.selfSendRaw(msg.toString())
            scope.launch {
                delay(timeoutMs)
                if (!done) {
                    done = true
                    pending.remove(key)
                    if (cont.isActive) cont.resume(null)
                }
            }
        }

    /** 上传前按目标宽度等比缩放并重编码 JPEG；不需要或失败返回 null（用原字节）。 */
    private fun shrink(bytes: ByteArray, targetW: Int?, quality: Int): ByteArray? {
        if (targetW == null) return null
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            val w = opts.outWidth
            val h = opts.outHeight
            if (w <= 0 || h <= 0) return@runCatching null
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
            val scaled = if (w > targetW) {
                val scale = targetW.toFloat() / w
                Bitmap.createScaledBitmap(bmp, targetW, (h * scale).toInt().coerceAtLeast(1), true)
            } else bmp
            val bos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(10, 100), bos)
            if (scaled !== bmp) scaled.recycle()
            bmp.recycle()
            bos.toByteArray().takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    /** 压缩参数标签（写进 header.revision，手表端按它区分版本）。 */
    private fun revisionTag(width: Int?, quality: Int): String =
        (width?.let { "w$it" } ?: "orig") + "_q$quality"

    // ── 身份 ─────────────────────────────────────────────────────
    /** 书身份：手表端 `bookId` 只允许 `[\w-]{1,160}`。 */
    private fun bookIdOf(sourceKey: String, comicId: String): String {
        val raw = "mh_" + sourceKey + "_" + comicId
        val ok = raw.all { it.isLetterOrDigit() || it == '_' || it == '-' }
        return if (ok && raw.length <= 160) raw else sha1Hex(raw).take(40)
    }

    /** 手表端 `stageId` 合法格式（`[\w-]{1,160}`），带 local_ 前缀便于识别。 */
    private fun newStageId(): String =
        "local_stage_" + System.currentTimeMillis() + "_" + (1000..9999).random()

    private fun sha1Hex(s: String): String = runCatching {
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }.getOrDefault(s.hashCode().toString())

    /**
     * 本地下载元数据（DownloadStore 落盘的 meta.json）。
     * 用于纯本地上传时还原书名与章节标题。
     */
    internal data class LocalMeta(
        val name: String,
        val chapterTitles: Map<Int, String>,
        val tags: List<String> = emptyList(),
    ) {
        companion object {
            fun load(dir: File): LocalMeta? = runCatching {
                val f = File(dir, "meta.json")
                if (!f.isFile || f.length() <= 0L) return@runCatching null
                val o = JSONObject(f.readText())
                val titles = HashMap<Int, String>()
                o.optJSONObject("chapterTitles")?.let { t ->
                    val k = t.keys()
                    while (k.hasNext()) {
                        val key = k.next()
                        key.toIntOrNull()?.let { titles[it] = t.optString(key, "") }
                    }
                }
                val tags = ArrayList<String>()
                o.optJSONArray("tags")?.let { a ->
                    for (i in 0 until a.length()) {
                        val v = a.optString(i, "").trim()
                        if (v.isNotEmpty()) tags.add(v)
                    }
                }
                LocalMeta(
                    name = o.optString("name", ""),
                    chapterTitles = titles,
                    tags = tags,
                )
            }.getOrNull()
        }
    }
}