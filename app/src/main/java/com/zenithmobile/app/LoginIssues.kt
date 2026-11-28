package com.zenithmobile.app

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 登录失败原因的识别。
 *
 * 社区里最常见的一条报错是「离线登录进正版服」：
 *   Cannot join online mode server with offline auth
 * 代理只会把这句话打到日志里然后停止重连，用户看到的是"一直转圈、进不去"，
 * 完全不知道是自己选的账号类型不对。这里把它翻译成人话，并给一个一键切换的出口。
 *
 * 同一类问题 30 秒内只提醒一次，避免代理重连时刷屏。
 */
object LoginIssues {

    enum class Kind {
        /** 服务器开了正版验证，离线账号进不去 */
        NEED_PREMIUM,

        /** 拿不到皮肤 / 档案（多半是网络或微软接口抽风，不一定致命）*/
        PROFILE,

        /** 微软账号验证失败 */
        AUTH
    }

    data class Issue(val kind: Kind, val detail: String, val at: Long)

    @Volatile
    var last: Issue? = null
        private set

    private var lastAt = 0L
    private var lastKind: Kind? = null
    private const val COOLDOWN_MS = 30_000L

    private val listeners = CopyOnWriteArrayList<(Issue) -> Unit>()

    private val rePremium = Regex(
        """cannot join online mode server with offline auth""",
        RegexOption.IGNORE_CASE
    )
    private val reProfile = Regex(
        """failed to get profile and skin""",
        RegexOption.IGNORE_CASE
    )
    private val reAuth = Regex(
        """(authentication (failed|exception)|invalid credentials|401 unauthorized|failed to (refresh|authenticate))""",
        RegexOption.IGNORE_CASE
    )

    fun addListener(l: (Issue) -> Unit) = listeners.add(l)
    fun removeListener(l: (Issue) -> Unit) = listeners.remove(l)

    fun clear() {
        last = null
        lastAt = 0L
        lastKind = null
    }

    fun scan(ctx: Context, line: String) {
        val kind = when {
            rePremium.containsMatchIn(line) -> Kind.NEED_PREMIUM
            reProfile.containsMatchIn(line) -> Kind.PROFILE
            reAuth.containsMatchIn(line) -> Kind.AUTH
            else -> return
        }
        val now = System.currentTimeMillis()
        val issue = Issue(kind, line.trim(), now)
        // 正版服那条最要紧，不受冷却限制地更新"当前问题"，但通知仍然节流
        if (kind == Kind.NEED_PREMIUM) last = issue
        // 冷却按"同一类问题"算：离线登录失败时前面常先冒一条"拿不到档案"（204），
        // 如果共用一个冷却，真正要说清楚的那条就会被吞掉。
        if (kind == lastKind && now - lastAt < COOLDOWN_MS) return
        lastAt = now
        lastKind = kind
        if (kind != Kind.NEED_PREMIUM) last = issue

        if (kind == Kind.NEED_PREMIUM) notify(ctx, issue)
        listeners.toList().forEach { runCatching { it(issue) } }
    }

    /** 一句话解释，给对话框 / 通知复用 */
    fun explain(kind: Kind): Pair<String, String> = when (kind) {
        Kind.NEED_PREMIUM -> "这个服务器要求正版账号" to
            "服务器开了正版验证（online-mode），离线账号在握手阶段就会被踢掉，" +
                "代理日志里那句「Cannot join online mode server with offline auth」就是这个意思。\n\n" +
                "两条路：\n" +
                "1. 换成微软正版账号登录（推荐）：改用设备码登录，输入一次验证码就行，之后不用再登；\n" +
                "2. 换一个关闭了正版验证的服务器（离线服）。"

        Kind.PROFILE -> "拿不到皮肤 / 档案" to
            "代理请求 Mojang 的档案接口返回异常。多数情况是网络抖动或微软接口临时故障，" +
                "重连一两次通常就好；如果一直失败，检查手机网络（尤其是挂了代理 / 加速器时）。"

        Kind.AUTH -> "微软账号验证失败" to
            "账号令牌可能过期或被风控。可以在「设置 → MC 账号」里重新登录一次；" +
                "如果反复失败，先用官方启动器登录同一个账号确认没问题，再回来试。"
    }

    private fun notify(ctx: Context, issue: Issue) {
        Alerts.ensureChannel(ctx)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val open = PendingIntent.getActivity(
            ctx, 31,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            flags
        )
        val (title, body) = explain(issue.kind)
        val n = NotificationCompat.Builder(ctx, Alerts.CHANNEL_ALERT)
            .setContentTitle(title)
            .setContentText("点开看怎么解决（进服失败）")
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setSmallIcon(R.drawable.ic_notification)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, n)
        }
    }

    const val NOTIF_ID = 2002
}
