package com.zenithmobile.app

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.zenithmobile.app.databinding.ActivityAutologinBinding

/**
 * 进服自动登录的设置页。
 *
 * 只负责把用户填的东西存进 Prefs；真正的发送时机在 [AutoLogin]，
 * 由 [Watcher] 每秒采样时判断"进去了没有"，所以锁屏 / 后台也照常生效。
 *
 * 登录指令本身和密码在「设置 → MC 账号」里配（跟着账号走），
 * 这里只放"等几秒"和"登录之后再发什么"。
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
        b.etExtra.setText(Prefs.extraCmds)

        b.btnEditLogin.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        b.swEnable.setOnCheckedChangeListener { _, on ->
            Prefs.autoLoginEnabled = on
        }
    }

    override fun onResume() {
        super.onResume()
        renderLoginState()
    }

    /** 账号页可能在别的页面被改过，每次回来都重读一遍 */
    private fun renderLoginState() {
        val tpl = Prefs.loginCmdTemplate.trim()
        b.tvLoginPreview.text = if (tpl.isEmpty()) "（空：不会自动发登录指令）" else tpl
        b.tvPasswordState.text = when {
            Prefs.serverPassword.isNotBlank() ->
                "密码：已填（${Prefs.serverPassword.length} 位，日志里显示为 ****）"
            tpl.contains("{password}") ->
                "密码：未填 —— 含 {password} 的那条会被跳过，去账号页补上"
            else -> "密码：未填（指令里没用到 {password}，不影响）"
        }
    }

    private fun save() {
        val delay = b.etDelay.text?.toString()?.trim()?.toIntOrNull() ?: 5
        val extra = b.etExtra.text?.toString().orEmpty()

        if (b.swEnable.isChecked && Prefs.loginCmdTemplate.isBlank()) {
            toast("登录指令是空的，先去「设置 → MC 账号」填一条")
            return
        }

        Prefs.autoLoginDelaySec = delay
        Prefs.extraCmds = extra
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
        Prefs.extraCmds = b.etExtra.text?.toString().orEmpty()
        Prefs.autoLoginEnabled = b.swEnable.isChecked
        super.onPause()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
