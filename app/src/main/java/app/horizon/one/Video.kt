package app.horizon.one

import android.net.Uri
import android.webkit.WebResourceRequest
import org.json.JSONArray

internal data class Clip(val url:String,val format:String,val size:String="",val title:String="")

internal fun clip(raw:String, type:String="", resolution:String="", title:String=""):Clip? {
    if(raw.length !in 9..8192) return null
    val address=Address.web(raw.substringBefore('#'))?.takeIf { it.startsWith("https://") } ?: return null
    val path=address.substringBefore('?').lowercase()
    val format=when {
        path.endsWith(".m3u8") || path.endsWith(".mpd") -> return null
        path.endsWith(".mp4") || type.substringBefore(';')=="video/mp4" -> "mp4"
        path.endsWith(".webm") || type.substringBefore(';')=="video/webm" -> "webm"
        else -> return null
    }
    return Clip(address,format,resolution.take(30),title.take(96))
}

internal class VideoSources {
    private val found=linkedMapOf<String,Clip>()
    @Synchronized fun reset() { found.clear() }
    @Synchronized fun snapshot() = found.values.toList()
    fun observe(request:WebResourceRequest) {
        val uri=request.url
        if(uri.scheme!="https" || request.method!="GET") return
        val path=uri.encodedPath ?: return
        if(!path.endsWith(".mp4",true) && !path.endsWith(".webm",true)) return
        val dest=request.requestHeaders.entries.firstOrNull { it.key.equals("Sec-Fetch-Dest",true) }?.value
        if(dest!=null && dest!="video" && dest!="empty") return
        val video=clip(uri.toString()) ?: return
        synchronized(this) { if(found.size<24) found[video.url]=video }
    }
}

private const val SOURCES = """
(() => {
 const out=[], seen=new Map();
 function add(url,type='',size='',name=''){
   if(!url || !url.startsWith('https://') || url.length>8192) return;
   const old=seen.get(url)
   if(old){
     if(type.startsWith('video/'))old[1]=type.slice(0,80)
     if(!old[2])old[2]=size.slice(0,30)
     if(!old[3])old[3]=name.slice(0,96)
     return
   }
   if(out.length>=32)return;
   const row=[url,type.slice(0,80),size.slice(0,30),name.slice(0,96)]
   seen.set(url,row);out.push(row)
 }
 function scan(doc){
   const vs=doc.getElementsByTagName('video');
   for(let i=0;i<Math.min(24,vs.length);i++){
     const v=vs[i]; if(v.mediaKeys)continue;
     const name=v.title||v.getAttribute('aria-label')||'';
     add(v.currentSrc,doc.contentType||'',v.videoHeight?v.videoWidth+' × '+v.videoHeight:'',name);
     add(v.src,'','',name);
     const sources=v.getElementsByTagName('source');
     for(let j=0;j<Math.min(16,sources.length);j++){
       const s=sources[j];add(s.src,s.type,s.getAttribute('label')||'',name)
     }
   }
   for(let i=0;i<Math.min(150,doc.links.length);i++){
     let a=doc.links[i];if(/\.(mp4|webm)$/i.test(a.pathname))add(a.href,a.type||'','',a.title||'')
   }
 }
 scan(document);
 for(let i=0;i<Math.min(8,frames.length);i++)try{scan(frames[i].document)}catch(e){}
 return out
})()
"""

internal fun MainActivity.videoPanel(page:Page) {
    val stamp=page.documentId
    fun valid()=browser.visible===page && !page.crashed && page.documentId==stamp && !isDestroyed
    if(!valid()) return
    val box=line(true)
    val choices=line(true)
    box.addView(choices)
    var token=0
    fun scan(){
        if(!valid()) return
        val generation=++token
        page.session.evaluateJavascript(SOURCES) { raw ->
            if(!valid() || token!=generation) return@evaluateJavascript
            val sources=linkedMapOf<String,Clip>()
            val values=runCatching { JSONArray(raw) }.getOrNull()
            if(values!=null) for(i in 0 until minOf(values.length(),32)){
                val data=values.optJSONArray(i) ?: continue
                val c=clip(data.optString(0),data.optString(1),data.optString(2),data.optString(3)) ?: continue
                sources[c.url]=c
            }
            page.videos.snapshot().forEach { sources.putIfAbsent(it.url,it) }
            choices.removeAllViews()
            if(sources.isEmpty()) empty(choices,b("No direct videos found","Прямых ссылок на видео нет"),
                b("Start playback and refresh. Protected and segmented streams are not supported.",
                    "Включите видео и обновите список. Защищённые и сегментированные потоки не поддерживаются."),"media")
            for (c in sources.values) {
                val file=Uri.parse(c.url).lastPathSegment.orEmpty()
                val title=c.title.ifBlank { file.ifBlank { page.session.title.orEmpty() } }
                row(choices,title,listOf(c.format.uppercase(),c.size,displayAddress(c.url)).filter { it.isNotBlank() }.joinToString(" · "),"download") {
                    sheet?.dismiss()
                    if(valid()) downloads.accept(c.url,page.session.settings.userAgentString,null,"video/"+c.format,page.private,video=true) {
                        if(valid() && mayForwardCookies(page.sourceUrl,c.url,setting("cookies","firstParty")))
                            browser.cookies(page).getCookie(c.url) else null
                    }
                }
            }
        }
    }
    box.addView(button(b("Refresh list","Обновить список")){scan()})
    showSheet(b("Download video","Скачать видео"),box,onDismiss={token++})
    scan()
}
