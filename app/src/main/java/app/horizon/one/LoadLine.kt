package app.horizon.one

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

internal class LoadLine(private val host: MainActivity) : View(host) {
    private val ink = Paint().apply { color = host.colors.accent }
    private var fill = 0f
    private var target = 0
    private var motion: ValueAnimator? = null

    fun update(value: Int, failed: Boolean) {
        if (failed || value <= 0) {
            motion?.cancel()
            target = 0
            fill = 0f
            invalidate()
            return
        }
        if (value == target || (target == 0 && value == 100)) return
        motion?.cancel()
        if (value < target) fill = 0f
        target = value
        alpha = 1f
        if (!host.animate()) {
            fill = if (value == 100) 0f else value.toFloat()
            invalidate()
            return
        }
        motion = ValueAnimator.ofFloat(fill, if (value == 100) 180f else value.toFloat()).apply {
            duration = if (value == 100) 205L else 105L
            addUpdateListener {
                fill = it.animatedValue as Float
                if (fill > 100f) alpha = ((180f - fill) / 80f).coerceIn(0f, 1f)
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        motion?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width * minOf(100f, fill) / 100f, height.toFloat(), ink)
    }
}
