package app.horizon.one

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT

internal class SelectionBar(
    private val host: MainActivity,
    body: LinearLayout,
    private val ids: () -> List<String>,
    delete: (Set<String>) -> Unit,
    move: ((Set<String>) -> Unit)? = null
) {
    private val bar = host.line()
    private val count = host.label("",16f,bold=true)
    private val header = body.getChildAt(0)
    private val rows = mutableMapOf<String,LinearLayout>()

    init {
        with(host) {
            val scroll = body.parent as android.widget.ScrollView
            val layout = line(true)
            pane.removeView(scroll)
            pane.addView(layout,FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT))
            bar.background = material(colors.surface,dp(14).toFloat())
            bar.visibility = View.GONE
            layout.addView(bar,LinearLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT).apply {
                setMargins(dp(UI.gutter),dp(16),dp(UI.gutter),0)
            })
            layout.addView(scroll,LinearLayout.LayoutParams(MATCH_PARENT,0,1f))
            bar.addView(icon("close",b("Cancel selection","Отменить выбор")) {
                selecting=false
                selected.clear()
                update()
            })
            bar.addView(count,LinearLayout.LayoutParams(0,WRAP_CONTENT,1f))
            bar.addView(icon("selectVisits",b("Select all","Выбрать всё")) {
                val visible=ids()
                if (selected.containsAll(visible)) selected.removeAll(visible.toSet()) else selected.addAll(visible)
                update()
            })
            if (move!=null) bar.addView(icon("folder",b("Move","Переместить")) {
                if(selected.isNotEmpty()) move(selected.toSet())
            })
            bar.addView(icon("trash",b("Delete selected","Удалить выбранные")) {
                if(selected.isNotEmpty()) delete(selected.toSet())
            })
        }
    }

    fun resetRows() = rows.clear()

    fun bind(item:Entry, card:LinearLayout) = with(host) {
        val menu=card.getChildAt(2)
        card.removeViewAt(2)
        val controls=FrameLayout(this)
        controls.addView(menu)
        val marker=FrameLayout(this)
        marker.addView(Symbol(this,"check",colors.onAccent,opticalSize=16))
        controls.addView(marker,FrameLayout.LayoutParams(dp(22),dp(22),Gravity.CENTER))
        card.addView(controls,LinearLayout.LayoutParams(dp(48),dp(48)))
        rows[item.id]=card
        card.setOnLongClickListener { toggle(item.id); true }
        card.setPadding(dp(10),dp(8),0,dp(8))
        (card.layoutParams as LinearLayout.LayoutParams).apply { topMargin=dp(2);bottomMargin=dp(2) }
        paint(item.id,card)
    }

    private fun paint(id:String,card:LinearLayout) = with(host) {
        val checked=id in selected
        card.isSelected=checked
        card.background=interactive(if(checked) colors.selected else 0,dp(15).toFloat(),colors.ink)
        val controls=card.getChildAt(2) as FrameLayout
        controls.getChildAt(0).visibility=if(selecting) View.GONE else View.VISIBLE
        val marker=controls.getChildAt(1) as FrameLayout
        marker.visibility=if(selecting) View.VISIBLE else View.GONE
        marker.background=if(checked) shape(colors.accent,dp(11).toFloat()) else shape(0,dp(11).toFloat(),colors.muted)
        marker.alpha=if(checked) 1f else .48f
        marker.getChildAt(0).visibility=if(checked) View.VISIBLE else View.INVISIBLE
    }

    fun toggle(id:String) = with(host) {
        val started=!selecting
        selecting=true
        if(!selected.add(id)) selected.remove(id)
        if(started) update() else {
            rows[id]?.let { paint(id,it) }
            updateCount()
        }
    }

    private fun updateCount() = with(host) {
        count.text=b("${selected.size} selected","Выбрано: ${selected.size}")
    }

    fun update() = with(host) {
        updateCount()
        header.visibility=if(selecting) View.GONE else View.VISIBLE
        if (selecting && bar.visibility!=View.VISIBLE && animate()) {
            bar.alpha=0f
            bar.animate().alpha(1f).setDuration(UI.control).setInterpolator(UI.ease).start()
        }
        bar.visibility=if(selecting) View.VISIBLE else View.GONE
        rows.forEach { (id,row) -> paint(id,row) }
    }
}
