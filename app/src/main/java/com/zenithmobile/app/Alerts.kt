package com.zenithmobile.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 微软设备码登录的"抓取 + 提醒"。
 *
 * ZenithProxy 登录时会打这么一行（Authenticator / NotificationEventListener）：
 *   Login Here: https://www.microsoft.com/link with code: XXXXXXXXX
 * 手机上没有浏览器弹窗、也没人盯着命令行，所以这里把它抓出来：
 *  1) 发一条高优先级通知（点开直接跳登录页）；
 *  2) App 在前台时直接弹对话框，两个按钮：打开登录页 / 复制验证码；
 *  3) 同一个验证码只提醒一次（微软 15 分钟内有效）。
 */
object Alerts {

    const val CHANNEL_ALERT = "alerts"
    const val NOTIF_ID = 2001

    data class DeviceCode(val url: String, val code: String, val at: Long)

    @Volatile
    var last: DeviceCode? = null
        private set

    /** 已经弹过对话框的验证码，避免反复打扰 */
    @Volatile
    private var shownCode: String? = null

    private val listeners = CopyOnWriteArrayList<(DeviceCode) -> Unit>()

    private val pattern = Regex(
        """Login Here:\s*(\S+)\s*with code:\s*([A-Za-z0-9-]{4,})""",
        RegexOption.IGNORE_CASE
    )

    fun addListener(l: (DeviceCode) -> Unit) = listeners.add(l)
    fun removeListener(l: (DeviceCode) -> Unit) = listeners.remove(l)

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(
            CHANNEL_ALERT, "登录 / 重要提醒", NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "微软登录验证码、掉线等需要你马上处理的事"
            enableVibration(true)
        }
        nm.createNotificationChannel(ch)
    }

    /** 每行日志都过一遍，命中设备码就提醒 */
    fun scan(ctx: Context, line: String) {
        val m = pattern.find(line) ?: return
        val url = m.groupValues[1].trim()
        val code = m.groupValues[2].trim()
        if (url.isEmpty() || code.isEmpty()) return
        if (last?.code == code) return

        val dc = DeviceCode(url, code, System.currentTimeMillis())
        last = dc
        notify(ctx, dc)
        listeners.toList().forEach { runCatching { it(dc) } }
    }

    /** 是否需要给用户弹对话框（同一个码只弹一次） */
    fun shouldPrompt(code: String): Boolean = shownCode != code

    fun markPrompted(code: String) {
        shownCode = code
    }

    fun copyCode(ctx: Context, code: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("微软登录验证码", code))
    }

    fun openLoginPage(ctx: Context, url: String) {
        runCatching {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    private fun notify(ctx: Context, dc: DeviceCode) {
        ensureChannel(ctx)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0

        val openPage = PendingIntent.getActivity(
            ctx, 11, Intent(Intent.ACTION_VIEW, Uri.parse(dc.url)), flags
        )
        val copy = PendingIntent.getActivity(
            ctx, 12,
            Intent(ctx, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_COPY_CODE, dc.code)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            flags
        )

        val n = NotificationCompat.Builder(ctx, CHANNEL_ALERT)
            .setContentTitle("微软登录验证码：${dc.code}")
            .setContentText("点这里打开登录页，粘贴验证码即可")
            .setStyle(NotificationCompat.BigTextStyle().bigText(
                "验证码：${dc.code}\n登录页：${dc.url}\n\n" +
                    "15 分钟内有效。点通知会自动复制验证码。"
            ))
            .setSmallIcon(R.drawable.ic_notification)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(copy)
            .addAction(android.R.drawable.ic_menu_view, "打开登录页", openPage)
            .addAction(android.R.drawable.ic_menu_edit, "复制验证码", copy)
            .build()

        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, n)
        }
    }

    fun clearNotification(ctx: Context) {
        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIF_ID)
        }
    }
}
