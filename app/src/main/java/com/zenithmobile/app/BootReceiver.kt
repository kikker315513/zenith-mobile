package com.zenithmobile.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 开机 / 升级 / 解锁后把代理拉回来。
 *
 * 只在「用户上次是开着代理的」（want 标记还在）时才动手。
 * 用户手动停过（stop 标记）的，一律不管——这是手机，不是服务器，得让人关得掉。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val action = intent.action ?: return

        GuardState.log(app, "系统广播：$action")

        if (!GuardState.isEnabled(app)) {
            GuardState.log(app, "保活总开关关着，忽略")
            return
        }
        if (GuardState.isUserStopped(app)) {
            GuardState.log(app, "用户主动停止过，不自启")
            return
        }
        if (!GuardState.wantRun(app)) {
            GuardState.log(app, "上次没在跑代理，不自启")
            return
        }

        // 开机后 :guard 进程可能还没被系统 bind 上，给它 8 秒
        Revive.schedule(app, 8_000L, "boot:$action")
    }
}
