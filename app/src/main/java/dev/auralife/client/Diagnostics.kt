package dev.auralife.client

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import dev.auralife.client.data.Prefs
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 应用内自生成错误报告：
 * - 崩溃：未捕获异常写 crash-<时间>.txt
 * - 主线程卡顿（ANR 前兆）：看门狗线程每轮睡 3 秒、向主线程投一次探针、再等 2 秒；
 *   探针未被执行就把主线程最近处理的消息与全部线程栈写 stuck-<时间>.txt
 *
 * 报告目录优先用 Android/data/<包名>/files/reports（文件管理器/adb 可直接取出），
 * 取不到外部目录时退到内部 files/reports。
 */
object Diagnostics {
    private const val PROBE_INTERVAL_MS = 3_000L
    private const val PROBE_WAIT_MS = 2_000L
    private const val THROTTLE_MS = 15_000L

    @Volatile private var installed = false
    @Volatile private var lastDumpAt = 0L
    private val recent = ArrayDeque<String>()
    private val recentLock = Any()

    fun reportDir(ctx: Context): File {
        val base = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        return File(base, "reports").apply { mkdirs() }
    }

    fun latest(ctx: Context): File? =
        reportDir(ctx).listFiles()?.filter { it.isFile }?.maxByOrNull { it.lastModified() }

    fun install(app: Application) {
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                writeFile(
                    app,
                    "crash",
                    buildString {
                        appendHeader(app, "崩溃", this)
                        append("\n线程：").append(thread.name).append("\n\n")
                        append(describe(error))
                    },
                )
            }
            previous?.uncaughtException(thread, error)
        }
        // 主线程消息日志只留最近 40 行，报告里能看出卡在哪条消息上
        runCatching {
            Looper.getMainLooper().setMessageLogging { line ->
                synchronized(recentLock) {
                    recent.addLast(line.trim())
                    while (recent.size > 40) recent.removeFirst()
                }
            }
        }
        startWatchdog(app)
    }

    private fun startWatchdog(app: Application) {
        Thread({
            val main = Handler(Looper.getMainLooper())
            while (true) {
                try {
                    Thread.sleep(PROBE_INTERVAL_MS)
                } catch (_: InterruptedException) {
                    break
                }
                val acked = AtomicBoolean(false)
                // 探针必须真正排到主线程消息队列里执行
                main.post { acked.set(true) }
                try {
                    Thread.sleep(PROBE_WAIT_MS)
                } catch (_: InterruptedException) {
                    break
                }
                if (acked.get()) continue
                val now = System.currentTimeMillis()
                if (now - lastDumpAt < THROTTLE_MS) continue
                lastDumpAt = now
                runCatching {
                    writeFile(
                        app,
                        "stuck",
                        buildString {
                            appendHeader(app, "主线程卡顿", this)
                            append("\n主线程超过 ${PROBE_INTERVAL_MS + PROBE_WAIT_MS}ms 没有处理探针消息。\n")
                            append("\n最近的主线程消息：\n")
                            synchronized(recentLock) {
                                if (recent.isEmpty()) append("（没有记录）\n")
                                else recent.forEach { append(it).append("\n") }
                            }
                            append("\n线程栈：\n")
                            append(allStacks())
                        },
                    )
                }
            }
        }, "aura-anr-watch").apply { isDaemon = true }.start()
    }

    private fun appendHeader(ctx: Context, kind: String, sb: StringBuilder) {
        val prefs = Prefs(ctx)
        sb.append("AuraLife 客户端自检报告 / ").append(kind).append("\n")
            .append("时间：").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())).append("\n")
            .append("客户端版本：").append(Version.APP).append("\n")
            .append("服务端地址：").append(prefs.base.ifBlank { "（未配置）" }).append("\n")
            .append("设备：").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append("\n")
            .append("系统：Android ").append(Build.VERSION.RELEASE).append(" / API ").append(Build.VERSION.SDK_INT).append("\n")
            .append("应用上次启动：").append(
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(
                    Date(android.os.Process.getStartUptimeMillis() + (System.currentTimeMillis() - android.os.SystemClock.uptimeMillis()))
                )
            ).append("\n")
    }

    private fun describe(error: Throwable): String {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        return sw.toString()
    }

    private fun allStacks(): String {
        val mainId = Looper.getMainLooper().thread.id
        val traces = Thread.getAllStackTraces()
        val out = StringBuilder()
        val main = traces.entries.firstOrNull { it.key.id == mainId }
        if (main != null) {
            out.append("\"main\"（主线程）\n")
            main.value.forEach { out.append("    at ").append(it).append("\n") }
            out.append("\n")
        }
        for ((t, frames) in traces) {
            if (t.id == mainId) continue
            out.append("\"").append(t.name).append("\" state=").append(t.state).append("\n")
            frames.take(30).forEach { out.append("    at ").append(it).append("\n") }
            out.append("\n")
        }
        return out.toString()
    }

    private fun writeFile(ctx: Context, prefix: String, content: String) {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.CHINA).format(Date())
        val file = File(reportDir(ctx), "$prefix-$stamp.txt")
        file.writeText(content)
        // 只保留最近 20 份，避免无限增长
        val all = reportDir(ctx).listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()
        all.drop(20).forEach { runCatching { it.delete() } }
    }
}
