package com.zenithmobile.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 日志导出：把 LogBus 的当前快照写成文本，交给系统 SAF 保存到用户选的位置。
 * 用法：
 *   val intent = LogExport.createIntent()
 *   launcher.launch(intent)  // 用户选文件后回调 onResult(uri)
 *   LogExport.write(ctx, uri)
 */
object LogExport {

    /** 建议的文件名：zenith-log-20261128-194500.txt */
    fun fileName(): String {
        val t = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.getDefault()).format(Date())
        return "zenith-log-$t.txt"
    }

    /** ACTION_CREATE_DOCUMENT intent，MIME 纯文本 */
    fun createIntent(): Intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "text/plain"
        putExtra(Intent.EXTRA_TITLE, fileName())
    }

    /**
     * 导出前脱敏：登录/注册类指令后面的密码、以及形如 token/密码 的长串。
     * 导出的日志经常被拿去发群 / 提 issue，默认就得是可以直接贴出去的。
     */
    fun mask(line: String): String {
        var out = line
        // /login xxx、/register a b、/l xxx、/pass xxx…
        out = Regex("""(?i)(/(?:login|register|reg|l|pass|pw)\s+)\S+(?:\s+\S+)?""").replace(out) { m ->
            val cmd = m.groupValues[1]
            val tokens = m.value.trim().split(' ').size - 1   // 去掉指令本身
            cmd + (1..maxOf(1, tokens)).joinToString(" ") { "****" }
        }
        // 日志里偶尔会出现的 token=... / password=... 一类
        out = Regex("""(?i)((?:token|password|passwd|pwd|access_token|secret)\s*[=:]\s*)\S+""").replace(out) { m ->
            m.groupValues[1] + "****"
        }
        return out
    }

    /** 把日志写入用户选择的 Uri */
    fun write(ctx: Context, uri: Uri) {
        val text = buildString {
            append("Zenith Mobile 日志导出\n")
            append("导出时间: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())}\n")
            append("共 ${LogBus.snapshot().size} 行\n")
            append("----------------------------------------\n")
            LogBus.snapshot().forEach { append(Privacy.text(mask(it))).append('\n') }
        }
        try {
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(ctx, "日志已导出", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(ctx, "导出失败：${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
