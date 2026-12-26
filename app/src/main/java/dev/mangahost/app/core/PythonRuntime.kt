package dev.mangahost.app.core

import android.content.Context
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * 内置 Python 运行时 —— 运行 bandcomic 的 7 个 Python 仓库（Flask 服务）。
 *
 * 来源：Termux aarch64 包（python 3.14.10 + 依赖链，离线下载进 APK）。
 *
 * 布局：
 *  - jniLibs：python 二进制（改名 libpython3.14bin.so）+ 全部依赖 .so
 *      （Termux 的 lib 有 SONAME 带版本号，改为 libxxxNV.so 并 patchelf 对齐）
 *  - assets/pyroot.zip：stdlib（lib/python3.14）+ share（证书）
 *      + site-packages（Pillow 等）
 *  - 运行时解压到 filesDir/pyroot/
 *
 * 启动方式与 [NodeRuntime] 同源：
 *  直接 exec nativeLibraryDir 里的二进制（W^X 下只有那里可执行）
 *  - PYTHONHOME 指向解压的 stdlib 根
 *  - LD_LIBRARY_PATH = nativeLibraryDir : /system/lib64
 *  - 入口：仓库的 index.py（Flask `app.run`）
 */
object PythonRuntime {
    private const val TAG = "PythonRuntime"
    const val DEFAULT_PORT = 8890

    @Volatile
    var port: Int = DEFAULT_PORT
        private set

    @Volatile
    private var process: Process? = null

    @Volatile
    var workDir: File? = null
        private set

    val isRunning: Boolean
        get() = process?.let { runCatching { it.isAlive }.getOrDefault(false) } ?: false

    /** stdlib 解压目录（filesDir/pyroot）。 */
    fun rootDir(ctx: Context): File = File(ctx.filesDir, "pyroot")

    /** 版本戳文件：APK 升级（lastUpdateTime/versionCode 变化）时重解压。 */
    private const val VER_FILE = ".pyroot_ver"

    private fun appStamp(ctx: Context): String = runCatching {
        @Suppress("DEPRECATION")
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        "${pi.versionCode}_${pi.lastUpdateTime}"
    }.getOrDefault("0")

    /**
     * 解压 assets/pyroot.zip → filesDir/pyroot。
     *
     * ★ 2026-12-19 修：原来只判断 `os.py` 存在就返回 → 装了新 APK（pyroot.zip 内容
     *   变了，比如 jmcomic 2.7.16 → 2.6.18）仍然用旧解压目录，设备上继续跑旧包。
     *   现在用「APK 安装时间戳」做版本戳，不一致就重解压。
     */
    fun ensureRoot(ctx: Context): File? {
        val dest = rootDir(ctx)
        val stamp = appStamp(ctx)
        val verFile = File(dest, VER_FILE)
        if (File(dest, "lib/python3.14/os.py").exists() &&
            verFile.exists() && verFile.readText() == stamp
        ) {
            return dest
        }
        AppLog.i(TAG, "pyroot 版本戳不一致（旧=${runCatching { verFile.readText() }.getOrNull() ?: "无"} 新=$stamp）→ 重新解压")
        return runCatching {
            if (dest.exists()) dest.deleteRecursively()
            dest.mkdirs()
            ctx.assets.open("pyroot.zip").use { ain ->
                ZipInputStream(ain).use { zin ->
                    var e = zin.nextEntry
                    val root = dest.canonicalPath
                    while (e != null) {
                        val out = File(dest, e.name)
                        if (out.canonicalPath.startsWith(root)) {
                            if (e.isDirectory) out.mkdirs()
                            else {
                                out.parentFile?.mkdirs()
                                out.outputStream().use { zin.copyTo(it) }
                            }
                        }
                        e = zin.nextEntry
                    }
                }
            }
            verFile.writeText(stamp)
            AppLog.i(TAG, "Python stdlib 已解压：${dest.absolutePath}（stamp=$stamp）")
            dest
        }.getOrElse {
            AppLog.e(TAG, "Python stdlib 解压失败：${it.message}", it)
            null
        }
    }

    private fun nativeLibDir(ctx: Context): String = ctx.applicationInfo.nativeLibraryDir

    private fun pyExe(ctx: Context): File = File(nativeLibDir(ctx), "libpython3.14bin.so")

    private fun pickFreePort(): Int {
        var p = DEFAULT_PORT
        while (p < DEFAULT_PORT + 40) {
            val ok = runCatching {
                java.net.ServerSocket().use { s ->
                    s.bind(java.net.InetSocketAddress("127.0.0.1", p)); true
                }
            }.getOrDefault(false)
            if (ok) return p
            p++
        }
        return DEFAULT_PORT
    }

    /**
     * 启动 Python 服务。
     * @param repoDir 仓库目录（含 index.py）
     * @param entry   python 入口文件（相对 repoDir）
     */
    fun start(ctx: Context, repoDir: File, entry: String = "index.py",
              env: Map<String, String> = emptyMap()): Boolean {
        if (isRunning) return true
        val root = ensureRoot(ctx) ?: return false
        val exe = pyExe(ctx)
        if (!exe.exists()) {
            AppLog.e(TAG, "找不到 python 可执行文件：${exe.absolutePath}")
            return false
        }
        val entryFile = File(repoDir, entry)
        if (!entryFile.exists()) {
            AppLog.e(TAG, "找不到入口：${entryFile.absolutePath}")
            return false
        }
        val chosen = pickFreePort()
        port = chosen
        workDir = repoDir
        // 入口模块名：bandcomic 的 8 个源都是 cloud-functions/backend.py；
        // 但存在「聚合源」这种入口为 cloud-functions/aggregator.py 的仓库
        // （日志：ModuleNotFoundError: No module named 'backend'）。
        // 按仓库实际内容解析，不再写死 backend。
        val appModule = resolveAppModule(repoDir, entry)
        AppLog.i(TAG, "入口模块：$appModule（entry=$entry）")

        // bootstrap：把仓库目录与 cloud-functions 加进 sys.path，导入 backend.app，
        // 再显式 app.run(host=127.0.0.1, port=$PORT)。
        // （仓库的 app.run 只写在 `if __name__ == "__main__"` 里，被 import 时不执行）
        val bootstrap = buildString {
            // 图片站（JM 图床）无 UA 会 403：给 requests 的 Session 补默认 UA，源里的裸请求也带。
            append("import requests as _rq\n")
            append("_o = _rq.sessions.Session.request\n")
            append("def _rq_req(self, method, url, **kw):\n")
            append("    h = dict(kw.get('headers') or {})\n")
            append("    h.setdefault('User-Agent', 'Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36')\n")
            append("    kw['headers'] = h\n")
            append("    return _o(self, method, url, **kw)\n")
            append("_rq.sessions.Session.request = _rq_req\n")
            append("import os, sys; ")
            append("d = os.environ['REPO_DIR']; ")
            append("sys.path.insert(0, d); ")
            append("sys.path.insert(0, os.path.join(d, 'cloud-functions')); ")
            append("os.chdir(d); ")
            append("from $appModule import app; ")
            // 聚合源把「启动子源」放在 boot()：被 import 时不执行（只有 __main__ 里跑）。
            // 这里统一在后台线程调用一次，普通源没有 boot 就跳过。
            append("import threading as _th; ")
            append("_m = __import__('$appModule'); ")
            append("hasattr(_m, 'boot') and _th.Thread(target=_m.boot, daemon=True).start(); ")
            // 绑 0.0.0.0：直连（preferBridge=false）时手表要访问「手机 LAN 地址:端口」，
            // 只绑 127.0.0.1 会 Connection refused。本机回调走 127.0.0.1 仍可达。
            append("app.run(host='0.0.0.0', port=int(os.environ['PORT']), ")
            append("threaded=True, use_reloader=False)")
        }

        return runCatching {
            val pb = ProcessBuilder(exe.absolutePath, "-c", bootstrap)
            pb.directory(repoDir)
            pb.environment().apply {
                put("LD_LIBRARY_PATH", nativeLibDir(ctx) + ":/system/lib64")
                put("PYTHONHOME", root.absolutePath)
                put("PYTHONPATH", root.absolutePath + "/lib/python3.14:" +
                        root.absolutePath + "/lib/python3.14/site-packages")
                put("PATH", nativeLibDir(ctx) + ":/system/bin")
                put("TMPDIR", File(ctx.cacheDir, "tmp").apply { mkdirs() }.absolutePath)
                put("PORT", chosen.toString())
                put("REPO_DIR", repoDir.absolutePath)
                put("PYTHONDONTWRITEBYTECODE", "1")
                put("PYTHONUNBUFFERED", "1")
                put("IMAGE_GLOBAL_CONCURRENCY", "6")
                put("IMAGE_CONCURRENCY", "3")
                // Android 上 locale 只有 C/UTF-8
                put("LANG", "en_US.UTF-8")
                for ((k, v) in env) put(k, v)
            }
            pb.redirectErrorStream(true)
            val p = pb.start()
            process = p
            Thread {
                runCatching {
                    p.inputStream.bufferedReader().forEachLine { line ->
                        Log.i(TAG, line)
                        AppLog.i(TAG, line)
                    }
                }
            }.apply { isDaemon = true; name = "py-stdout" }.start()
            Thread {
                runCatching {
                    val code = p.waitFor()
                    AppLog.w(TAG, "内置 python 已退出：exitCode=$code")
                }
            }.apply { isDaemon = true; name = "py-wait" }.start()
            AppLog.i(TAG, "内置 python 已启动：port=$chosen dir=${repoDir.absolutePath}")
            true
        }.getOrElse {
            AppLog.e(TAG, "启动内置 python 失败：${it.message}", it)
            false
        }
    }

    fun stop() {
        val p = process ?: return
        process = null
        runCatching {
            p.destroy()
            if (!waitFor(p, 3, TimeUnit.SECONDS)) p.destroyForcibly()
        }
        AppLog.i(TAG, "内置 python 已停止")
    }

    /**
     * 等就绪。
     *
     * `strictConfig = true`（聚合源路径）：探 `/config` 并要求 **200**。
     * 因为聚合器有「启动门」—— 子源还没起完时 /config 返回 503 / 或挂着等，
     * 只有真拿到配置才算就绪（以前看 `/` 的 404 就当就绪，于是拿到空配置，
     * 界面直接显示「还没有运行中的漫画源」且不再重试）。
     *
     * `strictConfig = false`（单源）：探 `/`，**200..499 都算就绪** ——
     * 这些 Flask 源没有 `/` 路由，探 `/` 会 404，旧逻辑会等满 40s 超时。
     */
    fun awaitReady(
        timeoutMs: Long = 40_000,
        probePath: String = "/",
        strictConfig: Boolean = false,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last = -1
        while (System.currentTimeMillis() < deadline) {
            if (!isRunning) {
                AppLog.e(TAG, "等待就绪期间 python 进程已退出")
                return false
            }
            last = probe(probePath)
            if (strictConfig) {
                if (last == 200) return true
            } else {
                // 只要拿到 HTTP 响应（含 404/405）就算端口已 listen。
                if (last in 200..499) return true
            }
            runCatching { Thread.sleep(500) }
        }
        AppLog.e(TAG, "等待就绪超时（${timeoutMs}ms），最后返回=$last")
        return false
    }

    private fun probe(path: String): Int = runCatching {
        val conn = (URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection).apply {
            connectTimeout = 1500
            readTimeout = 2500
            requestMethod = "GET"
        }
        try { conn.responseCode } finally { conn.disconnect() }
    }.getOrDefault(-1)

    /**
     * 解析仓库的 Flask app 模块名（放在 cloud-functions/ 下的 .py）。
     *
     * 顺序：
     *  1. `cloud-functions/backend.py` 存在 → backend（bandcomic 全部源的约定）
     *  2. 入口同名的模块（如入口是 `cloud-functions/aggregator.py` → aggregator）
     *  3. 从 index.py 里解析 `from X import app`
     *  4. 兜底 backend
     */
    private fun resolveAppModule(repoDir: File, entry: String): String {
        if (File(repoDir, "cloud-functions/backend.py").isFile) return "backend"
        val stem = entry.substringAfterLast('/').removeSuffix(".py")
        if (stem.isNotEmpty() && stem != "index" && File(repoDir, "cloud-functions/$stem.py").isFile) {
            return stem
        }
        val idx = File(repoDir, "index.py")
        if (idx.isFile) {
            val found = runCatching {
                Regex("from\\s+([A-Za-z_][A-Za-z0-9_]*)\\s+import\\s+app").find(idx.readText())
                    ?.groupValues?.getOrNull(1)
            }.getOrNull()
            if (!found.isNullOrEmpty() && File(repoDir, "cloud-functions/$found.py").isFile) return found
        }
        // 入口本身就是 cloud-functions/xxx.py 且没有 index.py 的情况
        if (stem.isNotEmpty() && File(repoDir, "cloud-functions/$stem.py").isFile) return stem
        return "backend"
    }

    private fun waitFor(p: Process, t: Long, unit: TimeUnit): Boolean =
        runCatching { p.waitFor(t, unit) }.getOrDefault(false)
}