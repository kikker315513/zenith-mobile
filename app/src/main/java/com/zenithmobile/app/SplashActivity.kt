package com.zenithmobile.app

import android.content.Intent
import android.graphics.Color as AColor
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * 启动页。Zenith 是「天顶」：光点从日蚀般的星球边缘冲上天顶，炸开成四角星，带出名字。
 *
 * 时间轴（毫秒，总长 [TOTAL_MS]）：
 *    0 ~  450  升空：光点以 Ease-Out Expo 冲向天顶；星尘向下视差，镜头像在仰起
 *  450 ~  750  爆发：四角星弹出 + 水平镜头炫光 + 极细冲击波（余波散到 950），地平线被照亮一下
 *  650 ~ 1200  字标：字距由宽收窄 + 淡入，表面掠过一道金属扫光
 * 1080 ~ 1400  副标题上浮淡入
 * 1400 ~ 1600  停留，随后淡入主页
 *
 * ★ 性能：
 *   - 只有一个匀速的时间值，且只在绘制 / 图层阶段读它：全程零重组、零重新布局。
 *     字距动画也是逐字平移图层，不是真的改 letterSpacing（那样每帧都要重排文字）。
 *   - 渐变、路径、线型全部放在 [Scene] 里，按尺寸只建一次；每帧只改透明度和变换。
 *   - 不用模糊、不用 RenderEffect，光晕全靠渐变，低端机和 Android 8 也一样。
 * ★ reduceMotion 时直接跳转；★ 3 秒兜底；★ go() 幂等。
 */
class SplashActivity : ComponentActivity() {

    private var jumped = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Prefs.reduceMotion) { go(); return }

        // 画面固定深色，状态栏图标也要跟着用浅色，否则浅色模式下是黑字压黑底
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT)
        )
        setContent { SplashContent(onDone = ::go) }
        // 兜底：系统把动画时长调成 0 或首帧迟迟不来时，也不会卡在启动页
        Handler(Looper.getMainLooper()).postDelayed({ go() }, 3_000)
    }

    private fun go() {
        if (jumped || isFinishing || isDestroyed) return
        jumped = true
        startActivity(Intent(this, MainActivity::class.java))
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }
}

private const val TOTAL_MS = 1600
private const val WORD = "ZENITH"

/** 爆发时刻：升空结束，星点到顶 */
private const val BURST = 450

private val Night = Color(0xFF0B0F14)      // 与窗口底色 splash_bg 一致，首帧无缝
private val Planet = Color(0xFF04070A)
private val Teal = Color(0xFF25D0C0)
private val DeepTeal = Color(0xFF0C5C6B)
private val Ice = Color(0xFFE6FFFC)        // 青白高光
private val InkDim = Color(0xFF93A1AF)

private val Settle = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

/** 字距收拢：比 Settle 缓，淡入时还看得见它在收 */
private val Gather = CubicBezierEasing(0.25f, 0.7f, 0.3f, 1f)
private val Overshoot = CubicBezierEasing(0.34f, 1.7f, 0.64f, 1f)

/** 标准 Ease-Out Expo：起步极快，尾端贴着终点滑入 */
private fun expoOut(t: Float): Float = if (t >= 1f) 1f else 1f - 2f.pow(-10f * t)

/** 把总时间换算成某一段自己的 0..1 */
private fun seg(ms: Float, from: Int, to: Int): Float =
    ((ms - from) / (to - from)).coerceIn(0f, 1f)

/** 瞬间点亮、随后衰减的脉冲，用于发射和爆发的闪光 */
private fun pulse(ms: Float, at: Int, attack: Int, decay: Int): Float {
    val up = seg(ms, at, at + attack)
    val down = 1f - seg(ms, at + attack, at + attack + decay)
    return up * down * down
}

@Composable
private fun SplashContent(onDone: () -> Unit) {
    val clock = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        // 冷启动头两帧最重（首次组合 + 着色器编译），等它们过去再走表，
        // 否则最关键的升空段会被吃掉一截
        repeat(2) { withFrameNanos { } }
        clock.animateTo(TOTAL_MS.toFloat(), tween(TOTAL_MS, easing = LinearEasing))
        onDone()
    }

    Box(Modifier.fillMaxSize().background(Night), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxSize().drawWithCache {
                val scene = Scene(size, this)
                onDrawBehind { with(scene) { draw(clock.value) } }
            }
        )
        Wordmark { clock.value }
        Text(
            "把 MC 代理装进手机", fontSize = 13.sp, letterSpacing = 2.sp, color = InkDim,
            modifier = Modifier.graphicsLayer {
                val t = seg(clock.value, 1080, 1400)
                alpha = t
                translationY = (80f + 10f * (1f - Settle.transform(t))).dp.toPx()
            }
        )
    }
}

@Composable
private fun Wordmark(ms: () -> Float) {
    // 这是标志不是正文：按 dp 定大小，不随系统字体缩放变形
    val glyph = with(LocalDensity.current) { 36.dp.toSp() }
    val style = remember(glyph) {
        TextStyle(
            brush = Brush.verticalGradient(0.15f to Color(0xFFF4F9FB), 0.62f to Color(0xFFC6D3DC), 0.95f to Color(0xFF8298A8)),
            fontSize = glyph, fontWeight = FontWeight.SemiBold
        )
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .graphicsLayer {
                translationY = 36.dp.toPx()
                // 扫光用 SrcAtop 只染在字上，需要独立图层；只有字标这一小块，开销很低
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithCache {
                val band = 46.dp.toPx()
                val sheen = Brush.linearGradient(
                    0f to Color.Transparent, 0.38f to Teal.copy(alpha = 0.55f), 0.5f to Color.White,
                    0.62f to Teal.copy(alpha = 0.55f), 1f to Color.Transparent,
                    start = Offset(0f, 0f), end = Offset(band, band * 0.36f)
                )
                onDrawWithContent {
                    drawContent()
                    val t = seg(ms(), 900, 1200)
                    if (t > 0f && t < 1f) {
                        translate(left = -band * 1.5f + (size.width + band * 2f) * t) {
                            drawRect(sheen, Offset(-size.width, 0f), Size(size.width * 2f, size.height), blendMode = BlendMode.SrcAtop)
                        }
                    }
                }
            }
            // 字距展开时会超出原宽度，留出余量，不然会被图层边缘裁掉
            .padding(horizontal = 56.dp, vertical = 6.dp)
    ) {
        WORD.forEachIndexed { i, c ->
            Text(
                c.toString(), style = style,
                modifier = Modifier.graphicsLayer {
                    val now = ms()
                    alpha = seg(now, 650, 880)
                    translationX = (i - (WORD.length - 1) / 2f) * 20.dp.toPx() * (1f - Gather.transform(seg(now, 650, 1200)))
                }
            )
        }
    }
}

/** 背景星尘：x、y 为屏幕比例，半径 dp，深度 0..1（越大越近，视差越强） */
private val Dust = floatArrayOf(
    0.12f, 0.08f, 0.9f, 0.7f, 0.31f, 0.15f, 0.6f, 0.3f, 0.78f, 0.05f, 1.1f, 0.9f, 0.90f, 0.19f, 0.6f, 0.3f,
    0.20f, 0.29f, 0.7f, 0.5f, 0.66f, 0.22f, 0.7f, 0.5f, 0.07f, 0.42f, 0.6f, 0.2f, 0.93f, 0.38f, 1.0f, 0.8f,
    0.40f, 0.04f, 0.6f, 0.4f, 0.58f, 0.12f, 0.8f, 0.6f, 0.16f, 0.54f, 0.9f, 0.8f, 0.84f, 0.51f, 0.6f, 0.3f,
    0.27f, 0.39f, 0.5f, 0.2f, 0.73f, 0.33f, 0.5f, 0.2f, 0.04f, 0.23f, 0.7f, 0.5f, 0.97f, 0.62f, 0.7f, 0.5f,
    0.35f, 0.60f, 0.6f, 0.4f, 0.64f, 0.63f, 0.8f, 0.7f, 0.48f, 0.20f, 0.5f, 0.3f, 0.10f, 0.66f, 0.5f, 0.3f,
    0.22f, 0.01f, 0.7f, 0.6f, 0.87f, 0.01f, 0.5f, 0.4f, 0.53f, -0.03f, 1.0f, 0.9f, 0.33f, -0.05f, 0.6f, 0.7f
)

/** 轨道：离地表的高度 dp、线的透明度、卫星起始角（弧度，0 = 正上方）、角速度 */
private val Orbits = floatArrayOf(
    64f, 0.17f, -0.17f, 0.05f, 122f, 0.13f, 0.20f, -0.04f,
    196f, 0.10f, -0.10f, 0.03f, 288f, 0.075f, 0.14f, -0.025f, 400f, 0.055f, -0.19f, 0.02f
)

/** 画面里所有跟尺寸有关、但不随时间变的东西，尺寸确定时建一次 */
private class Scene(size: Size, private val d: Density) {
    private val w = size.width
    private val h = size.height
    private val cx = w / 2f
    private val zenithY = h / 2f - 60.dpx
    private val horizonY = h * 0.80f
    private val r = maxOf(w * 1.35f, h * 0.55f)     // 星球半径
    private val py = horizonY + r                   // 星球圆心
    private val airR = r + 170.dpx                  // 大气层外缘
    private val edge = r / airR                     // 地表在大气渐变里的位置

    private val Int.dpx get() = this * d.density
    private val Float.dpx get() = this * d.density

    /** 大气散射：贴地青白 → 青 → 深青 → 消失，越往外掉得越慢 */
    private val air = Brush.radialGradient(
        0f to Color.Transparent,
        edge - 0.002f to Color.Transparent,
        edge to Ice.copy(alpha = 0.62f),
        lift(0.035f) to Teal.copy(alpha = 0.46f),
        lift(0.13f) to Teal.copy(alpha = 0.22f),
        lift(0.32f) to DeepTeal.copy(alpha = 0.17f),
        lift(0.62f) to DeepTeal.copy(alpha = 0.06f),
        1f to Color.Transparent,
        center = Offset(cx, py), radius = airR
    )
    /** 压暗两侧，让光集中在正中，像日蚀而不是一条等亮的边 */
    private val vignette = Brush.horizontalGradient(
        0f to Night.copy(alpha = 0.88f), 0.30f to Night.copy(alpha = 0.34f), 0.5f to Color.Transparent,
        0.70f to Night.copy(alpha = 0.34f), 1f to Night.copy(alpha = 0.88f)
    )
    private val body = Brush.radialGradient(
        0f to Planet, 1f - 46.dpx / r to Planet, 1f - 8.dpx / r to Color(0xFF08161B), 1f to Color(0xFF0E2D33),
        center = Offset(cx, py), radius = r
    )
    private val rimSoft = rim(Teal)
    private val rimCore = rim(Ice)
    private val strokeWide = Stroke(5.dpx)
    private val strokeMid = Stroke(2.2f.dpx)
    private val strokeCore = Stroke(1.dpx)
    private val hair = Stroke(0.6f.dpx)

    /** 单位光斑：靠缩放变成各种大小的光晕和炫光，不必每帧新建渐变 */
    private val unit = 100f
    private val glowTeal = Brush.radialGradient(
        0f to Teal.copy(alpha = 0.75f), 0.25f to Teal.copy(alpha = 0.32f), 0.6f to DeepTeal.copy(alpha = 0.10f),
        1f to Color.Transparent, center = Offset.Zero, radius = unit
    )
    private val glowIce = Brush.radialGradient(
        0f to Color.White, 0.18f to Ice.copy(alpha = 0.72f), 0.5f to Teal.copy(alpha = 0.20f),
        1f to Color.Transparent, center = Offset.Zero, radius = unit
    )
    private val tailLen = h * 0.30f
    private val tailBrush = Brush.verticalGradient(
        0f to Ice, 0.12f to Teal.copy(alpha = 0.85f), 1f to Color.Transparent, startY = 0f, endY = tailLen
    )

    /** 四角星，单位长度 100，腰收得很紧，尖端才锐利 */
    private val star = Path().apply {
        val s = 60f
        val k = 4.5f
        moveTo(0f, -unit)
        quadraticTo(k, -k, s, 0f); quadraticTo(k, k, 0f, unit)
        quadraticTo(-k, k, -s, 0f); quadraticTo(-k, -k, 0f, -unit)
        close()
    }

    private fun lift(f: Float) = edge + (1f - edge) * f

    private fun rim(c: Color) = Brush.horizontalGradient(
        0f to Color.Transparent, 0.16f to c.copy(alpha = 0.10f), 0.36f to c.copy(alpha = 0.55f), 0.5f to c,
        0.64f to c.copy(alpha = 0.55f), 0.84f to c.copy(alpha = 0.10f), 1f to Color.Transparent,
        startX = 0f, endX = w
    )

    private fun DrawScope.spot(brush: Brush, x: Float, y: Float, rx: Float, ry: Float, alpha: Float) {
        if (alpha <= 0f || rx <= 0f || ry <= 0f) return
        withTransform({
            translate(x, y)
            scale(rx / unit, ry / unit, Offset.Zero)
        }) { drawCircle(brush, unit, Offset.Zero, alpha.coerceAtMost(1f), blendMode = BlendMode.Plus) }
    }

    fun DrawScope.draw(ms: Float) {
        val climb = expoOut(seg(ms, 0, BURST))
        val dawn = seg(ms, 0, 260)
        val launch = pulse(ms, 0, 40, 320)
        val burst = pulse(ms, BURST, 50, 420)

        // ---- 星球、大气、轨道：镜头上仰，整体略微下沉 ----
        translate(top = 16.dpx * climb) {
            val light = (dawn * 0.74f + launch * 0.26f + burst * 0.30f).coerceAtMost(1f)
            val top = horizonY - 172.dpx
            drawCircle(air, airR, Offset(cx, py), alpha = light)
            drawRect(vignette, Offset(0f, top), Size(w, h - top))
            spot(glowTeal, cx, horizonY, w * 0.62f, 120.dpx, light * 0.60f)

            for (i in Orbits.indices step 4) {
                val or = r + Orbits[i].dpx
                val show = seg(ms, 40 + i * 25, 420 + i * 25)
                drawCircle(Ice, or, Offset(cx, py), alpha = Orbits[i + 1] * show, style = hair)
                val a = Orbits[i + 2] + Orbits[i + 3] * ms / 1000f
                drawCircle(Ice, 1.3f.dpx, Offset(cx + sin(a) * or, py - cos(a) * or), alpha = Orbits[i + 1] * 3.2f * show)
            }

            drawCircle(body, r, Offset(cx, py), alpha = seg(ms, 0, 80))   // 先成形，免得大气光透到地表下面
            drawCircle(rimSoft, r, Offset(cx, py), alpha = 0.30f * light, style = strokeWide, blendMode = BlendMode.Plus)
            drawCircle(rimSoft, r, Offset(cx, py), alpha = 0.75f * light, style = strokeMid, blendMode = BlendMode.Plus)
            drawCircle(rimCore, r, Offset(cx, py), alpha = light, style = strokeCore)
            // 正中的高光点：日蚀「钻石环」，发射和爆发时更亮
            spot(glowIce, cx, horizonY, w * (0.26f + 0.16f * burst), 5.dpx, 0.55f * dawn + 0.45f * (launch + burst))
        }

        // ---- 星尘：近处走得多、远处走得少；冲刺时拉成短线 ----
        val speed = (1f - climb) * seg(ms, 0, 60)
        val drift = climb + ms / TOTAL_MS * 0.12f
        for (i in Dust.indices step 4) {
            val depth = Dust[i + 3]
            val x = Dust[i] * w
            val y = Dust[i + 1] * h + (14f + 58f * depth).dpx * drift
            val size = Dust[i + 2].dpx
            val a = (0.16f + 0.42f * depth) * dawn
            drawLine(Ice, Offset(x, y - 34.dpx * depth * speed), Offset(x, y), size * 1.8f, StrokeCap.Round, alpha = a)
        }

        // ---- 升空：光点 + 光尾 ----
        val y = horizonY + (zenithY - horizonY) * climb
        val tail = (1f - seg(ms, 330, 620)) * seg(ms, 0, 40)
        if (tail > 0f) {
            val stretch = minOf(1f, (horizonY - y) / tailLen)
            if (stretch > 0.01f) withTransform({
                translate(cx, y)
                scale(1f, stretch, Offset.Zero)
            }) {
                drawLine(tailBrush, Offset.Zero, Offset(0f, tailLen), 7.dpx, alpha = 0.16f * tail, blendMode = BlendMode.Plus)
                drawLine(tailBrush, Offset.Zero, Offset(0f, tailLen), 1.8f.dpx, alpha = tail)
            }
        }
        if (ms < BURST + 60) {
            val head = seg(ms, 0, 40)
            spot(glowTeal, cx, y, 26.dpx, 26.dpx, head)
            spot(glowIce, cx, y, 7.dpx, 9.dpx, head)
        }

        // ---- 爆发 ----
        if (ms >= BURST) {
            // 闪光 + 留下来的柔光
            spot(glowIce, cx, y, 92.dpx, 92.dpx, burst * 0.80f)
            spot(glowTeal, cx, y, 74.dpx, 74.dpx, 0.62f * seg(ms, BURST, BURST + 120))

            // 水平镜头炫光：猛地拉开，再收细，留一丝余光
            val open = expoOut(seg(ms, BURST, BURST + 240))
            val fade = 1f - seg(ms, 560, 860)
            val streak = 0.16f + 0.84f * fade * fade
            val reach = w * (0.20f + 0.42f * open * (0.35f + 0.65f * fade))
            spot(glowTeal, cx, y, reach * 1.1f, (3f + 11f * fade).dpx, streak * 0.75f)
            spot(glowIce, cx, y, reach, (0.9f + 1.5f * fade).dpx, streak)

            // 冲击波：极细，边扩边淡
            val wave = seg(ms, BURST + 10, 950)
            if (wave < 1f) {
                val e = expoOut(wave)
                val a = (1f - wave) * (1f - wave)
                drawCircle(Ice, (8f + 158f * e).dpx, Offset(cx, y), alpha = a * 0.80f, style = hair)
            }

            // 四角星：带一点旋转弹出，定住后极轻地呼吸
            val pop = Overshoot.transform(seg(ms, BURST, BURST + 230))
            val k = 34.dpx / unit * pop * (1f + 0.03f * sin(ms / 190f) * seg(ms, 800, 1000))
            withTransform({
                translate(cx, y)
                rotate(-40f * (1f - Settle.transform(seg(ms, BURST, BURST + 260))), Offset.Zero)
                scale(k, k, Offset.Zero)
            }) { drawPath(star, Color.White) }
        }
    }
}
