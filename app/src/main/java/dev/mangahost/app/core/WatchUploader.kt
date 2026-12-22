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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * 上传到手表（bandcomic `import_comic_*` 协议；**不改 bandcomic**）。
 *
 * ```
 * ① header  {type:import_comic_header, sessionId, name, mode, files 或 chapters,
 *            importChapterProtocol:1, operation, bookId, stageId, revision}
 *    ← import_header_ack {type,name,sessionId,session}
 * ② chunk   {type:import_comic_chunk, sessionId, name, file, index, total, data:base64}
 *    ← import_chunk_ack {type,name,file,index,sessionId}
 * ③ done    {type:import_comic_done, sessionId, name}
 *    ← import_comic_result {type,sessionId,name,success,savedPages,totalPages,failedFiles,indexSuccess,error}
 * ```
 *
 * ## 为什么要带 `importChapterProtocol`
 *
 * 手表端（bandcomic `src/components/dataBridge.js`）只有看到 `importChapterProtocol != null` 才走
 * `beginComicImport` 事务路径：
 * - 有 `stageId` 独立暂存目录，提交前不动书架；
 * - 提交时 `validateVersion` 逐页校验；
 * - 带同一个 `stageId` 重发 header → 直接复用该目录（**断点续传**）。
 *
 * 不带它就走旧 `updateComicsIndex` 路径：无事务、无校验、中断即丢。
 *
 * ## 为什么要限速（写盘背压）
 *
 * 手表端收到分片后 **立即回 ack，不等写盘**：`handleImportComicChunk` →
 * `consumeImportChunk` → 收齐一页就 `startImportWrite`（异步无背压，`inflightWrites` 只加不减）。
 * 本端若按 ack 全速发片，手表端的解码 + 文件写入队列会不断堆积，内存峰值叠加到整页
 * base64 字符串上，最终触发重启。所以每页之间插入 [PAGE_GAP_MS] 的节流间隔，让手表写盘追上。
 */
object WatchUploader {
    /** 上传分辨率：上传前按目标宽度缩放并重编码 JPEG（降低手表端解析/落盘压力、减少分片数）。 */
    enum class Resolution(val label: String, val widthPx: Int?) {
        ORIGINAL("原图", null),
        W1080("1080p", 1080),
        W720("720p", 720),
        W480("480p", 480),
    }

    var resolution: Resolution by mutableStateOf(Resolution.W720)

    private const val TAG = "Upload"
    private const val CHUNK_BYTES = 16 * 1024
    private const val ACK_TIMEOUT_MS = 5000L
    private const val CHUNK_ACK_TIMEOUT_MS = 1500L
    private const val CHUNK_MAX_ROUNDS = 4
    private const val HEADER_MAX_ROUNDS = 3

    /** 每页发完后的节流间隔：给手表端异步写盘（base64 解码 + 文件写入）留出时间。 */
    private const val PAGE_GAP_MS = 120L
    /**
     * 分片突发上限与停顿（2026-12-22 用户要求）：
     * 手表端 `handleImportComicChunk` 收到分片立刻回 ack，但 `startImportWrite` 是
     * 异步无背压（`inflightWrites` 只增不减），全速发片会堆积整页 base64 + 解码 +
     * 写盘队列 → 内存峰值触发重启。每发 4 片停 2s，让手表把写盘队列清掉。
     */
    private const val CHUNK_BURST = 4
    private const val CHUNK_BURST_GAP_MS = 2000L

    /** 手表端 `importChapterProtocol` 常量（bandcomic `comicImport.js`）。 */
    private const val CHAPTER_IMPORT_PROTOCOL = 1

    /** 断点续传状态持久化文件名（放在 filesDir 下）。 */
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
    )

    var snapshot: Snapshot by mutableStateOf(Snapshot())
        private set

    /** 上传日志（UI 显示；同时写 AppLog Category.POST）。 */
    var logs: List<String> by mutableStateOf(emptyList())
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val pending = ConcurrentHashMap<String, (JSONObject) -> Unit>()

    /** 在 App.onCreate 或页面进入时调用：挂上 [WatchSync.extraMessageHandler]。 */
    fun install() {
        WatchSync.extraMessageHandler = { obj -> dispatch(obj) }
    }

    private fun dispatch(obj: JSONObject): Boolean {
        val t = obj.optString("type", "")
        if (t != "import_header_ack" && t != "import_chunk_ack" && t != "import_comic_result") return false
        val key = when (t) {
            "import_header_ack" -> "ack-header:" + obj.optString("sessionId", obj.optString("session", ""))
            "import_chunk_ack" -> "ack-chunk:" + obj.optString("sessionId", obj.optString("session", "")) + ":" + obj.optString("file", "") + ":" + obj.optInt("index", -1)
            else -> "result:" + obj.optString("sessionId", obj.optString("session", ""))
        }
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

    /** 取消：停止发片（**保留断点**，下次可续传）。 */
    fun cancel() {
        job?.cancel()
        job = null
        pending.clear()
        snapshot = snapshot.copy(running = false)
        addLog("已取消上传（断点已保留，可续传）")
    }

    /** 清空断点（放弃续传）。 */
    fun clearCheckpoint(ctx: Context) {
        runCatching { File(ctx.filesDir, CHECKPOINT_FILE).delete() }
    }

    /** 是否有可续传的断点。 */
    fun hasCheckpoint(ctx: Context): Boolean = runCatching {
        File(ctx.filesDir, CHECKPOINT_FILE).let { it.isFile && it.length() > 0L }
    }.getOrDefault(false)

    /**
     * 开始上传（纯本地，2026-12-22 用户要求）。
     *
     * 手机已下载的漫画直接传，**不需要任何源**：名称/封面/章节/页数全部从
     * [DownloadStore] 的本地文件（meta.json + chapters/<n>/xxx.jpg）读，不再
     * 调 `MangaRepository.detail/chapterImages`，也不依赖 HostOrchestrator。
     *
     * @param uploadSource 是否先下发源配置（WatchSync.sendSelectedSources，可选）
     */
    fun start(
        ctx: Context,
        comicIds: List<String>,
        uploadSource: Boolean = false,
        sourceKeyHint: String? = null,
    ) {
        if (snapshot.running) return
        install()
        job = scope.launch {
            snapshot = Snapshot(running = true, totalBooks = comicIds.size)
            logs = emptyList()
            addLog("开始上传 ${comicIds.size} 本（本地已下载）")
            if (uploadSource) {
                addLog("先下发源配置到手表…")
                runCatching { WatchSync.sendSelectedSources() }
            }
            var doneBooks = 0
            for (cid in comicIds) {
                if (!snapshot.running) break
                val ok = runCatching { uploadLocal(ctx, cid, sourceKeyHint) }.getOrElse { t ->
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

    private fun addLog(msg: String) {
        logs = logs + msg
        AppLog.i(TAG, msg, AppLog.Category.POST)
    }

    /**
     * 纯本地上传（不依赖源）：从 [DownloadStore] 读本地已下载的漫画。
     *
     * 目录约定（见 DownloadStore）：filesDir/comics/<sourceKey>/<comicId>/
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
        // 本地章节：chapters/<n>/ 目录（数字目录名）
        val chapterNums = dir.listFiles()
            ?.filter { it.isDirectory && it.name.toIntOrNull() != null }
            ?.map { it.name.toInt() }
            ?.sorted()
            ?: emptyList()
        val chapDirs = File(dir, "chapters").listFiles()
            ?.filter { it.isDirectory && it.name.toIntOrNull() != null }
            ?.map { it.name.toInt() }
            ?.sorted()
            ?: chapterNums
        if (chapDirs.isEmpty()) { addLog("本地没有可上传的章节：$name"); return false }
        val sessionId = "mh_" + System.currentTimeMillis() + "_" + (0..9999).random()
        val isMulti = chapDirs.size > 1
        val titleMap = meta?.chapterTitles ?: emptyMap()
        return if (isMulti) uploadLocalMulti(ctx, sourceKey, comicId, name, chapDirs, titleMap, sessionId)
        else uploadLocalSingle(ctx, sourceKey, comicId, name, chapDirs.first(), titleMap, sessionId)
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
        ctx: Context, sourceKey: String, comicId: String, name: String, chapter: Int,
        titleMap: Map<Int, String>, sessionId: String,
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
            // 未清洗的标题含 \ / : * ? " < > | 会报「章节目录或页文件清单无效」→ 索引更新失败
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
    private suspend fun doUploadFiles(
        ctx: Context, sourceKey: String, comicId: String, name: String,
        allFiles: List<Pair<String, File>>, sessionId: String, header: JSONObject,
    ): Boolean {
        val bookId = bookIdOf(sourceKey, comicId)
        val total = allFiles.size

        // ── 断点：读已有 checkpoint，同 bookId + 同分辨率才复用 ──
        val cp = Checkpoint.load(ctx)
        val resumable = cp != null && cp.bookId == bookId && cp.revision == resolution.name
        val stageId = if (resumable) cp!!.stageId else newStageId()
        val doneSet: MutableSet<String> = if (resumable) cp!!.done.toMutableSet() else mutableSetOf()
        if (resumable) {
            addLog("续传：已传 ${doneSet.size}/$total 页（stage=${stageId.take(24)}…）")
            snapshot = snapshot.copy(resumedPages = doneSet.size)
        }

        // ── header 补事务字段（手表端 importChapterProtocol 分支） ──
        header.put("importChapterProtocol", CHAPTER_IMPORT_PROTOCOL)
        header.put("operation", "replace_book")
        header.put("bookId", bookId)
        header.put("stageId", stageId)
        header.put("revision", resolution.name)

        // ① header + ack
        if (!sendHeaderWithAck(sessionId, header)) {
            addLog("header 无 ack（$name）")
            return false
        }

        // ② 分片（逐页，页间节流给手表写盘）
        var donePages = doneSet.size
        var localHits = 0
        var skipped = 0
        snapshot = snapshot.copy(donePages = donePages, totalPages = total)

        for ((index, item) in allFiles.withIndex()) {
            if (!snapshot.running) return false
            val (fileKey, localFile) = item
            // 断点：该页已完整发过（上次会话已 ack）→ 跳过，不重传
            if (fileKey in doneSet) { skipped++; continue }

            // 纯本地：只读已下载文件，不访问网络/源
            var bytes = localFile.takeIf { it.isFile && it.length() > 0L }?.let { f ->
                runCatching { f.readBytes() }.getOrNull()
            }
            if (bytes == null) { addLog("本地文件读取失败：$fileKey"); continue }
            localHits++

            // 上传前按选择的分辨率缩放并重编码（降低手表端解析峰值）
            val shrunk = shrinkToWidth(bytes, resolution.widthPx)
            if (shrunk != null) bytes = shrunk
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            val totalChunks = (b64.length + CHUNK_BYTES - 1) / CHUNK_BYTES
            var ok = true
            for (idx in 0 until totalChunks) {
                val part = b64.substring(idx * CHUNK_BYTES, minOf(b64.length, (idx + 1) * CHUNK_BYTES))
                val msg = JSONObject().apply {
                    put("type", "import_comic_chunk")
                    put("sessionId", sessionId)
                    put("name", name)
                    put("file", fileKey)
                    put("index", idx)
                    put("total", totalChunks)
                    put("data", part)
                }
                if (!sendChunkWithAck(sessionId, fileKey, idx, msg)) {
                    ok = false
                    addLog("分片无 ack：$fileKey#$idx")
                    break
                }
                // 每 4 片停 2s：手表端写盘无背压，给队列清空的时间（用户要求）
                if ((idx + 1) % CHUNK_BURST == 0 && idx + 1 < totalChunks) {
                    delay(CHUNK_BURST_GAP_MS)
                }
            }
            if (ok) {
                donePages++
                doneSet.add(fileKey)
                snapshot = snapshot.copy(donePages = donePages, totalPages = total)
                // 每页写一次断点（中断后最多重传当前这一页）
                Checkpoint.save(ctx, Checkpoint(bookId, stageId, resolution.name, doneSet.toList()))
                // 写盘背压：让手表端异步写入追上来
                delay(PAGE_GAP_MS)
            } else {
                // 本页失败：保留断点（已 done 的页都在），后续可续传
                Checkpoint.save(ctx, Checkpoint(bookId, stageId, resolution.name, doneSet.toList()))
                break
            }
        }
        addLog("来源：本地 $localHits 页 · 分辨率 ${resolution.label}")
        if (skipped > 0) addLog("续传跳过已传 $skipped 页")

        // ③ done + result
        val done = JSONObject().apply {
            put("type", "import_comic_done")
            put("sessionId", sessionId)
            put("name", name)
        }
        val result = sendWait("result:$sessionId", done, ACK_TIMEOUT_MS * 4)
        if (result == null) {
            addLog("done 无 result（$name）")
            Checkpoint.save(ctx, Checkpoint(bookId, stageId, resolution.name, doneSet.toList()))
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
            // 失败保留断点：下次可续传补齐
            Checkpoint.save(ctx, Checkpoint(bookId, stageId, resolution.name, doneSet.toList()))
        }
        return success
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

    /** 发消息 + 等指定 key 的回执（超时返回 null）。 */
    private suspend fun sendWait(key: String, msg: JSONObject, timeoutMs: Long): JSONObject? =
        suspendCancellableCoroutine { cont ->
            var done = false
            pending[key] = { obj ->
                if (!done) { done = true; cont.resume(obj) }
            }
            WatchSync.selfSendRaw(msg.toString())
            // 超时清理
            scope.launch {
                delay(timeoutMs)
                if (!done) {
                    done = true
                    pending.remove(key)
                    if (cont.isActive) cont.resume(null)
                }
            }
        }

    private fun fetchBytes(url: String): ByteArray? {
        return runCatching {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 10000; c.readTimeout = 30000
            c.setRequestProperty("Accept-Encoding", "identity")
            c.setRequestProperty("User-Agent", "Mozilla/5.0 mangahost")
            try { if (c.responseCode == 200) c.inputStream.use { it.readBytes() } else null } finally { runCatching { c.disconnect() } }
        }.getOrNull()
    }

    /** 上传前按目标宽度等比缩放并重编码 JPEG（85）；不需要或失败返回 null（用原字节）。 */
    private fun shrinkToWidth(bytes: ByteArray, targetW: Int?): ByteArray? {
        if (targetW == null) return null
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            val w = opts.outWidth
            val h = opts.outHeight
            if (w <= 0 || h <= 0 || w <= targetW) return@runCatching null
            val scale = targetW.toFloat() / w
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: return@runCatching null
            val scaled = Bitmap.createScaledBitmap(
                bmp, targetW, (h * scale).toInt().coerceAtLeast(1), true,
            )
            val bos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, bos)
            if (scaled !== bmp) scaled.recycle()
            bmp.recycle()
            bos.toByteArray().takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    // ── 断点 / 身份 ─────────────────────────────────────────────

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

    /** 断点记录：一本书一个 stageId + 已完整发送的 fileKey 集合。 */
    private data class Checkpoint(
        val bookId: String,
        val stageId: String,
        val revision: String,
        val done: List<String>,
    ) {
        companion object {
            fun load(ctx: Context): Checkpoint? = runCatching {
                val f = File(ctx.filesDir, CHECKPOINT_FILE)
                if (!f.isFile || f.length() <= 0L) return@runCatching null
                val o = JSONObject(f.readText())
                val arr = o.optJSONArray("done") ?: JSONArray()
                val done = ArrayList<String>(arr.length())
                for (i in 0 until arr.length()) arr.optString(i, "").takeIf { it.isNotEmpty() }?.let { done.add(it) }
                val bookId = o.optString("bookId", "")
                val stageId = o.optString("stageId", "")
                if (bookId.isEmpty() || stageId.isEmpty()) null
                else Checkpoint(bookId, stageId, o.optString("revision", ""), done)
            }.getOrNull()

            fun save(ctx: Context, cp: Checkpoint) = runCatching {
                val o = JSONObject().apply {
                    put("bookId", cp.bookId)
                    put("stageId", cp.stageId)
                    put("revision", cp.revision)
                    put("done", JSONArray(cp.done))
                    put("savedAt", System.currentTimeMillis())
                }
                File(ctx.filesDir, CHECKPOINT_FILE).writeText(o.toString())
            }
        }
    }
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
