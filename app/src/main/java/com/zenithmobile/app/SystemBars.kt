package com.zenithmobile.app

import android.app.Activity
import android.content.res.Configuration
import android.view.View
import androidx.core.content.ContextCompat

/**
 * 原生页面（后台保活 / 插件面板）的状态栏、导航栏着色。
 *
 * Compose 那边由 enableEdgeToEdge 接管，这里这两页是普通 Activity，
 * 主题里的 statusBarColor 在部分 ROM（尤其 MIUI）不生效，所以启动时再刷一次。
 */
object SystemBars {

    fun apply(activity: Activity) {
        val night = (activity.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val bg = ContextCompat.getColor(activity, R.color.bg)
        runCatching {
            activity.window.statusBarColor = bg
            activity.window.navigationBarColor = bg
        }
        val v = activity.window.decorView
        var flags = v.systemUiVisibility
        flags = if (night) {
            flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
        } else {
            flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        }
        v.systemUiVisibility = flags
    }
}
