package com.zenithmobile.app

import android.app.ProgressDialog
import android.os.Bundle
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.chip.Chip
import com.zenithmobile.app.databinding.ActivitySettingsBinding
import java.util.concurrent.Executors

class SettingsActivity : AppCompatActivity() {

    private lateinit var b: ActivitySettingsBinding
    private val io = Executors.newSingleThreadExecutor()
    private var loading = true

    private val accountTypes = listOf("device_code" to "微软正版 · 设备码登录",
        "msa" to "微软正版 · 邮箱密码", "offline" to "离线 / 盗版服账号")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.btnBack.setOnClickListener { finish() }

        loadValues()
        setupSpinners()
        setupPresets()
        setupLoginCmdPresets()
        bindListeners()
        renderPreview()
        refreshOfflineBox()
        loading = false
    }

    override fun onResume() {
        super.onResume()
        renderNetHint()
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    /** 端口旁边直接告诉用户「别人该填什么」，不用自己算 IP */
    private fun renderNetHint() {
        if (!::b.isInitialized) return
        val port = b.etBindPort.text?.toString()?.toIntOrNull() ?: Prefs.bindPort
        val rows = NetInfo.connectable()
        b.tvNetHint.text = if (rows.isEmpty()) {
            "手机自己玩：localhost:$port\n其它设备：只检测到移动数据，连不上"
        } else {
            "手机自己玩：localhost:$port\n其它设备按连接方式选一行：\n" +
                NetInfo.addressRows(port, NetInfo.activeIfaceName(this)).joinToString("\n") { "  $it" }
        }
    }

    /** 「离线兼容模式」只对离线账号有意义，正版账号直接藏起来 */
    private fun refreshOfflineBox() {
        val type = accountTypes.getOrNull(b.spAccount.selectedItemPosition)?.first
            ?: Prefs.accountType
        b.boxOfflineCompat.visibility =
            if (type.equals("offline", true)) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun loadValues() {
        b.etHost.setText(Prefs.serverHost)
        b.etPort.setText(Prefs.serverPort.toString())
        b.etBindPort.setText(Prefs.bindPort.toString())
        b.etProtocol.setText(Prefs.protocolVersion.toString())
        b.etUsername.setText(Prefs.username)
        b.etServerPassword.setText(Prefs.serverPassword)
        b.etLoginCmd.setText(Prefs.loginCmdTemplate)
        b.swAutoLogin.isChecked = Prefs.autoLoginEnabled
        b.swOfflineCompat.isChecked = Prefs.offlineCompat
        b.etHeap.setText(Prefs.maxHeapMb.toString())
        b.swAuto.isChecked = Prefs.autoProtocol
        b.swDisable2b2t.isChecked = Prefs.disableViaOn2b2t
        b.swAutoConnect.isChecked = Prefs.autoConnect
        b.swAllowOffline.isChecked = Prefs.allowOfflineClients
        b.swAwake.isChecked = Prefs.keepAwake
        b.etProtocol.isEnabled = !Prefs.autoProtocol
    }

    private fun setupSpinners() {
        b.spVersion.adapter = spinnerAdapter(McVersions.DISPLAY)
        b.spVersion.setSelection(McVersions.indexOf(Prefs.targetVersion))

        b.spChannel.adapter = spinnerAdapter(McVersions.CHANNELS)
        b.spChannel.setSelection(
            McVersions.CHANNELS.indexOf(Prefs.releaseChannel).coerceAtLeast(0)
        )

        b.spAccount.adapter = spinnerAdapter(accountTypes.map { it.second })
        b.spAccount.setSelection(
            accountTypes.indexOfFirst { it.first == Prefs.accountType }.coerceAtLeast(0)
        )

        b.spAccount.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
                refreshOfflineBox()
                if (loading) return
                // 切到离线时，如果指令模板还是空的，就把最常见的 /login 填回去
                if (accountTypes[pos].first == "offline" && b.etLoginCmd.text.isNullOrBlank()) {
                    b.etLoginCmd.setText("/login {password}")
                }
            }

            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        b.spVersion.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
                val picked = McVersions.nameAt(pos)
                if (loading || picked == Prefs.targetVersion) return
                applyVersion(picked)
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    /**
     * 核心兼容逻辑：选 1.21.4 → 交给 ViaVersion 自动识别；
     * 选其它版本 → 自动写死 autoProtocolVersion=false + protocolVersion=<表里的值>，
     * 等价于官方说的"手改配置文件的 viaversion 块"。
     */
    private fun applyVersion(version: String) {
        val proto = McVersions.protocolOf(version)
        if (McVersions.isNative(version)) {
            b.swAuto.isChecked = true
            b.etProtocol.isEnabled = false
            if (proto != null) b.etProtocol.setText(proto.toString())
            toast("$version 是原生版本，已切回自动识别")
        } else {
            b.swAuto.isChecked = false
            b.etProtocol.isEnabled = true
            if (proto != null) {
                b.etProtocol.setText(proto.toString())
                toast("已自动写入 protocolVersion=$proto（$version）")
            } else {
                toast("这个版本没有内置协议号，请手动填")
            }
        }
        // 26.x 换 26.3 的构建更稳，顺手把通道也切了
        val wantChannel = McVersions.suggestChannel(version)
        if (Prefs.releaseChannel != wantChannel) {
            val idx = McVersions.CHANNELS.indexOf(wantChannel)
            if (idx >= 0) b.spChannel.setSelection(idx)
        }
        renderPreview()
    }

    private fun setupPresets() {
        val presets = listOf(
            "2b2t.org" to "2b2t 主服（北美）",
            "2b2t.xin" to "2b2t.xin（国内）",
            "3c3u.org" to "3c3u（国内）"
        )
        presets.forEach { (host, label) ->
            val chip = Chip(this).apply {
                text = label
                isCheckable = false
                setTextColor(getColor(R.color.text))
                chipBackgroundColor = android.content.res.ColorStateList.valueOf(
                    getColor(R.color.card_stroke)
                )
                setOnClickListener {
                    b.etHost.setText(host)
                    b.etPort.setText("25565")
                    renderPreview()
                }
            }
            b.chipPresets.addView(chip)
        }
    }

    /**
     * 登录指令预设。国内离线服就那几种写法，点一下直接换掉输入框，
     * 省得用户自己猜 `/login`、`/l`、`/register` 哪个才是对的。
     */
    private fun setupLoginCmdPresets() {
        val presets = listOf(
            "/login {password}" to "/login",
            "/l {password}" to "/l",
            "/register {password} {password}" to "/register",
            "/login {password}\n/register {password} {password}" to "先注册再登录"
        )
        presets.forEach { (tpl, label) ->
            val chip = Chip(this).apply {
                text = label
                isCheckable = false
                setTextColor(getColor(R.color.text))
                chipBackgroundColor = android.content.res.ColorStateList.valueOf(
                    getColor(R.color.card_stroke)
                )
                setOnClickListener {
                    b.etLoginCmd.setText(tpl)
                    b.etLoginCmd.setSelection(tpl.length)
                }
            }
            b.chipLoginCmd.addView(chip)
        }
        val custom = Chip(this).apply {
            text = "其他 / 自定义"
            isCheckable = false
            setTextColor(getColor(R.color.text))
            chipBackgroundColor = android.content.res.ColorStateList.valueOf(
                getColor(R.color.card_stroke)
            )
            setOnClickListener {
                b.etLoginCmd.setText("")
                b.etLoginCmd.requestFocus()
                b.etLoginCmd.setSelection(0)
                toast("直接在框里写你的登录指令，{password} 会替换成上面的密码")
            }
        }
        b.chipLoginCmd.addView(custom)

        val clear = Chip(this).apply {
            text = "不要自动登录"
            isCheckable = false
            setTextColor(getColor(R.color.text))
            chipBackgroundColor = android.content.res.ColorStateList.valueOf(
                getColor(R.color.card_stroke)
            )
            setOnClickListener {
                b.etLoginCmd.setText("")
                b.swAutoLogin.isChecked = false
            }
        }
        b.chipLoginCmd.addView(clear)
    }

    private fun bindListeners() {
        b.swAuto.setOnCheckedChangeListener { _, checked ->
            b.etProtocol.isEnabled = !checked
            renderPreview()
        }
        b.swDisable2b2t.setOnCheckedChangeListener { _, _ -> renderPreview() }
        b.btnSave.setOnClickListener { save() }

        b.etBindPort.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) = renderNetHint()
        })

        b.btnChannel.setOnClickListener {
            val channel = McVersions.CHANNELS[b.spChannel.selectedItemPosition]
            downloadChannel(channel)
        }
        b.btnRestoreJar.setOnClickListener {
            if (Bootstrap.restoreBundledJar(this)) {
                Prefs.releaseChannel = "java.1.21.4"
                Prefs.channelVersion = "3.8.2+java.1.21.4"
                ConfigRepo.writeLaunchConfig(this)
                toast("已恢复内置 1.21.4 jar")
                renderPreview()
            } else {
                toast("恢复失败")
            }
        }
    }

    private fun downloadChannel(channel: String) {
        val dlg = ProgressDialog(this).apply {
            setMessage("查询 $channel 最新构建…")
            setCancelable(false)
            show()
        }
        io.execute {
            val rel = JarUpdater.latestForChannel(channel)
            if (rel == null) {
                runOnUiThread { dlg.dismiss(); toast("没找到 $channel 的发布（可能已下线）") }
                return@execute
            }
            runOnUiThread { dlg.setMessage("下载 ${rel.tag} …") }
            val r = JarUpdater.download(this, rel) { pct ->
                runOnUiThread { dlg.setMessage("下载 ${rel.tag} … $pct%") }
            }
            runOnUiThread {
                dlg.dismiss()
                if (r.isSuccess) {
                    toast("已切换到 ${rel.tag}")
                    renderPreview()
                } else {
                    toast("下载失败：${r.exceptionOrNull()?.message}")
                }
            }
        }
    }

    private fun save() {
        val host = b.etHost.text?.toString()?.trim().orEmpty()
        val port = b.etPort.text?.toString()?.toIntOrNull()
        val bindPort = b.etBindPort.text?.toString()?.toIntOrNull()
        val proto = b.etProtocol.text?.toString()?.toIntOrNull()
        val heap = b.etHeap.text?.toString()?.toIntOrNull()

        if (host.isEmpty()) return toast("服务器地址不能为空")
        if (port == null || port !in 1..65535) return toast("服务器端口不合法")
        if (bindPort == null || bindPort !in 1..65535) return toast("监听端口不合法")
        if (!b.swAuto.isChecked && (proto == null || proto < 1)) return toast("protocolVersion 不合法")
        if (heap == null || heap !in 192..2048) return toast("堆内存建议 192~2048 MB")

        // 离线登录必须有 ID，否则代理会卡在认证（日志只有一句 profile 204）
        if (accountTypes[b.spAccount.selectedItemPosition].first == "offline" &&
            b.etUsername.text?.toString().isNullOrBlank()
        ) {
            return toast("离线登录要填游戏 ID，否则连不上")
        }

        val version = McVersions.nameAt(b.spVersion.selectedItemPosition)
        val password = b.etServerPassword.text?.toString().orEmpty()
        val loginTpl = b.etLoginCmd.text?.toString()?.trim().orEmpty()

        Prefs.serverHost = host
        Prefs.serverPort = port
        Prefs.bindPort = bindPort
        Prefs.targetVersion = version
        Prefs.autoProtocol = b.swAuto.isChecked
        Prefs.protocolVersion = proto ?: (McVersions.protocolOf(version) ?: 769)
        Prefs.disableViaOn2b2t = b.swDisable2b2t.isChecked
        Prefs.accountType = accountTypes[b.spAccount.selectedItemPosition].first
        Prefs.offlineCompat = b.swOfflineCompat.isChecked
        Prefs.username = b.etUsername.text?.toString()?.trim().orEmpty()
        Prefs.serverPassword = password
        Prefs.loginCmdTemplate = loginTpl
        // 指令模板清空了就别再自动发，否则每次进服都会白跑一趟
        Prefs.autoLoginEnabled = b.swAutoLogin.isChecked && loginTpl.isNotEmpty()
        Prefs.maxHeapMb = heap
        Prefs.keepAwake = b.swAwake.isChecked
        Prefs.autoConnect = b.swAutoConnect.isChecked
        Prefs.allowOfflineClients = b.swAllowOffline.isChecked
        AutoLogin.reset()

        val note = when {
            b.swAutoLogin.isChecked && loginTpl.isEmpty() -> "；登录指令是空的，已关掉自动登录"
            b.swAutoLogin.isChecked && password.isBlank() && loginTpl.contains("{password}") ->
                "；密码没填，{password} 那条会被跳过"
            else -> ""
        }

        val text = ConfigRepo.apply(this)
        renderPreview(text)

        if (ProxyRunner.isAlive) {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("已保存")
                .setMessage("配置写好了，需要重启代理才生效。现在重启吗？$note")
                .setPositiveButton("重启") { _, _ ->
                    ProxyRunner.stop()
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        ProxyService.start(this)
                    }, 2500)
                }
                .setNegativeButton("稍后", null)
                .show()
        } else {
            toast("已保存并写入 config.json$note")
        }
    }

    private fun renderPreview(text: String? = null) {
        val version = McVersions.nameAt(b.spVersion.selectedItemPosition)
        val auto = b.swAuto.isChecked
        val proto = b.etProtocol.text?.toString()?.toIntOrNull() ?: 0
        val disable = b.swDisable2b2t.isChecked
        b.tvViaPreview.text = if (auto) {
            "client.viaversion = { enabled:true, autoProtocolVersion:true }\n// $version 原生，无需锁定协议"
        } else {
            "client.viaversion = {\n  \"enabled\": true,\n  \"disableOn2b2t\": $disable,\n" +
                "  \"autoProtocolVersion\": false,\n  \"protocolVersion\": $proto\n}"
        }
        b.tvPreview.text = text?.take(1200) ?: buildPreview(version, auto, proto)
    }

    private fun buildPreview(version: String, auto: Boolean, proto: Int): String = buildString {
        append("server.bind.port   = ").append(b.etBindPort.text).append('\n')
        append("server.verifyUsers = ").append(!b.swAllowOffline.isChecked).append('\n')
        append("client.server      = ").append(b.etHost.text).append(':').append(b.etPort.text).append('\n')
        append("client.autoConnect = ").append(b.swAutoConnect.isChecked).append('\n')
        append("client.viaversion.autoProtocolVersion = ").append(auto).append('\n')
        append("client.viaversion.protocolVersion     = ").append(proto)
        append("   // ").append(version).append('\n')
        append("launch_config.release_channel = ")
            .append(McVersions.CHANNELS.getOrElse(b.spChannel.selectedItemPosition) { Prefs.releaseChannel })
    }

    private fun spinnerAdapter(items: List<String>): ArrayAdapter<String> =
        ArrayAdapter(this, R.layout.item_spinner, items).apply {
            setDropDownViewResource(R.layout.item_spinner_dropdown)
        }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
