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

        /** 混合验证服把离线客户端当成了第三方认证（3c3u 一类）*/
        THIRD_PARTY_AUTH,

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
    private val reThirdParty = Regex(
        """(third-party auth server|not logged into your minecraft online account)""",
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

    /**
     * 当前账号是不是「离线」模式。
     *
     * ★ 离线账号在 Mojang 那里根本没有档案，代理去要 profile / skin 必然失败 ——
     *   这是预期行为，不是故障。以前不看账号类型，一律弹一段「网络抖动、检查加速器」，
     *   在离线服上每 30 秒弹一次，纯属打扰。
     */
    private fun isOfflineAccount() =
        Prefs.accountType.equals("offline", ignoreCase = true)

    /** 这条问题在当前账号模式下值不值得提醒（给 UI 侧复用，例如 onResume 重放） */
    fun shouldPrompt(issue: Issue): Boolean =
        !(issue.kind == Kind.PROFILE && isOfflineAccount())

    fun scan(ctx: Context, line: String) {
        val kind = when {
            rePremium.containsMatchIn(line) -> Kind.NEED_PREMIUM
            reThirdParty.containsMatchIn(line) -> Kind.THIRD_PARTY_AUTH
            reProfile.containsMatchIn(line) -> Kind.PROFILE
            reAuth.containsMatchIn(line) -> Kind.AUTH
            else -> return
        }
        // 离线模式下 profile 类报错直接吞掉：不记录、不通知、不弹
        if (kind == Kind.PROFILE && isOfflineAccount()) return
        val now = System.currentTimeMillis()
        val issue = Issue(kind, line.trim(), now)
        val important = kind == Kind.NEED_PREMIUM || kind == Kind.THIRD_PARTY_AUTH
        // 进服失败那两条最要紧，不受冷却限制地更新"当前问题"，但通知仍然节流
        if (important) last = issue
        // 冷却按"同一类问题"算：离线登录失败时前面常先冒一条"拿不到档案"（204），
        // 如果共用一个冷却，真正要说清楚的那条就会被吞掉。
        if (kind == lastKind && now - lastAt < COOLDOWN_MS) return
        lastAt = now
        lastKind = kind
        if (!important) last = issue

        if (important) notify(ctx, issue)
        listeners.toList().forEach { runCatching { it(issue) } }
    }

    /** 一句话解释，给对话框 / 通知复用 */
    fun explain(kind: Kind): Pair<String, String> = when (kind) {
        Kind.NEED_PREMIUM -> "这个服务器要验证身份，离线进不去" to
            "服务器在握手阶段就要求正版验证，离线身份在这一步会被直接踢掉，" +
                "日志里那句「Cannot join online mode server with offline auth」就是这个意思。\n\n" +
                "能做的：\n" +
                "1. 有正版账号 → 点下面的「改用微软登录」，输一次验证码，之后不用再登；\n" +
                "2. 连的是 3c3u 这类「正版/离线都收」的服 → 去 ☰ → 设置 → MC 账号，" +
                "把「离线兼容模式」打开再试；\n" +
                "3. 换一个真的关闭了验证的离线服（例如 2b2t.xin）。"

        Kind.THIRD_PARTY_AUTH -> "服务器把离线账号当成第三方登录了" to
            "服务器的原话是「We do not accept third-party auth server. Please use offline account instead.」，" +
                "意思是它收到了一个带身份信息的登录包，但验证不过，于是判定你在用第三方认证服。\n\n" +
                "这一类服（3c3u.org 就是）要求客户端以「纯离线」身份登录：登录包里不带 UUID。\n\n" +
                "解决：☰ → 设置 → MC 账号 → 打开「离线兼容模式」，保存后重启代理。\n" +
                "（默认就是开的；如果你手动关过，或者用的是很老的版本，打开它就好。）"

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
