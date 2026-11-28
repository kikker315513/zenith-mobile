package com.zenithmobile.app

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.zenithmobile.app.databinding.ActivityAutologinBinding

/**
 * 进服自动登录的设置页。
 *
 * 只负责把用户填的东西存进 Prefs；真正的发送时机在 [AutoLogin]，
 * 由 [Watcher] 每秒采样时判断"进去了没有"，所以锁屏 / 后台也照常生效。
 */
class AutoLoginActivity : AppCompatActivity() {

    private lateinit var b: ActivityAutologinBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAutologinBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.btnBack.setOnClickListener { finish() }

        b.swEnable.isChecked = Prefs.autoLoginEnabled
        b.etDelay.setText(Prefs.autoLoginDelaySec.toString())
        b.etCmds.setText(Prefs.autoLoginCmds)

        b.swEnable.setOnCheckedChangeListener { _, on ->
            Prefs.autoLoginEnabled = on
            if (on && b.etCmds.text.isNullOrBlank()) {
                b.etCmds.setText("/login 你的密码")
            }
        }

        b.btnSave.setOnClickListener { save() }
    }

    private fun save() {
        val delay = b.etDelay.text?.toString()?.trim()?.toIntOrNull() ?: 5
        val cmds = b.etCmds.text?.toString().orEmpty()

        if (b.swEnable.isChecked && cmds.lines().none { it.trim().startsWith("/") }) {
            toast("指令要以 / 开头，比如 /login 密码")
            return
        }

        Prefs.autoLoginDelaySec = delay
        Prefs.autoLoginCmds = cmds
        Prefs.autoLoginEnabled = b.swEnable.isChecked
        AutoLogin.reset()
        toast("已保存")
        finish()
    }

    /**
     * 直接按返回时也把填的东西存下来 —— 不然"改完没点保存就退出"会白填一次。
     * 保存按钮仍然保留：它多做一层格式检查、也有"已保存"的反馈。
     */
    override fun onPause() {
        b.etDelay.text?.toString()?.trim()?.toIntOrNull()?.let { Prefs.autoLoginDelaySec = it }
        Prefs.autoLoginCmds = b.etCmds.text?.toString().orEmpty()
        Prefs.autoLoginEnabled = b.swEnable.isChecked
        super.onPause()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}