package com.zenithmobile.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * 背景氛围层：三团很淡的光斑极慢地漂移，让深色主页不至于像一张静止的截图。
 *
 * 只画三个渐变圆，随 vsync 重绘，开销可以忽略；
 * 窗口不可见时自动停掉，不会在后台白烧电。
 */
class AuroraView @JvmOverloads constructor(
    ctx: Context, attrs: AttributeSet? = null
) : View(ctx, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shaders = arrayOfNulls<RadialGradient>(3)
    private var phase = 0f

    // x%, y%, 半径%（相对屏幕长边）
    private val blobs = arrayOf(
        floatArrayOf(0.16f, 0.08f, 0.62f),
        floatArrayOf(0.95f, 0.44f, 0.55f),
        floatArrayOf(0.30f, 0.88f, 0.70f)
    )
    private val colors = intArrayOf(
        0x2225D0C0, // 主色青
        0x1A2E63FF, // 一点冷蓝，避免全屏一个色
        0x1A25D0C0
    )

    private val animator = ValueAnimator.ofFloat(0f, (PI * 2).toFloat()).apply {
        duration = 26000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val long = max(w, h).toFloat()
        for (i in 0 until 3) {
            val r = long * blobs[i][2]
            shaders[i] = RadialGradient(
                0f, 0f, r,
                intArrayOf(colors[i], colors[i] and 0x00FFFFFF),
                null, Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val long = max(w, h).toFloat()

        for (i in 0 until 3) {
            val sh = shaders[i] ?: continue
            paint.shader = sh
            val d = phase + i * 2.1f
            val cx = w * blobs[i][0] + sin(d) * w * 0.09f
            val cy = h * blobs[i][1] + cos(d * 0.83f) * h * 0.05f
            canvas.save()
            canvas.translate(cx, cy)
            canvas.drawCircle(0f, 0f, long * blobs[i][2], paint)
            canvas.restore()
        }
        paint.shader = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) start() else animator.cancel()
    }

    private fun start() {
        // 开了「减少动效」就停在当前这一帧：光斑还在（当静态背景），但不再逐帧重绘
        if (Prefs.reduceMotion) {
            invalidate()
            return
        }
        if (!animator.isStarted) {
            animator.start()
            // 从上次停下的位置继续，回到前台时不会"跳"一下
            animator.currentPlayTime = ((phase / (PI * 2).toFloat()) * animator.duration).toLong()
        }
    }
}
