package com.zenithmobile.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity

/**
 * 启动页。
 *
 * 只是把 SplashLogoView 铺满整屏，动画演到该走的时候（T_LAUNCH）跳主页，
 * 用 420ms 的整屏淡入接上，所以视觉上是"箭头飞走 → 界面浮现"，没有硬切。
 *
 * 注意：桌面图标的 LAUNCHER 挪到了这里，MainActivity 改成非 exported，
 * 这样从桌面进来一定先过这段动画；从通知点进来则直接进主页（更快，也符合预期）。
 */
class SplashActivity : AppCompatActivity() {

    private var jumped = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 「减少动效」开着就直接进主页，不演这一段
        if (Prefs.reduceMotion) {
            go()
            return
        }

        val logo = SplashLogoView(this).apply {
            setBackgroundColor(Color.rgb(11, 15, 20))
            onLaunch = { go() }
        }
        setContentView(logo)

        // 兜底：动画器万一没跑起来（被系统挂起之类），也必须能进主页
        Handler(Looper.getMainLooper()).postDelayed({ go() }, 2600)
    }

    private fun go() {
        if (jumped || isFinishing || isDestroyed) return
        jumped = true
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_INTRO, true)
        )
        // 进场：主页整屏淡入；离场：启动页不动，让主页盖上来，避免两页同时闪
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.fade_in, 0)
        finish()
    }
}
