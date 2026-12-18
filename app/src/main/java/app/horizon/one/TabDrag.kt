package app.horizon.one

import android.graphics.Rect
import android.view.DragEvent
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView

internal fun tabChanges(items: List<Entry>, id: String, folder: String, target: String?): List<Entry> {
    val source = items.firstOrNull { it.id == id } ?: return emptyList()
    if (id == target) return emptyList()
    val ordered = items.filter { it.folder == folder }.sortedBy(Entry::order).toMutableList()
    val index = if (target == null) 0 else ordered.indexOfFirst { it.id == target }
    if (index < 0) return emptyList()
    ordered.remove(source)
    ordered.add(index, source)
    return ordered.mapIndexedNotNull { position, entry ->
        val order = position.toLong()
        if (entry.order == order && entry.folder == folder) null else entry.copy(folder = folder, order = order)
    }
}

private data class MovingTab(val source: View, val id: String, val private: Boolean, val menu: () -> Unit)
private data class Slot(val view: View, val bounds: Rect, val id: String?, val folder: String)

internal fun MainActivity.dragTab(card: View, item: Entry, menu: () -> Unit) {
    card.setOnLongClickListener {
        it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        if (selecting || searchText.isNotBlank() ||
            !it.startDragAndDrop(null, View.DragShadowBuilder(it), MovingTab(it, item.id, privateMode, menu), 0)) menu()
        true
    }
}

internal fun MainActivity.tabDrops(body: LinearLayout, results: LinearLayout) {
    val scroll = body.parent as ScrollView
    val slots = mutableListOf<Slot>()
    var neighbors = emptyList<Slot>()
    var origin = -1
    var gap = -1
    val tray = line(true)
    body.addView(tray)
    var source: Slot? = null
    var destination: Slot? = null
    var x = 0
    var y = 0
    var speed = 0
    fun collect(moving: MovingTab) {
        slots.clear()
        val items = (if (privateMode) privates else list(TAB)).associateBy(Entry::id)
        fun walk(view: View) {
            if (view.visibility != View.VISIBLE) return
            val key = view.transitionName.orEmpty()
            val id = key.takeIf { it.startsWith("tab-") }?.drop(4)
            val folder = if (key.startsWith("drop-")) key.drop(5) else items[id]?.folder
            if (folder != null) {
                val rect = Rect(0, 0, view.width, view.height)
                body.offsetDescendantRectToMyCoords(view, rect)
                slots.add(Slot(view, rect, id, folder))
            } else if (view is ViewGroup) {
                for (i in 0 until view.childCount) walk(view.getChildAt(i))
            }
        }
        walk(results)
        walk(tray)
        slots.sortBy { it.bounds.top }
        source = slots.firstOrNull { it.view === moving.source }
        neighbors = slots.filter { it.id != null && it.folder == source?.folder }
        origin = neighbors.indexOfFirst { it === source }
        gap = origin
    }
    fun shift(view: View, left: Int, top: Int) {
        view.animate().cancel()
        if (animate()) view.animate().translationX(left.toFloat()).translationY(top.toFloat())
            .setInterpolator(UI.ease).setDuration(145).start()
        else { view.translationX = left.toFloat(); view.translationY = top.toFloat() }
    }
    fun hover(next: Slot?) {
        if (destination === next) return
        destination?.view?.foreground = null
        destination = next
        val start = source ?: return
        if (origin < 0) return
        val sameGroup = next?.id != null && next.folder == start.folder
        val target = if (sameGroup) neighbors.indexOfFirst { it === next } else origin
        if (target < 0) return
        while (gap != target) {
            val direction = if (gap < target) 1 else -1
            val index = if ((gap - origin) * direction < 0) gap else gap + direction
            val card = neighbors[index]
            val dest = if (index == gap) card.bounds else neighbors[gap].bounds
            shift(card.view, dest.left - card.bounds.left, dest.top - card.bounds.top)
            gap += direction
        }
        if (next != null && !sameGroup) {
            next.view.foreground = shape(androidx.core.graphics.ColorUtils.setAlphaComponent(colors.accent, 52),
                dp(14).toFloat(), colors.accent)
        }
    }
    fun locate() {
        val pos = y + scroll.scrollY
        var low = 0
        var high = slots.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (slots[mid].bounds.top <= pos) low = mid + 1 else high = mid
        }
        var slot: Slot? = null
        for (i in low - 1 downTo maxOf(0, low - 3)) {
            if (slots[i].bounds.contains(x, pos)) { slot = slots[i]; break }
        }
        hover(slot)
    }
    val edge = object : Runnable {
        override fun run() {
            if (speed == 0 || source == null || !scroll.isAttachedToWindow) return
            val before = scroll.scrollY
            scroll.scrollBy(0, speed)
            locate()
            if (before != scroll.scrollY) scroll.postOnAnimation(this)
        }
    }
    fun clear() {
        scroll.removeCallbacks(edge)
        speed = 0
        hover(null)
        source?.view?.alpha = 1f
        source = null
        slots.clear()
        neighbors = emptyList()
        tray.removeAllViews()
    }
    scroll.setOnDragListener { _, event ->
        val moving = event.localState as? MovingTab ?: return@setOnDragListener false
        when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> {
                if (!moving.source.isAttachedToWindow || moving.private != privateMode || screen != "tabs")
                    return@setOnDragListener false
                if (!privateMode && tab(moving.id)?.folder?.isNotEmpty() == true) {
                    fun target(id: String, title: String) {
                        row(tray, title, symbol = "folder") {}.transitionName = "drop-$id"
                    }
                    target("", b("No folder", "Без папки"))
                    if (currentFolder.isNotEmpty()) list(TAB_FOLDER).filter { it.id != currentFolder }
                        .forEach { target(it.id, it.title) }
                }
                collect(moving)
                if (source == null) { clear(); return@setOnDragListener false }
                moving.source.alpha = .22f
                if (tray.childCount > 0) tray.post {
                    if (source?.view === moving.source) {
                        hover(null)
                        collect(moving)
                    }
                }
            }
            DragEvent.ACTION_DRAG_LOCATION, DragEvent.ACTION_DROP -> {
                x = event.x.toInt()
                y = event.y.toInt()
                locate()
                scroll.removeCallbacks(edge)
                val bottom = scroll.height - dp(UI.navigation + 12)
                speed = when {
                    y < dp(64) -> -dp(12)
                    y > bottom - dp(52) -> dp(12)
                    else -> 0
                }
                if (event.action == DragEvent.ACTION_DRAG_LOCATION) {
                    if (speed != 0) scroll.postOnAnimation(edge)
                } else {
                    val end = destination
                    val valid = source != null && end != null && screen == "tabs" &&
                        moving.private == privateMode && moving.source.isAttachedToWindow && y in 0..bottom
                    clear()
                    if (valid) {
                        if (end.id == moving.id) moving.menu()
                        else if (end.folder.isEmpty() || !privateMode && list(TAB_FOLDER).any { it.id == end.folder }) {
                            val entries = if (privateMode) privates else list(TAB)
                            val changes = tabChanges(entries, moving.id, end.folder, end.id)
                            if (changes.isNotEmpty()) {
                                val updated = changes.associateBy(Entry::id)
                                entries.replaceAll { updated[it.id] ?: it }
                                if (!privateMode) db({ store.putAll(changes) })
                                scroll.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                refreshTabs?.invoke()
                            }
                        }
                    }
                }
            }
            DragEvent.ACTION_DRAG_EXITED -> { scroll.removeCallbacks(edge); hover(null) }
            DragEvent.ACTION_DRAG_ENDED -> clear()
        }
        true
    }
}
