package com.zenithmobile.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/**
 * 空壳无障碍服务，跑在 :guard 进程。
 *
 * 它本身什么都不做——不读屏幕内容、不模拟点击。
 * 唯一的用途是：被 system_server 直接 bind，把 :guard 进程的 oom_adj 压到 100~200 档，
 * 让这个进程活下去，好承载看门狗。
 *
 * 之所以不用「轮流起两个服务互相拉」那种写法：那套在 Android 8 之后基本失效，
 * 而系统绑定的服务是唯一被官方承认的、能长期低于普通后台优先级的进程。
 */
class GuardAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        val app = applicationContext
        GuardState.log(app, "无障碍服务已连接（:guard 进程就绪）")
        GuardWatchdog.start(app, "accessibility")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        GuardState.log(applicationContext, "无障碍服务被解绑（用户关掉了开关？）")
        return super.onUnbind(intent)
    }
}
