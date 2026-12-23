package dev.lumen.note

import android.content.Context
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃落盘。
 *
 * 为什么 P0 就要有：本项目没有真机可测，出问题只能靠 logcat。但 logcat 的缓冲区会滚动，
 * 用户「打开就闪退」时等你连上 adb，日志往往已经被冲掉了。把未捕获异常写进文件，
 * 至少能在下次启动时读到上一次的死因。
 *
 * 安全约束（设计口径 §7.2）：
 * - 只写应用私有目录 filesDir/crash/，不写外部存储，不需要任何权限；
 * - 单个文件上限 [MAX_BYTES]，超出即截断，防止异常消息里塞了巨大字符串把磁盘写满；
 * - 最多保留 [MAX_FILES] 个文件，按修改时间淘汰最旧的，总量因此有硬上界
 *   （MAX_BYTES × MAX_FILES = 256 KiB × 8 = 2 MiB）；
 * - 写失败一律吞掉：崩溃路径上再抛异常会掩盖原始死因。
 */
internal object CrashLog {

    private const val TAG = "Shiguang/Crash"
    private const val DIR = "crash"
    private const val MAX_BYTES = 256 * 1024
    private const val MAX_FILES = 8

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true

        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()

        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                write(appContext, thread, error)
            } catch (t: Throwable) {
                Log.e(TAG, "崩溃落盘失败", t)
            }
            // 必须转交原处理器，否则系统不会正常走「应用已停止」流程，
            // 表现为进程静默消失、无 ANR 对话框、无 tombstone。
            previous?.uncaughtException(thread, error)
        }
    }

    /** 读取最近一次崩溃文本，供设置页「诊断日志」展示。没有则返回 null。 */
    fun latest(context: Context): String? = try {
        crashDir(context).listFiles()
            ?.filter { it.isFile }
            ?.maxByOrNull { it.lastModified() }
            ?.readText()
    } catch (t: Throwable) {
        Log.e(TAG, "读取崩溃日志失败", t)
        null
    }

    private fun crashDir(context: Context): File =
        File(context.filesDir, DIR).apply { if (!exists()) mkdirs() }

    private fun write(context: Context, thread: Thread, error: Throwable) {
        val dir = crashDir(context)
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val file = File(dir, "crash-$stamp-${error.javaClass.simpleName}.txt")

        val sw = StringWriter()
        PrintWriter(sw).use { pw ->
            pw.println("time   : ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())}")
            pw.println("thread : ${thread.name} (id=${thread.id})")
            pw.println("app    : ${ShiguangApp.APP_VERSION}")
            pw.println("device : ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} / API ${android.os.Build.VERSION.SDK_INT}")
            pw.println("---")
            error.printStackTrace(pw)
        }

        var text = sw.toString()
        if (text.length > MAX_BYTES) {
            text = text.substring(0, MAX_BYTES) + "\n…（已截断，原文 ${text.length} 字符）"
        }
        file.writeText(text)

        prune(dir)
        Log.e(TAG, "崩溃已落盘 ${file.name}")
    }

    /** 只保留最新的 MAX_FILES 个文件。按 lastModified 升序删，最旧的先走。 */
    private fun prune(dir: File) {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        if (files.size <= MAX_FILES) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_FILES)
            .forEach { runCatching { it.delete() } }
    }
}
