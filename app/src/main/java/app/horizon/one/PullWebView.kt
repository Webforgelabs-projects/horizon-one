package app.horizon.one

import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.webkit.WebView
import kotlin.math.abs

/** Leave gesture ownership with Chromium. Check the gesture target once, on release. */
internal class PullWebView(private val host: MainActivity) : WebView(host) {
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private var startX = 0f
    private var startY = 0f
    private var eligible = false
    private var gesture = 0
    private var distance = 0f
    private var lastDrag = -1000L
    val recentDrag get() = android.os.SystemClock.uptimeMillis() - lastDrag in 0L..250L
    private var lastReload = -2000L
    private val threshold = host.dp(88).toFloat()
    var canRefresh: () -> Boolean = { false }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if(event.actionMasked==MotionEvent.ACTION_DOWN && !host.privateMode) host.active?.let(host.age::touch)
        if (event.actionMasked == MotionEvent.ACTION_MOVE && abs(event.y - startY) > host.dp(6)) {
            lastDrag = event.eventTime
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetPull()
                lastDrag = -1000L
                startX = event.x
                startY = event.y
                eligible = !host.editingPage() && scrollY == 0 && !canScrollVertically(-1) && canRefresh() &&
                    event.eventTime - lastReload > 1200 && host.setting("pullRefresh", "true") == "true"
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> resetPull()
            MotionEvent.ACTION_MOVE -> if (eligible) {
                val dy = event.y - startY
                val dx = abs(event.x - startX)
                if (dy < -host.dp(6) || dx > maxOf(host.dp(12).toFloat(), dy * .55f) || scrollY > 0) resetPull()
                else if (dy > host.dp(8) || distance > 0f) {
                    distance = (dy / threshold).coerceIn(0f, 1f)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                val refresh = eligible && event.y - startY >= threshold &&
                    abs(event.x - startX) < (event.y - startY) * .55f &&
                    !canScrollVertically(-1) && canRefresh()
                resetPull()
                if (refresh) {
                    lastReload = event.eventTime
                    val handled = super.onTouchEvent(event)
                    checkTarget(gesture)
                    return handled
                }
            }
        }
        return super.onTouchEvent(event)
    }

    // Some WebView versions do not relay touch overscroll. Do not intercept the event
    // stream or reload over a nested scroller, map, form or active media control.
    private fun checkTarget(token: Int) {
        val address = url ?: return
        val x = startX / width.coerceAtLeast(1)
        val y = startY / height.coerceAtLeast(1)
        evaluateJavascript("""
            (() => {
              if (scrollY > 0 || (window.visualViewport && visualViewport.scale > 1.01)) return false;
              const active = document.activeElement;
              if (active && (active.isContentEditable || active.matches('input,textarea,[role=textbox]'))) return false;
              if (!window.getSelection().isCollapsed) return false;
              let node = document.elementFromPoint(innerWidth * $x, innerHeight * $y);
              if (!node) return false;
              while (node) {
                if (node.matches('iframe,canvas,video,audio,button,input,select,textarea,form,dialog,[contenteditable]:not([contenteditable=false]),[role=textbox],[role=application],[role=slider]') || node.shadowRoot) return false;
                const style = getComputedStyle(node);
                if (style.touchAction==='none' || style.touchAction==='pan-x' || ['none','contain'].includes(style.overscrollBehaviorY)) return false;
                if (node !== document.scrollingElement && node.scrollHeight > node.clientHeight &&
                    /auto|scroll/.test(style.overflowY)) return false;
                node = node.parentElement;
              }
              return true;
            })()
        """) { allowed ->
            if (allowed == "true" && token == gesture && isAttachedToWindow && canRefresh() && !host.editingPage() &&
                scrollY == 0 && url == address) reload()
        }
    }

    private fun resetPull() {
        gesture++
        eligible = false
        if (distance > 0f) invalidate()
        distance = 0f
    }

    override fun onDetachedFromWindow() {
        resetPull()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (distance <= 0f) return
        val x = scrollX + width / 2f
        val y = scrollY + host.dp(60) * distance - host.dp(14)
        val r = host.dp(9).toFloat()
        brush.style = Paint.Style.FILL
        brush.color = host.colors.surface
        canvas.drawCircle(x, y, host.dp(18).toFloat(), brush)
        brush.style = Paint.Style.STROKE
        brush.strokeCap = Paint.Cap.ROUND
        brush.strokeWidth = host.dp(2).toFloat()
        brush.color = host.colors.accent
        canvas.drawArc(x-r, y-r, x+r, y+r, -90f, distance * 360f, false, brush)
    }
}
