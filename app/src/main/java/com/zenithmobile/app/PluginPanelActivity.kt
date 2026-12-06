package com.zenithmobile.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.zenithmobile.app.databinding.ActivityPluginPanelBinding
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 插件面板（规范 v1 的渲染端）。
 *
 * 插件在 `zenithproxy.plugin.json` 里写一段 `panel`，这里按 schema 生成原生控件：
 *  - 没有 `api`：走 L1 文件通道，值写进 `plugins/<id>/panel.json`；
 *  - 有 `api`：走 L2 HTTP 通道，值直接下发给插件，实时状态和日志也来自接口。
 *
 * 坏字段在解析阶段就被丢掉了，这里只负责画和写。
 */
class PluginPanelActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ID = "plugin_id"
        fun open(ctx: Context, pluginId: String) {
            ctx.startActivity(Intent(ctx, PluginPanelActivity::class.java)
                .putExtra(EXTRA_ID, pluginId))
        }
    }

    private lateinit var b: ActivityPluginPanelBinding
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    private var pluginId: String = ""
    private var spec: PluginPanels.Spec? = null
    private var api: PanelApi? = null
    private var store: PanelStore? = null
    private var values: JSONObject = JSONObject()
    private var stats: JSONObject = JSONObject()
    private var readOnly = false
    private var live = false

    /** 需要随 /ui/state 更新的只读控件 */
    private val statViews = LinkedHashMap<String, TextView>()
    /** 日志控件 → (行数, 数据源) */
    private val logViews = LinkedHashMap<String, Pair<Int, String?>>()

    private val poll = object : Runnable {
        override fun run() {
            if (!live) return
            pullState()
            ui.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityPluginPanelBinding.inflate(layoutInflater)
        setContentView(b.root)
        SystemBars.apply(this)

        b.btnBack.setOnClickListener { finish() }
        b.btnPanelReload.setOnClickListener { reload() }
        b.tvPanelStatus.setOnClickListener { reload() }

        pluginId = intent.getStringExtra(EXTRA_ID).orEmpty()
        if (pluginId.isEmpty()) {
            toast("没有指定插件")
            finish()
            return
        }
        load()
    }

    override fun onDestroy() {
        live = false
        ui.removeCallbacksAndMessages(null)
        io.shutdownNow()
        super.onDestroy()
    }

    // ---------------- 加载 ----------------

    private fun load() {
        b.tvPanelTitle.text = "读取中…"
        io.execute {
            val info = Plugins.list(this).firstOrNull { it.id == pluginId }
            val raw = info?.panel
            if (info == null || raw == null) {
                onUi {
                    b.tvPanelTitle.text = "插件面板"
                    status("这个插件没有面板（或者已经被删掉了）。")
                    finish()
                }
                return@execute
            }
            val parsed = PluginPanels.parse(raw)
            if (parsed == null) {
                onUi {
                    b.tvPanelTitle.text = info.name.ifEmpty { info.id }
                    status("面板描述写得不完整，App 没法渲染。让作者检查 panel.spec / title / schema。")
                }
                return@execute
            }
            spec = parsed

            // 插件自己的目录：plugins/<id>/，路径里不许出现 ..
            val safeId = info.id.replace(Regex("""[^A-Za-z0-9_.\-]"""), "_")
            require(!safeId.contains("..")) { "插件 id 不合法" }
            val dir = File(Plugins.dir(this), safeId).apply { mkdirs() }

            readOnly = !parsed.readable
            var err: String? = null

            if (parsed.api != null) {
                val a = PanelApi(parsed.api, dir)
                api = a
                val r = a.prepare().mapCatching { a.login().getOrThrow() }
                    .mapCatching { a.state().getOrThrow() }
                if (r.isSuccess) {
                    val o = r.getOrThrow()
                    values = o.optJSONObject("values") ?: JSONObject()
                    stats = o.optJSONObject("stats") ?: JSONObject()
                    live = true
                } else {
                    err = r.exceptionOrNull()?.message
                    readOnly = true
                }
            } else {
                val s = PanelStore(dir, parsed.stateFile)
                store = s
                runCatching { s.ensureDefaults(parsed.fields) }
                values = s.load()
            }

            onUi {
                b.tvPanelTitle.text = parsed.title
                b.tvPanelDesc.text = parsed.desc.orEmpty()
                b.tvPanelDesc.visibility = if (parsed.desc.isNullOrEmpty()) View.GONE else View.VISIBLE
                if (!parsed.readable) {
                    status("这个面板用了更新的规范（spec ${parsed.spec}），当前 App 只支持到 " +
                        "${PluginPanels.SUPPORTED_SPEC}。\n内容按只读显示，升级 App 后可以编辑。")
                } else if (err != null) {
                    status("$err\n\n面板先按只读显示。代理起来以后点「刷新」。")
                } else {
                    b.tvPanelStatus.visibility = View.GONE
                }
                render()
                if (live) ui.postDelayed(poll, 1500)
            }
        }
    }

    private fun reload() {
        live = false
        ui.removeCallbacksAndMessages(null)
        statViews.clear()
        logViews.clear()
        api = null
        store = null
        b.panelBox.removeAllViews()
        load()
    }

    // ---------------- 渲染 ----------------

    private fun render() {
        val s = spec ?: return
        b.panelBox.removeAllViews()
        statViews.clear()
        logViews.clear()

        var host: LinearLayout = b.panelBox
        val advanced = ArrayList<PluginPanels.Field>()

        for (f in s.fields) {
            if (f.advanced) {
                advanced.add(f)
                continue
            }
            if (f.type == "group") {
                host = addGroup(host, f)
                continue
            }
            addField(host, f)
        }

        if (advanced.isNotEmpty()) {
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val t = TextView(this).apply {
                text = "高级设置（${advanced.size}）"
                setTextColor(getColor(R.color.text_dim))
                textSize = 12f
                setPadding(dp(4), dp(12), dp(4), dp(6))
                setOnClickListener {
                    box.visibility = if (box.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                }
            }
            box.addView(t)
            advanced.forEach { addField(box, it) }
            b.panelBox.addView(box)
        }

        // 页脚：不支持的类型 + 通道说明
        val foot = buildString {
            if (s.skipped > 0) append("有 ${s.skipped} 个控件当前 App 不支持，已隐藏。\n")
            if (s.api != null) {
                append("数据通道：插件接口（${s.api.base}），改完立刻生效。")
            } else {
                append("数据通道：panel.json（插件自己读这个文件），改完保存即可。")
            }
            if (readOnly) append("\n现在是只读状态。")
        }
        b.tvPanelFooter.text = foot
        b.tvPanelFooter.visibility = View.VISIBLE
    }

    private fun addGroup(parent: LinearLayout, f: PluginPanels.Field): LinearLayout {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(14), 0, 0)
        }
        val title = TextView(this).apply {
            text = f.label
            setTextColor(getColor(R.color.text))
            textSize = 12f
            letterSpacing = 0.08f
            setPadding(0, 0, 0, dp(6))
        }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (f.collapsed) body.visibility = View.GONE
        title.setOnClickListener {
            body.visibility = if (body.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        wrap.addView(title)
        wrap.addView(body)
        parent.addView(wrap)
        return body
    }

    private fun addField(parent: LinearLayout, f: PluginPanels.Field) {
        when (f.type) {
            "switch" -> addSwitch(parent, f)
            "number" -> addNumber(parent, f)
            "slider" -> addSlider(parent, f)
            "text" -> addText(parent, f, secret = false)
            "secret" -> addText(parent, f, secret = true)
            "select" -> addChoice(parent, f, multi = false)
            "multiselect" -> addChoice(parent, f, multi = true)
            "button" -> addButton(parent, f)
            "stat" -> addStat(parent, f)
            "log" -> addLog(parent, f)
        }
    }

    /** 每张卡片共用的外壳：标题 + 控件 + 说明。 */
    private fun card(parent: LinearLayout, f: PluginPanels.Field): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getDrawable(R.drawable.bg_card)
            setPadding(dp(14), dp(11), dp(14), dp(11))
        }
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
        parent.addView(c, lp)
        if (!f.help.isNullOrEmpty()) {
            c.addView(TextView(this).apply {
                text = f.help
                setTextColor(getColor(R.color.text_dim))
                textSize = 10.5f
                setPadding(0, dp(4), 0, 0)
            })
        }
        return c
    }

    private fun labelRow(c: LinearLayout, f: PluginPanels.Field, right: View?) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(TextView(this).apply {
            text = f.label
            setTextColor(getColor(R.color.text))
            textSize = 14f
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (right != null) row.addView(right)
        c.addView(row)
    }

    private fun addSwitch(parent: LinearLayout, f: PluginPanels.Field) {
        val c = card(parent, f)
        val sw = MaterialSwitch(this).apply {
            isChecked = boolOf(f.key)
            isEnabled = !readOnly
        }
        labelRow(c, f, sw)
        // help 应该在标题下面，重排一下
        c.removeAllViews()
        labelRow(c, f, sw)
        if (!f.help.isNullOrEmpty()) {
            c.addView(TextView(this).apply {
                text = f.help
                setTextColor(getColor(R.color.text_dim))
                textSize = 10.5f
                setPadding(0, dp(3), 0, 0)
            })
        }
        sw.setOnCheckedChangeListener { _, on -> commit(f, on) }
    }

    private fun addNumber(parent: LinearLayout, f: PluginPanels.Field) {
        val c = card(parent, f)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(TextView(this).apply {
            text = f.label
            setTextColor(getColor(R.color.text))
            textSize = 14f
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val et = EditText(this).apply {
            inputType = if (isIntStep(f)) InputType.TYPE_CLASS_NUMBER or
                InputType.TYPE_NUMBER_FLAG_SIGNED
            else InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or
                InputType.TYPE_NUMBER_FLAG_SIGNED
            setText(numberOf(f.key).let { if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString() })
            setTextColor(getColor(R.color.text))
            textSize = 14f
            gravity = Gravity.END
            isEnabled = !readOnly
            setBackgroundResource(R.drawable.bg_input)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            imeOptions = EditorInfo.IME_ACTION_DONE
            minWidth = dp(90)
        }
        row.addView(et)
        if (!f.unit.isNullOrEmpty()) {
            row.addView(TextView(this).apply {
                text = f.unit
                setTextColor(getColor(R.color.text_dim))
                textSize = 12f
                setPadding(dp(6), 0, 0, 0)
            })
        }
        c.addView(row)

        fun submit() {
            if (readOnly) return
            val v = et.text.toString().toDoubleOrNull() ?: return
            val lo = f.min
            val hi = f.max
            if ((lo != null && v < lo) || (hi != null && v > hi)) {
                toast("范围是 ${fmt(lo)} ~ ${fmt(hi)}")
                return
            }
            commit(f, if (isIntStep(f)) v.roundToInt() else v)
        }
        et.setOnFocusChangeListener { _, has -> if (!has) submit() }
        et.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { submit(); true } else false
        }
    }

    private fun addSlider(parent: LinearLayout, f: PluginPanels.Field) {
        val c = card(parent, f)
        val lo = f.min ?: 0.0
        val hi = f.max ?: 100.0
        val step = (f.step ?: 1.0).let { if (it <= 0.0) 1.0 else it }
        val steps = ((hi - lo) / step).roundToInt().coerceAtLeast(1)

        val valueTv = TextView(this).apply {
            text = fmtValue(numberOf(f.key), f)
            setTextColor(getColor(R.color.accent))
            textSize = 14f
            typeface = android.graphics.Typeface.MONOSPACE
        }
        labelRow(c, f, valueTv)

        val seek = SeekBar(this).apply {
            max = steps
            progress = (((numberOf(f.key) - lo) / step).roundToInt()).coerceIn(0, steps)
            isEnabled = !readOnly
            setPadding(0, dp(4), 0, 0)
        }
        c.addView(seek)

        val ends = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        ends.addView(TextView(this).apply {
            text = fmt(lo)
            setTextColor(getColor(R.color.text_dim))
            textSize = 9.5f
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        ends.addView(TextView(this).apply {
            text = fmt(hi)
            setTextColor(getColor(R.color.text_dim))
            textSize = 9.5f
            gravity = Gravity.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        c.addView(ends)

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                valueTv.text = fmtValue(lo + p * step, f)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                val v = lo + (sb?.progress ?: 0) * step
                commit(f, if (isIntStep(f)) v.roundToInt() else (v * 1000).roundToInt() / 1000.0)
            }
        })
    }

    private fun addText(parent: LinearLayout, f: PluginPanels.Field, secret: Boolean) {
        val c = card(parent, f)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(TextView(this).apply {
            text = f.label
            setTextColor(getColor(R.color.text))
            textSize = 14f
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // secret 走 L1 时 App 不落地密码：只告诉用户去插件那边设
        val secretBlocked = secret && store != null
        val et = EditText(this).apply {
            inputType = if (secret) InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_PASSWORD
            else InputType.TYPE_CLASS_TEXT
            hint = when {
                secretBlocked -> "由插件自己保存"
                !f.placeholder.isNullOrEmpty() -> f.placeholder
                else -> ""
            }
            setText(if (secretBlocked) "" else strOf(f.key))
            setTextColor(getColor(R.color.text))
            textSize = 13.5f
            isEnabled = !readOnly && !secretBlocked
            setBackgroundResource(R.drawable.bg_input)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            imeOptions = EditorInfo.IME_ACTION_DONE
            filters = arrayOf(android.text.InputFilter.LengthFilter(f.maxLen))
        }
        row.addView(et, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.6f))

        if (secret && !secretBlocked) {
            val eye = TextView(this).apply {
                text = "显示"
                setTextColor(getColor(R.color.accent))
                textSize = 11f
                setPadding(dp(10), dp(6), 0, dp(6))
                setOnClickListener {
                    val showing = et.inputType == (InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                    et.inputType = if (showing) {
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    } else {
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    }
                    et.setSelection(et.text.length)
                }
            }
            row.addView(eye)
        }
        c.addView(row)

        et.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {}
        })
        et.setOnFocusChangeListener { _, has -> if (!has && !readOnly && !secretBlocked) commit(f, et.text.toString()) }
        et.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) {
                if (!secretBlocked) commit(f, et.text.toString())
                true
            } else false
        }
        if (secretBlocked) {
            c.addView(TextView(this).apply {
                text = "密码不经过 App 保存。这个插件没有提供接口，所以这里不能改。"
                setTextColor(getColor(R.color.text_dim))
                textSize = 10f
                setPadding(0, dp(5), 0, 0)
            })
        }
    }

    private fun addChoice(parent: LinearLayout, f: PluginPanels.Field, multi: Boolean) {
        val c = card(parent, f)
        val cur = TextView(this).apply {
            text = if (multi) multiSummary(f) else labelOf(f, strOf(f.key))
            setTextColor(getColor(R.color.accent))
            textSize = 13f
            gravity = Gravity.END
        }
        labelRow(c, f, cur)
        c.setOnClickListener {
            if (readOnly) return@setOnClickListener
            if (multi) showMulti(f, cur) else showSingle(f, cur)
        }
    }

    private fun showSingle(f: PluginPanels.Field, tv: TextView) {
        val labels = f.options.map { it.t }.toTypedArray()
        val idx = f.options.indexOfFirst { it.v == strOf(f.key) }.coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(f.label)
            .setSingleChoiceItems(labels, idx) { d, which ->
                d.dismiss()
                val v = f.options[which].v
                tv.text = labelOf(f, v)
                commit(f, v)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showMulti(f: PluginPanels.Field, tv: TextView) {
        val checked = BooleanArray(f.options.size)
        val arr = values.optJSONArray(f.key)
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val v = arr.optString(i)
                val k = f.options.indexOfFirst { it.v == v }
                if (k >= 0) checked[k] = true
            }
        }
        AlertDialog.Builder(this)
            .setTitle(f.label)
            .setMultiChoiceItems(f.options.map { it.t }.toTypedArray(), checked) { _, w, on ->
                checked[w] = on
            }
            .setPositiveButton("保存") { _, _ ->
                val out = JSONArray()
                f.options.forEachIndexed { i, o -> if (checked[i]) out.put(o.v) }
                tv.text = multiText(f, out)
                commit(f, out)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun addButton(parent: LinearLayout, f: PluginPanels.Field) {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2), 0, dp(10))
        }
        parent.addView(c)
        val danger = f.tone == "danger"
        val btn = MaterialButton(this).apply {
            text = f.label
            textSize = 13f
            isAllCaps = false
            cornerRadius = dp(12)
            setTextColor(if (danger) getColor(R.color.err) else getColor(R.color.on_primary))
            if (danger) {
                backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.card))
                strokeWidth = dp(1)
                strokeColor = android.content.res.ColorStateList.valueOf(getColor(R.color.err))
            } else {
                backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.accent))
            }
            isEnabled = !readOnly && api != null
        }
        c.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
        if (!f.help.isNullOrEmpty()) {
            c.addView(TextView(this).apply {
                text = f.help
                setTextColor(getColor(R.color.text_dim))
                textSize = 10f
                setPadding(dp(4), dp(4), 0, 0)
            })
        }
        if (api == null) {
            c.addView(TextView(this).apply {
                text = "这个插件没有提供接口，按钮不起作用。"
                setTextColor(getColor(R.color.text_dim))
                textSize = 10f
                setPadding(dp(4), dp(4), 0, 0)
            })
        }
        btn.setOnClickListener {
            if (readOnly || api == null) return@setOnClickListener
            if (f.confirm) {
                AlertDialog.Builder(this)
                    .setTitle(f.label)
                    .setMessage("确定执行这个操作？")
                    .setPositiveButton("执行") { _, _ -> runAction(f) }
                    .setNegativeButton("取消", null)
                    .show()
            } else {
                runAction(f)
            }
        }
    }

    private fun runAction(f: PluginPanels.Field) {
        btnBusy(true)
        io.execute {
            val r = api?.action(f.key)
            onUi {
                btnBusy(false)
                val err = r?.exceptionOrNull()
                if (err != null) {
                    toast(err.message ?: "操作失败")
                } else {
                    val msg = r?.getOrNull()?.optString("message").orEmpty()
                    toast(msg.ifEmpty { "已执行" })
                    pullState()
                }
            }
        }
    }

    private var busy = false
    private fun btnBusy(on: Boolean) {
        busy = on
        if (on) b.tvPanelStatus.visibility = View.VISIBLE
    }

    private fun addStat(parent: LinearLayout, f: PluginPanels.Field) {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = getDrawable(R.drawable.bg_card)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
        parent.addView(c, lp)

        c.addView(TextView(this).apply {
            text = f.label
            setTextColor(getColor(R.color.text_dim))
            textSize = 11.5f
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val v = TextView(this).apply {
            text = statText(f)
            setTextColor(getColor(R.color.text))
            textSize = 16f
            typeface = android.graphics.Typeface.MONOSPACE
            gravity = Gravity.END
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        c.addView(v)
        statViews[f.key] = v
    }

    private fun addLog(parent: LinearLayout, f: PluginPanels.Field) {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getDrawable(R.drawable.bg_card)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
        parent.addView(c, lp)

        c.addView(TextView(this).apply {
            text = f.label
            setTextColor(getColor(R.color.text_dim))
            textSize = 11f
            letterSpacing = 0.06f
            setPadding(0, 0, 0, dp(6))
        })
        val sv = ScrollView(this).apply { isFillViewport = false }
        val body = TextView(this).apply {
            text = "…"
            setTextColor(getColor(R.color.log_text))
            textSize = 10f
            typeface = android.graphics.Typeface.MONOSPACE
            setLineSpacing(dp(2).toFloat(), 1f)
            setTextIsSelectable(true)
        }
        sv.addView(body)
        sv.tag = "log_${f.key}"
        c.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150)))
        logViews[f.key] = f.lines to f.source
        if (api == null) {
            body.text = "日志需要插件提供接口（api.log），这个插件没有。"
        }
    }

    // ---------------- 值 ----------------

    private fun boolOf(key: String): Boolean {
        val v = values.opt(key)
        return when (v) {
            is Boolean -> v
            is String -> v == "true" || v == "1"
            is Number -> v.toInt() != 0
            else -> false
        }
    }

    private fun numberOf(key: String): Double {
        val v = values.opt(key)
        return when (v) {
            is Number -> v.toDouble()
            is String -> v.toDoubleOrNull() ?: 0.0
            else -> 0.0
        }
    }

    private fun strOf(key: String): String {
        val v = values.opt(key)
        return if (v == null || v == JSONObject.NULL) "" else v.toString()
    }

    private fun labelOf(f: PluginPanels.Field, v: String): String =
        f.options.firstOrNull { it.v == v }?.t ?: v

    private fun multiSummary(f: PluginPanels.Field): String {
        val arr = values.optJSONArray(f.key) ?: return "未选择"
        return multiText(f, arr)
    }

    private fun multiText(f: PluginPanels.Field, arr: JSONArray): String {
        if (arr.length() == 0) return "未选择"
        val names = (0 until arr.length()).map { labelOf(f, arr.optString(it)) }
        return if (names.size <= 2) names.joinToString("、") else "${names.size} 项"
    }

    private fun statText(f: PluginPanels.Field): String {
        val raw = stats.opt(f.key) ?: values.opt(f.key)
        if (raw == null || raw == JSONObject.NULL) return "—"
        val body = when (val v = raw) {
            is Number -> {
                val d = v.toDouble()
                if (abs(d - d.toLong()) < 1e-9) d.toLong().toString() else String.format("%.1f", d)
            }
            else -> v.toString()
        }
        val unit = f.unit.orEmpty()
        return when (f.format) {
            "percent" -> "$body%"
            "duration" -> body
            else -> if (unit.isEmpty()) body else "$body $unit"
        }
    }

    private fun commit(f: PluginPanels.Field, v: Any?) {
        if (readOnly) return
        if (api != null) {
            io.execute {
                val r = api!!.set(f.key, v)
                onUi {
                    val err = r.exceptionOrNull()
                    if (err != null) {
                        toast(err.message ?: "写入失败")
                    } else {
                        val o = r.getOrNull()
                        val vals = o?.optJSONObject("values")
                        if (vals != null) {
                            values = vals
                            refreshStats()
                        }
                    }
                }
            }
        } else {
            val s = store ?: return
            io.execute {
                val r = s.set(f.key, v)
                onUi {
                    val err = r.exceptionOrNull()
                    if (err != null) {
                        toast("写入失败：${err.message}")
                    } else {
                        values = s.load()
                        refreshStats()
                    }
                }
            }
        }
    }

    // ---------------- L2 轮询 ----------------

    private fun pullState() {
        val a = api ?: return
        io.execute {
            val r = a.state()
            val logs = HashMap<String, List<String>>()
            logViews.forEach { (_, cfg) ->
                a.log(cfg.first, cfg.second).getOrNull()?.let { logs["${cfg.first}|${cfg.second}"] = it }
            }
            onUi {
                r.getOrNull()?.let { o ->
                    o.optJSONObject("values")?.let { values = it }
                    o.optJSONObject("stats")?.let { stats = it }
                    refreshStats()
                }
                logViews.forEach { (key, cfg) ->
                    val lines = logs["${cfg.first}|${cfg.second}"] ?: return@forEach
                    updateLog(key, lines)
                }
                if (r.isFailure) {
                    status(r.exceptionOrNull()?.message ?: "接口断了")
                }
            }
        }
    }

    private fun refreshStats() {
        statViews.forEach { (key, tv) ->
            val f = spec?.fields?.firstOrNull { it.key == key } ?: return@forEach
            tv.text = statText(f)
        }
    }

    private fun updateLog(key: String, lines: List<String>) {
        val sv = b.panelBox.findViewWithTag<ScrollView>("log_$key")
        val tv = sv?.getChildAt(0) as? TextView ?: return
        val keep = logViews[key]?.first ?: 100
        val tail = if (lines.size > keep) lines.subList(lines.size - keep, lines.size) else lines
        tv.text = if (tail.isEmpty()) "（空）" else tail.joinToString("\n")
    }

    // ---------------- 小工具 ----------------

    private fun isIntStep(f: PluginPanels.Field): Boolean {
        val s = f.step
        return s == null || abs(s - s.toLong()) < 1e-9
    }

    private fun fmt(d: Double?): String {
        if (d == null) return "—"
        return if (abs(d - d.toLong()) < 1e-9) d.toLong().toString() else String.format("%.1f", d)
    }

    private fun fmtValue(d: Double, f: PluginPanels.Field): String {
        val body = if (isIntStep(f)) d.roundToInt().toString() else String.format("%.2f", d)
        return f.unit?.let { "$body $it" } ?: body
    }

    private fun status(msg: String) {
        b.tvPanelStatus.text = msg
        b.tvPanelStatus.visibility = View.VISIBLE
    }

    private fun onUi(block: () -> Unit) {
        if (isFinishing || isDestroyed) return
        ui.post { if (!isFinishing && !isDestroyed) block() }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()
}
