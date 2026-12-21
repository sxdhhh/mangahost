package dev.mangahost.app.core

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃记录存储：
 *
 * ```
 * filesDir/crash/
 *   last_crash.txt          ← 最新一次崩溃（崩溃守卫页读它）
 *   crash_<时间戳>.txt      ← 历史（保留最近 3 次）
 * ```
 */
object CrashStore {
    private const val TAG = "Crash"
    private const val LAST = "last_crash.txt"
    private const val MAX_KEEP = 3

    fun crashDir(ctx: Context): File = File(ctx.filesDir, "crash").apply { mkdirs() }

    fun lastCrashFile(ctx: Context): File = File(crashDir(ctx), LAST)

    /** 是否有上次崩溃记录（崩溃守卫页读）。 */
    fun hasLastCrash(ctx: Context): Boolean = lastCrashFile(ctx).isFile && lastCrashFile(ctx).length() > 0L

    /** 清除 last_crash（崩溃页「清空并退出」）。 */
    fun clearLast(ctx: Context) {
        runCatching { lastCrashFile(ctx).delete() }
    }

    /**
     * 保存一次崩溃：堆栈 + 时间 + 设备 + AppLog 尾部。
     * 写入 last_crash.txt，并归档一份 crash_<ts>.txt（最多保留 [MAX_KEEP] 份）。
     */
    fun save(ctx: Context, thread: Thread, err: Throwable): File? = runCatching {
        val ts = System.currentTimeMillis()
        val text = buildText(thread, err, ts)
        val dir = crashDir(ctx)
        val last = File(dir, LAST)
        last.writeText(text)
        val archived = File(dir, "crash_$ts.txt")
        archived.writeText(text)
        trimOld(ctx)
        AppLog.i(TAG, "已保存崩溃：${archived.absolutePath}（${err.javaClass.simpleName}）")
        last
    }.getOrNull()

    /** 读最后崩溃文本（崩溃页用）。 */
    fun readLast(ctx: Context): String = runCatching {
        val f = lastCrashFile(ctx)
        if (f.isFile) f.readText() else ""
    }.getOrDefault("")

    /** 归档只留最近 [MAX_KEEP] 份。 */
    private fun trimOld(ctx: Context) {
        val files = crashDir(ctx).listFiles { f -> f.isFile && f.name.startsWith("crash_") && f.name.endsWith(".txt") }
            ?.sortedByDescending { it.lastModified() } ?: return
        files.drop(MAX_KEEP).forEach { runCatching { it.delete() } }
    }

    /** 写一条假崩溃（调试页用，验证崩溃守卫页链路）。 */
    fun writeFake(ctx: Context): File? = runCatching {
        val ts = System.currentTimeMillis()
        val text = """
            === MangaHost crash (调试生成的假崩溃) ===
            time: ${fmt(ts)}
            device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT})
            abi: ${Build.SUPPORTED_ABIS.joinToString(",")}
            exception: java.lang.RuntimeException: debug fake crash
            thread: main
            stack:
            at dev.mangahost.app.ui.DebugPage.fakeCrash(DebugPage.kt:1)
            at dev.mangahost.app.MainActivity.onCreate(MainActivity.kt:1)
            ---
            AppLog tail:
            （调试页生成的假崩溃，无 AppLog 尾部）
        """.trimIndent()
        val dir = crashDir(ctx)
        val last = File(dir, LAST)
        last.writeText(text)
        File(dir, "crash_$ts.txt").writeText(text)
        trimOld(ctx)
        last
    }.getOrNull()

    /**
     * 导出文本到系统下载目录（API 29+ 用 MediaStore；更低版本回退到 crash/export 目录）。
     * @return 目标路径/显示名；失败 null
     */
    fun exportToDownloads(ctx: Context, text: String, name: String): String? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@runCatching null
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            "下载/$name"
        } else {
            val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir, "crash")
            dir.mkdirs()
            val f = File(dir, name)
            f.writeText(text)
            f.absolutePath
        }
    }.onFailure { AppLog.w(TAG, "导出失败：${it.message}") }.getOrNull()

    private fun buildText(thread: Thread, err: Throwable, ts: Long): String {
        val stack = err.stackTraceToString()
        val logs = AppLog.snapshot().takeLast(80).joinToString("\n") { it.line }
        return buildString {
            append("=== MangaHost crash ===\n")
            append("time: ").append(fmt(ts)).append('\n')
            append("device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" (Android ").append(Build.VERSION.RELEASE).append(" / API ").append(Build.VERSION.SDK_INT).append(")\n")
            append("abi: ").append(Build.SUPPORTED_ABIS.joinToString(",")).append('\n')
            append("exception: ").append(err.javaClass.name).append(": ").append(err.message).append('\n')
            append("thread: ").append(thread.name).append('\n')
            append("stack:\n").append(stack).append('\n')
            append("---\n")
            append("AppLog tail:\n")
            append(logs).append('\n')
        }
    }

    private fun fmt(ts: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ts))
}
