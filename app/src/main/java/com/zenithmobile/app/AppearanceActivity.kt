package com.zenithmobile.app

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.zenithmobile.app.databinding.ActivityAppearanceBinding

/**
 * 外观设置：主题（跟随系统 / 浅色 / 深色）+ 减少动效。
 *
 * 主题用的是 AppCompatDelegate 的夜间模式开关，不是自己维护两套 View：
 * 改完由系统重建界面，所有页面（包括日志、插件、关于）一起变，不会只变一半。
 */
class AppearanceActivity : AppCompatActivity() {

    private lateinit var b: ActivityAppearanceBinding
    private var binding = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAppearanceBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.btnBack.setOnClickListener { finish() }

        binding = true
        when (Prefs.themeMode) {
            "light" -> b.rbLight.isChecked = true
            "dark" -> b.rbDark.isChecked = true
            else -> b.rbSystem.isChecked = true
        }
        b.swReduce.isChecked = Prefs.reduceMotion
        binding = false

        b.rgTheme.setOnCheckedChangeListener { _, id ->
            if (binding) return@setOnCheckedChangeListener
            val mode = when (id) {
                R.id.rbLight -> "light"
                R.id.rbDark -> "dark"
                else -> "system"
            }
            if (mode == Prefs.themeMode) return@setOnCheckedChangeListener
            Prefs.themeMode = mode
            // 立刻落地：整个 App 会按新配置重建，这一页也跟着刷新
            App.applyTheme()
            b.tvThemeNote.text = when (mode) {
                "light" -> "已切换为浅色。强光下屏幕更清楚，OLED 屏会更费一点电。"
                "dark" -> "已切换为深色。OLED 屏省电，夜里看着更舒服。"
                else -> "跟随系统：手机开深色就深色，白天就是浅色。改动立刻生效，不用重启。"
            }
        }

        b.swReduce.setOnCheckedChangeListener { _, on ->
            Prefs.reduceMotion = on
        }
    }
}
