package dev.mangahost.app.core

object LogAnalyzer {

    data class Finding(
        val title: String,
        val count: Int,
        val samples: List<String>,
        val advice: String,
    )

    data class Report(
        val total: Int,
        val errors: Int,
        val warns: Int,
        val infos: Int,
        val debugs: Int,
        val tagCounts: List<Pair<String, Int>>,
        val findings: List<Finding>,
        val errorSamples: List<String>,
        val warnSamples: List<String>,
        val advice: List<String>,
    )

    private data class Rule(val title: String, val keywords: List<String>, val advice: String)

    private val RULES = listOf(
        Rule(
            "上游 502 / 5xx",
            listOf("HTTP 502", "HTTP 500", "HTTP 503", "Bad Gateway", "上游请求或解析失败"),
            "源上游不可达：优先切到其它源；只有 JMComic 挂多半是它内置的域名表过期。",
        ),
        Rule(
            "网络超时",
            listOf("timeout", "Timeout", "timed out", "ETIMEDOUT", "超时", "SocketTimeout"),
            "把超时调大，并确认系统代理 / mihomo 已开。",
        ),
        Rule(
            "连接被拒 / 域名解析失败",
            listOf("Connection refused", "ECONNREFUSED", "UnknownHost", "ENOTFOUND", "EAI_AGAIN"),
            "本地源服务没起来或 DNS 失败：回主页重新启动源。",
        ),
        Rule(
            "镜像 / 限流",
            listOf("镜像", "mirror", "ghproxy", "gh-proxy", "429", "限流"),
            "镜像节点挂了或限流：源码有多节点回退，全挂会退回直连。",
        ),
        Rule(
            "隧道 / Cloudflare",
            listOf("Tunnel", "隧道", "Cloudflare", "cloudflared"),
            "隧道申请失败会退避重试；已有隧道会复用。",
        ),
        Rule(
            "源配置读取失败",
            listOf("/config", "读取源配置", "解析 /config"),
            "源刚启动还没就绪，稍后重试；持续失败就换源。",
        ),
        Rule(
            "运行时异常",
            listOf("NodeRuntime", "PythonRuntime", "内置 python", "EADDRINUSE", "Traceback", "ImportError"),
            "看对应日志原文，必要时删 filesDir/repos/<id> 重拉再启动。",
        ),
        Rule(
            "下载 / 上传失败",
            listOf("下载失败", "上传失败", "Upload", "Download", "413"),
            "检查图源可达性、磁盘空间、目标设备是否在线。",
        ),
        Rule(
            "崩溃 / 异常栈",
            listOf("Exception", "FATAL", "ANR", "崩溃", "CrashGuard", "OutOfMemory"),
            "打开崩溃守卫页看完整栈。",
        ),
    )

    private const val MAX_SAMPLES = 3
    private const val MAX_ERROR_SAMPLES = 12
    private const val MAX_WARN_SAMPLES = 12
    private const val TOP_TAGS = 8

    fun analyze(entries: List<AppLog.Entry>): Report {
        val errors = entries.count { it.level.startsWith("E") || it.level.startsWith("F") }
        val warns = entries.count { it.level.startsWith("W") }
        val infos = entries.count { it.level.startsWith("I") }
        val debugs = entries.count { it.level.startsWith("D") }

        val tagCounts = entries.groupingBy { it.tag }.eachCount().toList()
            .sortedByDescending { it.second }.take(TOP_TAGS)

        val findings = RULES.mapNotNull { rule ->
            val matched = entries.filter { e ->
                rule.keywords.any { e.message.contains(it) || e.tag.contains(it) }
            }
            if (matched.isEmpty()) null
            else Finding(rule.title, matched.size, matched.take(MAX_SAMPLES).map { it.line.take(200) }, rule.advice)
        }.sortedByDescending { it.count }

        val errorSamples = entries.filter { it.level.startsWith("E") || it.level.startsWith("F") }
            .takeLast(MAX_ERROR_SAMPLES).map { it.line.take(240) }
        val warnSamples = entries.filter { it.level.startsWith("W") }
            .takeLast(MAX_WARN_SAMPLES).map { it.line.take(240) }

        val advice = ArrayList<String>()
        if (entries.isEmpty()) advice.add("暂时没有日志。")
        if (errors > 0) advice.add("有 $errors 条 ERROR：先看下面的错误样本，第一条通常就是根因。")
        if (warns > 0) advice.add("有 $warns 条 WARN：多为重试 / 降级。")
        findings.take(3).forEach { advice.add("最集中的症状：「${it.title}」×${it.count} → ${it.advice}") }
        if (findings.isEmpty() && errors == 0) advice.add("没发现明显异常。")

        return Report(entries.size, errors, warns, infos, debugs, tagCounts, findings, errorSamples, warnSamples, advice)
    }

    fun render(entries: List<AppLog.Entry>, report: Report = analyze(entries)): String {
        val sb = StringBuilder(4096)
        sb.appendLine("===== MangaHost 日志分析报告 =====")
        sb.appendLine("时间：" + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date()))
        sb.appendLine("总数 ${report.total} | E ${report.errors} | W ${report.warns} | I ${report.infos} | D ${report.debugs}")
        sb.appendLine()
        sb.appendLine("---- 结论 ----")
        report.advice.forEach { sb.appendLine("· $it") }
        if (report.findings.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("---- 症状归类 ----")
            report.findings.forEach { f ->
                sb.appendLine("[${f.count}] ${f.title}")
                f.samples.forEach { sb.appendLine("    $it") }
            }
        }
        if (report.tagCounts.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("---- 高频 tag ----")
            report.tagCounts.forEach { (tag, n) -> sb.appendLine("  $tag  ×$n") }
        }
        if (report.errorSamples.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("---- 错误样本 ----")
            report.errorSamples.forEach { sb.appendLine("  $it") }
        }
        if (report.warnSamples.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("---- 警告样本 ----")
            report.warnSamples.forEach { sb.appendLine("  $it") }
        }
        return sb.toString()
    }

    /** 导出纯文本（保存成 .log）。 */
    fun exportText(entries: List<AppLog.Entry>): String {
        val sb = StringBuilder(8192)
        entries.forEach { sb.appendLine(it.line) }
        sb.appendLine()
        sb.append(render(entries))
        return sb.toString()
    }
}
