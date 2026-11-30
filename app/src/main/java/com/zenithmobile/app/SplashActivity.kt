package com.zenithmobile.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * 启动页：用 Compose 重写原来的 SplashLogoView 时间轴。
 * 简化为：品牌文字淡入上浮 + 一个光点扩散，1.4 秒后进入主页。
 * ★ reduceMotion 时直接跳转；★ 2600ms 兜底；★ go() 幂等。
 */
class SplashActivity : ComponentActivity() {

    private var jumped = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Prefs.reduceMotion) { go(); return }

        setContent {
            LaunchedEffect(Unit) {
                delay(1400)
                go()
            }
            SplashContent()
        }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ go() }, 2600)
    }

    private fun go() {
        if (jumped || isFinishing || isDestroyed) return
        jumped = true
        startActivity(Intent(this, MainActivity::class.java).apply {
            putExtra("intro", true)
        })
        overridePendingTransition(android.R.anim.fade_in, 0)
        finish()
    }

}

@Composable
private fun SplashContent() {
    val alpha = remember { Animatable(0f) }
    val offsetY = remember { Animatable(40f) }
    val pulse = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.coroutineScope {
            launch {
                alpha.animateTo(1f, tween(700, delayMillis = 200))
                offsetY.animateTo(0f, tween(700, delayMillis = 200))
            }
            launch { pulse.animateTo(1f, tween(1400)) }
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0F14)),
        contentAlignment = Alignment.Center
    ) {
        // 扩散脉冲圈
        Canvas(Modifier.fillMaxSize()) {
            val r = pulse.value * size.minDimension * 0.6f
            drawCircle(Color(0xFF25D0C0).copy(alpha = (1f - pulse.value) * 0.25f), radius = r, center = center)
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.graphicsLayer {
                this.alpha = alpha.value
                translationY = offsetY.value
            }
        ) {
            Text(
                "ZENITH MOBILE", fontSize = 28.sp, fontWeight = FontWeight.Bold,
                letterSpacing = 4.sp, color = Color(0xFFE6EDF3)
            )
            Text(
                "MC PROXY · ON ANDROID", fontSize = 11.sp, letterSpacing = 3.sp,
                color = Color(0xFF7F8C99)
            )
        }
    }
}
