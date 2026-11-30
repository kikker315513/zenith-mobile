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

    /** 把日志写入用户选择的 Uri */
    fun write(ctx: Context, uri: Uri) {
        val text = buildString {
            append("Zenith Mobile 日志导出\n")
            append("导出时间: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())}\n")
            append("共 ${LogBus.snapshot().size} 行\n")
            append("----------------------------------------\n")
            LogBus.snapshot().forEach { append(it).append('\n') }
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
