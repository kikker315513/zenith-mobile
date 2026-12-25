package com.zenithmobile.app

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.zenithmobile.app.databinding.ActivityGuardBinding

/**
 * 后台保活页。
 *
 * 这里只做展示和引导——真正的活是 :guard 进程里的看门狗干的。
 * 注意：主进程里调 GuardWatchdog.isRunning() 永远是 false（那是另一个进程的内存），
 * 所以「守护进程在不在」只能问 ActivityManager。
 */
class GuardActivity : AppCompatActivity() {

    private lateinit var b: ActivityGuardBinding
    private val handler = Handler(Looper.getMainLooper())
    private var bound = true

    private val tick = object : Runnable {
        override fun run() {
            render()
            if (bound) handler.postDelayed(this, 2_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityGuardBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.btnBack.setOnClickListener { finish() }

        b.swGuard.isChecked = GuardState.isEnabled(this)
        b.swGuard.setOnCheckedChangeListener { _, on ->
            GuardState.setEnabled(this, on)
            GuardState.log(this, if (on) "打开后台守护" else "关闭后台守护")
            if (on) {
                GuardJobService.schedule(this)
                if (!ProxyRunner.anyAlive()) {
                    toast("守护只在代理运行时起作用")
                }
            } else {
                GuardJobService.cancel(this)
            }
            render()
        }

        b.btnA11y.setOnClickListener {
            Guard.openAccessibility(this)
            toast("在列表里找到「Zenith 后台守护」打开")
        }
        b.btnNls.setOnClickListener {
            Guard.openNotificationAccess(this)
            toast("勾选「Zenith 后台守护（通知唤醒）」")
        }
        b.btnBattery.setOnClickListener { Guard.requestBatteryWhitelist(this) }
        b.btnAuto.setOnClickListener {
            Guard.openAutoStart(this)
            toast(Guard.manualHint())
        }

        b.btnCheck.setOnClickListener {
            val age = GuardState.beatAgeMs(this)
            if (age <= Revive.STALE_MS) {
                toast("心跳正常：${age / 1000} 秒前")
            } else if (!Revive.shouldRun(this)) {
                toast("代理没在跑（或保活开关关着），看门狗不会动手")
            } else {
                GuardState.log(this, "手动自检：心跳超时，请求拉起")
                Revive.tryRevive(this, "manual")
                toast("已请求拉起，看日志")
            }
            render()
        }

        b.btnClearLog.setOnClickListener {
            GuardState.clearLogs(this)
            render()
        }

        b.tvManual.text = Guard.manualHint()
    }

    override fun onResume() {
        super.onResume()
        bound = true
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        bound = false
        handler.removeCallbacks(tick)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun render() {
        val ok = ContextCompat.getColor(this, R.color.ok)
        val warn = ContextCompat.getColor(this, R.color.warn)
        val dim = ContextCompat.getColor(this, R.color.text_dim)

        val proc = Guard.guardProcessAlive(this)
        b.tvGuardProc.text = "守护进程：${if (proc) "在跑（:guard）" else "没在跑"}"
        b.tvGuardProc.setTextColor(if (proc) ok else warn)

        val age = GuardState.beatAgeMs(this)
        b.tvBeat.text = "主进程心跳：${Guard.heartbeatText(this)}"
        b.tvBeat.setTextColor(
            when {
                age == Long.MAX_VALUE -> dim
                age > Revive.STALE_MS -> warn
                else -> ok
            }
        )

        val want = GuardState.wantRun(this)
        val stopped = GuardState.isUserStopped(this)
        b.tvWant.text = when {
            !GuardState.isEnabled(this) -> "期望运行：${if (want) "在跑" else "没跑"}（守护已关）"
            stopped -> "期望运行：没跑（你亲手停过，不会自启）"
            want -> "期望运行：在跑，被杀会自动拉起"
            else -> "期望运行：没跑，守护待命"
        }

        val a11y = Guard.accessibilityOn(this)
        b.tvA11y.text = if (a11y) "已开启" else "未开启 · 没有它，守护进程优先级托不住"
        b.tvA11y.setTextColor(if (a11y) ok else warn)
        b.btnA11y.text = if (a11y) "已开启" else "去开启"

        val nls = Guard.notificationAccessOn(this)
        b.tvNls.text = if (nls) "已开启" else "未开启 · 建议开，等于多一个唤醒源"
        b.tvNls.setTextColor(if (nls) ok else dim)
        b.btnNls.text = if (nls) "已开启" else "去开启"

        val batt = Guard.batteryWhitelisted(this)
        b.tvBattery.text = if (batt) "已在白名单" else "未加入 · 会被省电策略掐"
        b.tvBattery.setTextColor(if (batt) ok else warn)
        b.btnBattery.text = if (batt) "已加入" else "去加入"

        b.tvAuto.text = if (batt) "白名单已加，自启动可能还需要单独放行" else "国产 ROM 需手动放行"
        b.tvAuto.setTextColor(dim)

        val logs = GuardState.logs(this, 40)
        b.tvLog.text = if (logs.isEmpty()) "还没有日志。代理跑起来之后这里会有记录。" else logs.joinToString("\n")
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
