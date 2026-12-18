package com.zenithmobile.app

import android.content.Context

/**
 * 账号「查看」切换。
 *
 * 从 1.3.4 起代理可以同时跑多个号，所以切换只改「界面在看谁」，
 * 不再停任何进程 —— 停了反而会把别的号一起打断。
 * 要停某个号，用设置页那行自己的「停止」，或者「全部停止」。
 *
 * 切过去之后如果那个号没在跑，界面自然显示「已停止」，用户点启动即可。
 */
object AccountSwitch {

    fun switchTo(ctx: Context, id: String) {
        if (Accounts.activeId == id) return
        if (!Accounts.switchTo(id)) return
        LogBus.append("[系统] 界面切换到账号「${Accounts.activeItem().label}」")
    }

    /** 切过去并把它拉起来 */
    fun switchAndStart(ctx: Context, id: String) {
        switchTo(ctx, id)
        ProxyService.startOne(ctx, id)
    }
}
