package com.zenithmobile.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * 手机本地通知：受伤、死亡、有人靠近。
 *
 * 和「外部推送」（Notify.kt 那套 QQ / Discord / ntfy）是两条独立的路：
 * 这里只在本机弹，不需要任何配置，也不需要联网。
 *
 * 图标统一用 R.drawable.ic_notification —— 之前用的是系统自带的
 * stat_sys_download_done（下载完成箭头），vivo 上就显示成一个下载图标。
 */
object LocalNotify {

    const val CHANNEL = "watch"

    const val ID_DAMAGE = 3001
    const val ID_DEATH = 3002
    private const val ID_NEAR_BASE = 3100

    /** 死亡有两条来源（血量归零、服务器死亡播报），8 秒内只震一次 */
    private var lastDeathAt = 0L

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(
            CHANNEL, "角色提醒（受伤 / 有人靠近）", NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "角色掉血、死亡，以及有玩家进入附近范围时提醒"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 120, 90, 160)
            enableLights(true)
        }
        nm.createNotificationChannel(ch)
    }

    fun enabled(ctx: Context): Boolean =
        runCatching { NotificationManagerCompat.from(ctx).areNotificationsEnabled() }
            .getOrDefault(true)

    /** 多开时通知标题前面带上账号名，否则三条提醒分不清是谁的 */
    private fun prefix(id: String): String =
        if (Accounts.list().size > 1) "${Accounts.labelOf(id)} · " else ""

    fun damage(ctx: Context, from: Float, to: Float, drop: Float, coords: String, accountId: String = Scope.current()) {
        // 死亡瞬间通常是"掉血 -20"紧跟"死亡"，前一条没必要再弹
        if (System.currentTimeMillis() - lastDeathAt < 3000) return
        post(
            ctx, ID_DAMAGE,
            "${prefix(accountId)}受到伤害 -${num(drop)}",
            "${num(from)} → ${num(to)} · $coords",
            "血量从 ${num(from)} 掉到 ${num(to)}，少了 ${num(drop)} 点。\n坐标 $coords"
        )
    }

    fun death(ctx: Context, coords: String, killer: String? = null, accountId: String = Scope.current()) {
        val now = System.currentTimeMillis()
        val silent = now - lastDeathAt < 8000
        lastDeathAt = now

        val title = prefix(accountId) + if (killer.isNullOrBlank()) "角色死亡" else "被 $killer 击杀"
        post(
            ctx, ID_DEATH,
            title,
            "坐标 $coords",
            "$title\n坐标 $coords\n\n点开看角色日记。",
            silent = silent
        )
    }

    fun near(ctx: Context, name: String, dist: Double, coords: String, accountId: String = Scope.current()) {
        // 每个玩家一个 id：不同人靠近要各弹一次，同一个人不会覆盖别人的提醒
        val id = ID_NEAR_BASE + (name.hashCode() and 0x7FFFFFFF) % 800
        post(
            ctx, id,
            "附近有玩家：$name",
            "距离 ${dist.toInt()} 格 · 对方在 $coords",
            "玩家 $name 进入你的 ${Prefs.nearRadius} 格范围，距离约 ${dist.toInt()} 格。\n" +
                "对方坐标 $coords\n\n不想被提醒就把他加进白名单。"
        )
    }

    private fun post(
        ctx: Context,
        id: Int,
        title: String,
        text: String,
        big: String,
        silent: Boolean = false
    ) {
        ensureChannel(ctx)
        if (!enabled(ctx)) return

        val open = PendingIntent.getActivity(
            ctx, id,
            Intent(ctx, MainActivity::class.java).putExtra("events", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        )

        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setContentTitle(title)
            .setContentText(Privacy.text(text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(Privacy.text(big)))
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFF25D0C0.toInt())
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setOnlyAlertOnce(silent)
            .setContentIntent(open)
            .build()

        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(id, n)
        }
    }

    private fun num(v: Float): String {
        val r = Math.round(v * 2) / 2f
        return if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString()
    }
}
