package com.zenithmobile.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.zenithmobile.app.databinding.ActivityPublicBinding

/**
 * 公网访问说明页。
 *
 * 没有直接内置穿透客户端，理由写在页面上（账号绑定、二进制过期、多一个常驻进程）。
 * 这里只做两件能立刻帮上忙的事：把本地地址复制走、把注册页打开。
 */
class PublicActivity : AppCompatActivity() {

    private lateinit var b: ActivityPublicBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityPublicBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.btnBack.setOnClickListener { finish() }

        b.btnCopyAddr.setOnClickListener {
            val addr = "localhost:${Prefs.bindPort}"
            val cm = getSystemService(android.content.ClipboardManager::class.java)
            cm.setPrimaryClip(android.content.ClipData.newPlainText("local address", addr))
            toast("已复制 $addr")
        }

        b.btnOpenFrp.setOnClickListener {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.natfrp.com/")))
            }.onFailure { toast("没有可用的浏览器") }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
