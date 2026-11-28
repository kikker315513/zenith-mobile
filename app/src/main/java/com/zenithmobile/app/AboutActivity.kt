package com.zenithmobile.app

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.zenithmobile.app.databinding.ActivityAboutBinding

/**
 * 使用说明 / 关于。
 *
 * 以前是一个 AlertDialog，文字多了很难读、还只能点「知道了」关掉；
 * 现在是一整页，能滚动、能选中文字、左上角有返回。
 */
class AboutActivity : AppCompatActivity() {

    private lateinit var b: ActivityAboutBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAboutBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.btnBack.setOnClickListener { finish() }

        val sections = listOf(
            "首页只放三件事" to
                "角色状态、连接地址、手机性能。其它功能都在左上角 ☰ 里，" +
                "点进去之后左上角有 ← 可以回来。",
            "第一次用" to
                "① 点「一键安装运行环境」（离线解压，约 1 分钟）\n" +
                "② 回主页点「启动代理」\n" +
                "③ MC → 多人游戏 → 添加服务器，地址填 localhost:25565",
            "登录微软账号" to
                "首次登录会给出一个网址和验证码，App 会自己弹通知和窗口。" +
                "也可以在「日志 / 控制台」里看。",
            "角色状态 / 角色日记" to
                "血量、饥饿、坐标来自内置插件 zenithmobile-state，它每秒读一次代理内存，" +
                "写成 zn-state.json。日记记掉血、死亡、上下线、有人靠近；" +
                "死亡凶手来自服务器的死亡播报（MC 客户端本身收不到「谁打了我」）。",
            "本地提醒" to
                "角色日记页顶部可以开「受伤 / 死亡提醒」和「有玩家靠近提醒」，" +
                "还能设半径和白名单。全部在本机弹，不需要联网。",
            "不开游戏看排队" to
                "主页的连接卡片里有一个队列数字，靠 2b2t.vc 接口 + 服务器列表协议，" +
                "不用启动游戏，也不用先启动代理。",
            "离线登录进不去？" to
                "纯正版服（2b2t）离线一定进不去，日志里是「Cannot join online mode server with offline auth」，" +
                "App 会弹说明，点「改用微软登录」即可。\n\n" +
                "3c3u 这种正版/离线都收的服要另一种姿势：设置 → MC 账号 → 打开「离线兼容模式」。" +
                "开了以后登录包里不带 UUID，服务器才会把你当纯离线客户端放行；" +
                "否则它会以为你在用第三方认证服，踢人时写 We do not accept third-party auth server。",
            "进服自动登录" to
                "三条杠 →「进服自动登录」：把 /login 密码 这类指令写进去，" +
                "代理真正站进服务器之后会自动按顺序发（排队时不发）。" +
                "日志里密码会显示成 ****。",
            "往游戏里发消息" to
                "「日志 / 控制台」底部的「终端 / 游戏内」可以切换：" +
                "终端是给代理下命令（connect、status），游戏内是直接发进服务器，" +
                "以 / 开头当指令，其余当聊天。",
            "浅色 / 深色" to
                "三条杠 →「外观」：跟随系统、浅色、深色三选一，改完立刻生效。" +
                "同页还能关掉启动动画和背景光斑（省电、不晃眼）。",
            "让外网的朋友连进来" to
                "三条杠 →「让外网的朋友连进来」有步骤（用樱花 FRP 这类内网穿透）。" +
                "注意：映射到公网后，谁拿到地址都能用你的身份进服，只发给信得过的人。",
            "连不上 / 没反应" to
                "先看「日志 / 控制台」最后几行；\n" +
                "通知不弹：系统设置里允许本应用通知，并把省电策略设成「无限制」。\n" +
                "地址连不上：主页「复制地址」里挑和对方同一条网络的那行（WiFi / USB / 组网）。"
        )

        sections.forEach { (title, body) -> addSection(title, body) }

        addGroupCard()

        val ver = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull().orEmpty()

        addSection(
            "版本",
            "App $ver · 内置 ZenithProxy ${Prefs.channelVersion}\n" +
                "内嵌 OpenJDK 25 · ARM64（只支持 arm64 手机）"
        )
    }

    /** 群号做成独立卡片：装完 App 的人不用回群里找，直接在这儿能看到、能复制 */
    private fun addGroupCard() {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(this@AboutActivity, R.drawable.bg_card)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        card.addView(TextView(this).apply {
            text = "QQ 群"
            setTextColor(ContextCompat.getColor(this@AboutActivity, R.color.text))
            textSize = 13.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })

        card.addView(TextView(this).apply {
            text = "$QQ_GROUP\n装包、版本更新、某个服务器连不上，都在群里说。"
            setTextColor(ContextCompat.getColor(this@AboutActivity, R.color.accent))
            textSize = 15f
            setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
            setPadding(0, dp(5), 0, 0)
        })

        card.addView(TextView(this).apply {
            text = "点这里复制群号"
            setTextColor(ContextCompat.getColor(this@AboutActivity, R.color.text_dim))
            textSize = 11.5f
            setPadding(0, dp(6), 0, 0)
            setOnClickListener {
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm.setPrimaryClip(android.content.ClipData.newPlainText("qq group", QQ_GROUP))
                android.widget.Toast.makeText(
                    this@AboutActivity, "群号已复制，去 QQ 搜索加入", android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        })

        b.llAbout.addView(card)
    }

    private fun addSection(title: String, body: String) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(this@AboutActivity, R.drawable.bg_card)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        card.addView(TextView(this).apply {
            text = title
            setTextColor(ContextCompat.getColor(this@AboutActivity, R.color.text))
            textSize = 13.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })

        card.addView(TextView(this).apply {
            text = body
            setTextColor(ContextCompat.getColor(this@AboutActivity, R.color.text_dim))
            textSize = 12f
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(5), 0, 0)
            setTextIsSelectable(true)
        })

        b.llAbout.addView(card)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val QQ_GROUP = "1137754644"
    }
}
