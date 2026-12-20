package app.horizon.one

import android.app.*
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout

internal class PictureInPicture(private val host:MainActivity) {
    private var pipButton:View?=null
    fun fullScreen(page:Page) {
        pipButton?.let { (it.parent as? FrameLayout)?.removeView(it) }
        pipButton=null
        if(!page.fullScreen || !host.packageManager.hasSystemFeature("android.software.picture_in_picture")) return
        page.session.evaluateJavascript("""(()=>{const f=document.fullscreenElement||document.webkitFullscreenElement;const v=f instanceof HTMLVideoElement?f:(f||document).querySelector('video');return v&&!v.paused&&v.videoHeight?v.videoWidth/v.videoHeight:0})()""") { raw ->
            val ratio=raw.toFloatOrNull() ?: return@evaluateJavascript
            if(!ratio.isFinite() || ratio<=0 || !page.fullScreen || host.browser.visible!==page || page.crashed || pipButton!=null) return@evaluateJavascript
            val button=Symbol(host,"pip",android.graphics.Color.WHITE).apply {
                contentDescription=host.b("Picture-in-picture","Картинка в картинке")
                background=shape(0x99000000.toInt(),host.dp(24).toFloat())
                setOnClickListener {
                    val params=PictureInPictureParams.Builder().setAspectRatio(Rational((ratio.coerceIn(.42f,2.38f)*1000).toInt(),1000)).build()
                    visibility=View.GONE
                    if(!runCatching { host.enterPictureInPictureMode(params) }.getOrDefault(false)) {
                        visibility=View.VISIBLE
                        host.notice(host.b("Picture-in-picture unavailable","Режим недоступен"))
                    }
                }
            }
            pipButton=button
            host.root.addView(button,FrameLayout.LayoutParams(host.dp(48),host.dp(48),Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd=host.dp(12) })
        }
    }
    fun pipChanged(active:Boolean){
        pipButton?.visibility=if(active) View.GONE else View.VISIBLE
    }
}
