package app.horizon.one

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

internal class HistorySwipe(private val host: MainActivity, private val remove: () -> Unit) {
    private val slop = ViewConfiguration.get(host).scaledTouchSlop
    private var x = 0f
    private var y = 0f
    private var eligible = false
    private var sliding = false

    fun touch(card: View, event: MotionEvent, enabled: Boolean): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            card.animate().cancel()
            (card.parent as? VisitFrame)?.reveal(0f)
            card.translationX = 0f
            x = event.rawX
            y = event.rawY
            eligible = enabled
            sliding = false
            return false
        }
        if (!eligible) return false
        val delta = event.rawX - x
        val distance = abs(delta)
        val vertical = abs(event.rawY - y)
        if (enabled && event.pointerCount == 1 && event.actionMasked == MotionEvent.ACTION_MOVE) {
            if (!sliding) {
                if (vertical > slop && vertical >= distance) eligible = false
                if (!eligible || distance < slop || distance < vertical * 1.6f) return false
                sliding = true
                card.parent.requestDisallowInterceptTouchEvent(true)
                val cancel = MotionEvent.obtain(event)
                cancel.action = MotionEvent.ACTION_CANCEL
                card.onTouchEvent(cancel)
                cancel.recycle()
            }
            card.translationX = delta.coerceIn(-card.width.toFloat(), card.width.toFloat())
            (card.parent as? VisitFrame)?.reveal(card.translationX)
            return true
        }
        eligible = false
        if (!sliding) return false
        sliding = false
        card.parent.requestDisallowInterceptTouchEvent(false)
        val commit = enabled && event.actionMasked == MotionEvent.ACTION_UP && distance >= card.width * .4f
        val to = if (!commit) 0f else if (delta < 0) -card.width.toFloat() else card.width.toFloat()
        if (commit) card.isEnabled = false
        if (host.animate()) {
            card.animate().translationX(to).setInterpolator(UI.ease).setDuration(135)
                .setUpdateListener { (card.parent as? VisitFrame)?.reveal(card.translationX) }
                .withEndAction {
                    if (commit) remove()
                }.start()
        } else {
            card.translationX = to
            (card.parent as? VisitFrame)?.reveal(to)
            if (commit) remove()
        }
        return true
    }
}

internal class VisitFrame(private val host: MainActivity) : android.widget.FrameLayout(host) {
    private val bounds = android.graphics.Rect()
    private val tray by lazy {
        android.widget.FrameLayout(host).apply {
            addView(Symbol(host, "trash", android.graphics.Color.WHITE, opticalSize = 21),
                LayoutParams(host.dp(32), host.dp(32), android.view.Gravity.CENTER))
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            background = shape(0xffc53540.toInt(), host.dp(15).toFloat())
        }
    }

    fun reveal(offset: Float) {
        if (offset == 0f) {
            if (childCount > 1) tray.visibility = INVISIBLE
            return
        }
        if (childCount == 1) addView(tray, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val distance = abs(offset).toInt().coerceAtMost(width)
        val start = if (offset < 0) width - distance else 0
        val center = minOf(distance / 2f, host.dp(34).toFloat())
        tray.visibility = VISIBLE
        tray.alpha = (distance / host.dp(48).toFloat()).coerceIn(0f, 1f)
        tray.background.alpha = if (distance >= width * .4f) 255 else 215
        bounds.set(start, 0, start + distance, height)
        tray.clipBounds = bounds
        val target = if (offset < 0) width - center else center
        tray.getChildAt(0).translationX = target - width / 2f
    }
}
