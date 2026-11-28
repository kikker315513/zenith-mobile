package com.zenithmobile.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

/** 极简 CPU 曲线：最近 60 个采样点 */
class SparklineView @JvmOverloads constructor(
    ctx: Context, attrs: AttributeSet? = null
) : View(ctx, attrs) {

    private val maxPoints = 60
    private val values = ArrayDeque<Float>()
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        // 跟主题走：浅色下用深一点的青，深色下才是亮青
        color = ctx.getColor(R.color.accent)
        strokeWidth = 2.5f
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ctx.getColor(R.color.track)
        strokeWidth = 1f
    }

    fun push(v: Float) {
        values.addLast(v.coerceIn(0f, 100f))
        while (values.size > maxPoints) values.removeFirst()
        invalidate()
    }

    fun reset() {
        values.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return

        for (i in 1..3) {
            val y = h * i / 4f
            canvas.drawLine(0f, y, w, y, grid)
        }

        if (values.size < 2) return

        val path = Path()
        val step = w / (maxPoints - 1)
        val offset = (maxPoints - values.size) * step
        values.forEachIndexed { i, v ->
            val x = offset + i * step
            val y = h - (v / 100f) * h
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, stroke)

        val area = Path(path).apply {
            lineTo(offset + (values.size - 1) * step, h)
            lineTo(offset, h)
            close()
        }
        fill.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(0x5525D0C0, 0x0025D0C0),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawPath(area, fill)
    }
}
