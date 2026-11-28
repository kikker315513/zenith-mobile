package com.zenithmobile.app

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.chip.Chip
import com.zenithmobile.app.databinding.ActivityConsoleBinding

/**
 * 日志 / 控制台。
 *
 * 两个发送目标：
 *  - 终端：直接给代理下命令（connect、status、stop…），和官方 launcher 里的输入等价；
 *  - 游戏内：把文字/指令发进服务器（聊天，或者 /login 这种指令）。
 * 底部还有一排快捷按钮，切换目标时会跟着换成对应的一组。
 */
class ConsoleActivity : AppCompatActivity() {

    private lateinit var b: ActivityConsoleBinding
    private val ui = Handler(Looper.getMainLooper())
    private val listener: (String) -> Unit = { line ->
        ui.post {
            b.tvLog.append(line + "\n")
            val t = b.tvLog.text
            if (t.length > 120_000) b.tvLog.text = t.subSequence(t.length - 100_000, t.length)
            b.scrollLog.post { b.scrollLog.fullScroll(android.view.View.FOCUS_DOWN) }
        }
    }

    private val terminalChips = listOf(
        "connect" to "登录账号",
        "status" to "状态",
        "via" to "版本",
        "reconnect" to "重连",
        "stop" to "下线",
        "help" to "帮助"
    )

    // 游戏内：只放最常用的，发出去就是一条指令，密码要自己补
    private val serverChips = listOf(
        "/login " to "/login",
        "/register " to "/register",
        "/home" to "/home",
        "/spawn" to "/spawn",
        "/tpa " to "/tpa"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityConsoleBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.btnBack.setOnClickListener { finish() }
        b.tvLog.text = LogBus.snapshot().joinToString("\n")
        b.scrollLog.post { b.scrollLog.fullScroll(android.view.View.FOCUS_DOWN) }
        LogBus.addListener(listener)

        b.btnClear.setOnClickListener { b.tvLog.text = "" }
        b.btnSend.setOnClickListener { send() }

        // 恢复上次用的目标，别每次进来都重选
        val toServer = Prefs.consoleSendToServer
        b.tgTarget.check(if (toServer) R.id.btnToServer else R.id.btnToTerminal)
        applyTarget(toServer, rebuild = true)

        b.tgTarget.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val server = checkedId == R.id.btnToServer
            Prefs.consoleSendToServer = server
            applyTarget(server, rebuild = true)
        }

        if (!ProxyRunner.isAlive) {
            Toast.makeText(this, "代理没在运行，命令发不出去", Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyTarget(toServer: Boolean, rebuild: Boolean) {
        if (toServer) {
            b.tvTargetHint.text = "/ 开头当指令发，其余当聊天"
            b.etCommand.hint = "发到游戏里，例如 /login 密码"
            b.etCommand.inputType = InputType.TYPE_CLASS_TEXT
            b.btnSend.text = "发送"
        } else {
            b.tvTargetHint.text = "给代理下命令"
            b.etCommand.hint = "输入代理命令，例如 connect"
            b.etCommand.inputType = InputType.TYPE_CLASS_TEXT
            b.btnSend.text = "发送"
        }
        if (rebuild) rebuildChips(toServer)
    }

    private fun rebuildChips(toServer: Boolean) {
        b.chipQuick.removeAllViews()
        (if (toServer) serverChips else terminalChips).forEach { (cmd, label) ->
            val chip = Chip(this).apply {
                text = label
                isCheckable = false
                setTextColor(getColor(R.color.text))
                chipBackgroundColor = android.content.res.ColorStateList.valueOf(
                    getColor(R.color.card_stroke)
                )
                setOnClickListener {
                    b.etCommand.setText(cmd)
                    b.etCommand.setSelection(cmd.length)
                    b.etCommand.requestFocus()
                }
            }
            b.chipQuick.addView(chip)
        }
    }

    override fun onDestroy() {
        LogBus.removeListener(listener)
        super.onDestroy()
    }

    private fun send() {
        val text = b.etCommand.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        if (!ProxyRunner.isAlive) {
            Toast.makeText(this, "代理没在运行", Toast.LENGTH_SHORT).show()
            return
        }
        if (Prefs.consoleSendToServer) {
            if (!ServerChat.send(text)) {
                Toast.makeText(this, "发送失败，看下面的日志", Toast.LENGTH_SHORT).show()
                return
            }
            toast("已发到游戏内")
        } else {
            ProxyRunner.command(text)
        }
        b.etCommand.setText("")
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
