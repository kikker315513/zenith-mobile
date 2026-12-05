package com.zenithmobile.app

import android.content.ComponentName
import android.service.notification.NotificationListenerService

/**
 * 通知使用权服务，同样跑在 :guard 进程。
 *
 * 两个作用：
 *  1. 和 [GuardAccessibilityService] 一起把 :guard 进程的优先级托住
 *     （两个服务互为备份，用户只肯开其中一个也能活）；
 *  2. 每次有通知到达，系统都会把进程唤醒一次——这是天然的、免费的重启时机，
 *     顺手让看门狗查一次心跳。
 *
 * 不读取任何通知内容，只当闹钟用。
 */
class GuardNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        val app = applicationContext
        GuardState.log(app, "通知使用权已连接（:guard 进程就绪）")
        GuardWatchdog.start(app, "notification")
    }

    override fun onListenerDisconnected() {
        GuardState.log(applicationContext, "通知使用权被断开")
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: android.service.notification.StatusBarNotification?) {
        // 只当唤醒源，不读内容
        GuardWatchdog.poke(applicationContext)
    }
}
