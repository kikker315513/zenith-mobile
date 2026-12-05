package com.zenithmobile.app

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * 保活链的「体检 + 引导」。
 *
 * 保活不是开关一开就完事：得让用户亲手点开无障碍、通知使用权、电池白名单、自启动，
 * 少一项都会在不同的 ROM 上掉链子。这里把每一项的状态检查、跳转、手动路径都收在一块，
 * 界面只负责展示。
 */
object Guard {

    /** 无障碍是否已授权 */
    fun accessibilityOn(ctx: Context): Boolean {
        val raw = Settings.Secure.getString(
            ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val me = ComponentName(ctx, GuardAccessibilityService::class.java)
        return raw.split(':').any {
            it.equals(me.flattenToString(), ignoreCase = true) ||
                it.equals(me.flattenToShortString(), ignoreCase = true)
        }
    }

    /** 通知使用权是否已授权 */
    fun notificationAccessOn(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
            nm.isNotificationListenerAccessGranted(
                ComponentName(ctx, GuardNotificationListener::class.java)
            )
        } else {
            val raw = Settings.Secure.getString(
                ctx.contentResolver, "enabled_notification_listeners"
            ) ?: return false
            raw.contains(ctx.packageName, ignoreCase = true)
        }
    }

    /** 是否在电池优化白名单里 */
    fun batteryWhitelisted(ctx: Context): Boolean {
        val pm = ctx.getSystemService(PowerManager::class.java) ?: return false
        return pm.isIgnoringBatteryOptimizations(ctx.packageName)
    }

    /** 精确闹钟权限（targetSdk 28 下自动授予，但设备可能仍限制） */
    fun canExactAlarm(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return true
        return am.canScheduleExactAlarms()
    }

    /** :guard 进程是否活着（API 21+ 只能看到自己的进程） */
    fun guardProcessAlive(ctx: Context): Boolean {
        val am = ctx.getSystemService(ActivityManager::class.java) ?: return false
        val me = "${ctx.packageName}:guard"
        return runCatching {
            am.runningAppProcesses?.any { it.processName == me } == true
        }.getOrDefault(false)
    }

    fun heartbeatText(ctx: Context): String {
        val age = GuardState.beatAgeMs(ctx)
        if (age == Long.MAX_VALUE) return "没有记录"
        val s = age / 1000
        return when {
            s < 30 -> "正常（${s} 秒前）"
            s < 75 -> "偏慢（${s} 秒前）"
            else -> "已中断（${s} 秒前）"
        }
    }

    // ---------------- 跳转 ----------------

    fun openAccessibility(ctx: Context) {
        go(ctx, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    fun openNotificationAccess(ctx: Context) {
        val comp = ComponentName(ctx.packageName, GuardNotificationListener::class.java.name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val i = Intent("android.settings.NOTIFICATION_LISTENER_DETAIL_SETTINGS")
                .putExtra("android.provider.extra.NOTIFICATION_LISTENER_COMPONENT_NAME", comp.flattenToString())
            if (go(ctx, i)) return
        }
        go(ctx, Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
    }

    fun requestBatteryWhitelist(ctx: Context) {
        val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:${ctx.packageName}"))
        if (go(ctx, i)) return
        go(ctx, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    fun openExactAlarm(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (go(ctx, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                    .setData(Uri.parse("package:${ctx.packageName}")))) return
        }
        go(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:${ctx.packageName}")))
    }

    /** 国产 ROM 的自启动页没有统一 API，只能一个个试 */
    fun openAutoStart(ctx: Context): Boolean {
        val entries = listOf(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.miui.securitycenter", "com.miui.powercenter.PowerSettings"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.oplus.safecenter", "com.oplus.safecenter.startupapp.StartupAppListActivity"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
            ComponentName("com.meizu.safe", "com.meizu.safe.permission.SmartBGActivity"),
            ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity")
        )
        for (c in entries) {
            val i = Intent().setComponent(c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (ctx.packageManager.resolveActivity(i, 0) == null) continue
            if (runCatching { ctx.startActivity(i) }.isSuccess) {
                GuardState.log(ctx, "已打开厂商自启动页：${c.className}")
                return true
            }
        }
        GuardState.log(ctx, "没命中厂商页面，退回应用详情")
        go(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:${ctx.packageName}")))
        return false
    }

    /** 断网 / 没有可跳页面时给的手动路径 */
    fun manualHint(): String = when {
        Build.MANUFACTURER.equals("Xiaomi", true) ->
            "小米/Redmi：设置 → 应用设置 → 应用管理 → Zenith → 自启动打开，省电策略选「无限制」"
        Build.MANUFACTURER.equals("HUAWEI", true) || Build.MANUFACTURER.equals("HONOR", true) ->
            "华为/荣耀：设置 → 应用和服务 → 应用启动管理 → Zenith 改为「手动管理」，三项全开"
        Build.MANUFACTURER.equals("OPPO", true) || Build.MANUFACTURER.equals("realme", true) ->
            "OPPO/realme：设置 → 电池 → 应用耗电管理 → 允许后台运行 + 允许自启动"
        Build.MANUFACTURER.equals("vivo", true) || Build.MANUFACTURER.equals("IQOO", true) ->
            "vivo/iQOO：设置 → 电池 → 后台耗电管理 → 允许后台高耗电；i管家 → 自启动管理"
        else ->
            "设置 → 应用 → Zenith → 电池 → 选「无限制」，并把自启动 / 关联启动打开"
    }

    private fun go(ctx: Context, i: Intent): Boolean {
        return runCatching {
            ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    }
}
