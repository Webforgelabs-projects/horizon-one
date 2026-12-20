package app.horizon.one

import java.time.Instant
import java.time.ZoneId

internal fun expiredTab(touched: Long, now: Long, interval: String): Boolean {
    if (touched <= 0 || touched >= now) return false
    val date = Instant.ofEpochMilli(touched).atZone(ZoneId.systemDefault())
    val expiry = when(interval) {
        "day" -> date.plusDays(1)
        "week" -> date.plusWeeks(1)
        "month" -> date.plusMonths(1)
        "quarter" -> date.plusMonths(3)
        else -> return false
    }
    return expiry.toInstant().toEpochMilli() <= now
}

internal class TabAge(private val host: MainActivity) {
    private val stamps by lazy { host.getSharedPreferences("tab-activity",0) }
    private val protected by lazy { host.getSharedPreferences("tab-protection",0) }
    fun protect(id:String,keep:Boolean){
        if(keep) protected.edit().putBoolean(id,true).apply()
        else if(protected.contains(id)) protected.edit().remove(id).apply()
    }
    private val touched = mutableMapOf<String,Long>()
    fun touch(id: String) {
        touched[id]=System.currentTimeMillis()
    }

    fun remove(ids: Collection<String>) {
        val times=stamps.edit()
        val flags=protected.edit()
        for(id in ids) {
            touched.remove(id)
            times.remove(id)
            flags.remove(id)
        }
        times.apply()
        flags.apply()
    }

    fun save() {
        if (touched.isEmpty()) return
        val edit = stamps.edit()
        touched.forEach { (id,time) -> edit.putLong(id,time) }
        edit.apply()
        touched.clear()
    }

    fun check() {
        save()
        val mode = host.setting("cleanup","never")
        val now = System.currentTimeMillis()
        val previous = stamps.all
        val edit = stamps.edit()
        val tabs = host.list(TAB).associateBy { it.id }
        for (key in previous.keys) if (key !in tabs) edit.remove(key)
        for (key in protected.all.keys) if (key !in tabs) protect(key,false)
        val expired = mutableSetOf<String>()
        for ((id,item) in tabs) {
            val time = previous[id] as? Long ?: 0L
            if (time <= 0 || time > now) edit.putLong(id,now)
            else if (id != host.active && mode != "never" && item.folder.isEmpty() && expiredTab(time,now,mode) &&
                host.browser.canExpire(id) && !protected.contains(id) && id !in host.saving && !host.downloads.busy()) {
                expired.add(id)
                edit.remove(id)
            }
        }
        edit.apply()
        if (expired.isNotEmpty()) host.closeTabs(expired)
    }
}
