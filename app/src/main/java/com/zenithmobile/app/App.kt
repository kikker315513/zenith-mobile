package com.zenithmobile.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        Prefs.init(this)
        // ★ 主题模式要从 Prefs 同步进 Compose 可观察状态，
        //   否则进程冷启动后第一帧会按默认「跟随系统」渲染，
        //   之后再切主题就看运气了。必须在任何 Activity 起来之前做。
        com.zenithmobile.app.ui.theme.ThemeState.sync()
        applyTheme()
        // 系统栏样式由 enableEdgeToEdge + Compose 主题接管，不再逐 Activity 设置
        Bootstrap.ensureBundledPlugins(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                CHANNEL_PROXY, "代理运行状态", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "ZenithProxy 运行状态与快速停止"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
        Alerts.ensureChannel(this)
        LocalNotify.ensureChannel(this)
        // 抓到登录验证码后，顺手推一份到 QQ / Discord
        Alerts.addListener { dc -> Notify.onDeviceCode(this, dc) }
        // 角色日记：从死亡播报里捞凶手
        LogBus.addListener { line -> runCatching { Events.onLog(this, line) } }
    }

    companion object {
        const val CHANNEL_PROXY = "proxy_status"
        lateinit var instance: App
            private set

        /**
         * 把 Prefs 里的主题选择落到 AppCompatDelegate。
         * 必须在任何 Activity 起来之前调用（放在 Application.onCreate 里），
         * 否则第一屏会按系统默认色起来、切一次主题才变。
         */
        /** Compose 主题直接读 Prefs.themeMode 响应式切换，这里保留空实现兼容旧调用 */
        fun applyTheme() = Unit
    }
}
