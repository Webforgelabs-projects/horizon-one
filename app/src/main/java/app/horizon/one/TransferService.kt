package app.horizon.one

import android.app.Service
import android.app.Notification
import android.app.NotificationManager
import android.app.NotificationChannel
import android.app.PendingIntent
import android.content.*
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

private fun Context.serviceNotice(channel:String,title:String):Notification.Builder {
    getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(channel,title,NotificationManager.IMPORTANCE_LOW))
    val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
    return Notification.Builder(this,channel).setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(title).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
}

internal class Transfer(val item:Entry, val private:Boolean, val url:String, val mime:String,
    val agent:String?,val credentials:String?,val video:Boolean,val resume:Boolean) {
    var afterCancel: ((Entry)->Unit)? = null
    @Volatile var cancel=false
    @Volatile var pause=false
    @Volatile var bytes=0L
    @Volatile var total=0L
    @Volatile var speed=0L
    @Volatile var publishing=false
}

internal fun Context.part(id:String)=File(noBackupFilesDir,"transfers/"+java.util.UUID.fromString(id)+".part")
internal fun Context.discardPart(id:String){
    part(id).delete()
    File(part(id).path+".tag").delete()
}

internal fun validRange(header:String?,offset:Long,length:Long):Long {
    val match=Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)").matchEntire(header.orEmpty()) ?: return -1
    val start=match.groupValues[1].toLongOrNull() ?: return -1
    val end=match.groupValues[2].toLongOrNull() ?: return -1
    val total=match.groupValues[3].toLongOrNull() ?: return -1
    return if(start==offset && end>=start && total-1==end && (length<0 || length==total-start)) total else -1
}

internal fun videoHeader(data:ByteArray,format:String):Boolean {
    if(data.size<12) return false
    return when(format) {
        "video/mp4" -> String(data,4,4,Charsets.US_ASCII)=="ftyp"
        "video/webm" -> data[0]==26.toByte() && data[1]==69.toByte() && data[2]==(-33).toByte() && data[3]==(-93).toByte()
        else -> false
    }
}

internal object Transfers {
    val active=ConcurrentHashMap<String,Transfer>()
    var listener:WeakReference<Downloads>?=null
    val workers=Executors.newFixedThreadPool(2)
    val main=Handler(Looper.getMainLooper())
    fun enqueue(context:Context,t:Transfer):Boolean {
        if(active.putIfAbsent(t.item.id,t)!=null) return false
        return runCatching {
            context.startForegroundService(Intent(context,TransferService::class.java).putExtra("id",t.item.id))
            true
        }.getOrElse { active.remove(t.item.id);false }
    }
}

class TransferService:Service(){
    override fun onBind(intent:Intent?)=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        val task=Transfers.active[intent?.getStringExtra("id") ?: ""]
        if(task==null) { if(Transfers.active.isEmpty()) stopSelf();return START_NOT_STICKY }
        val title=if(resources.configuration.locales[0].language=="ru") "Загрузки" else "Downloads"
        val ok=runCatching { startForeground(1312,serviceNotice("transfers",title)
            .setSmallIcon(android.R.drawable.stat_sys_download).build()) }.isSuccess
        Transfers.workers.execute {
            val result=runCatching { check(ok); transfer(task) }.getOrElse { error ->
                val status=when {
                    task.cancel -> "cancelled"
                    task.pause -> "paused"
                    error is Restart -> "restart"
                    error is Denied -> "denied"
                    error is IOException && error.message?.contains("ENOSPC")==true -> "space"
                    else -> "failed"
                }
                if(task.cancel || task.private) discardPart(task.item.id)
                task.item.copy(extra=listOf(status,task.mime,"",task.bytes.toString(),task.video.toString()).joinToString("\n"))
            }
            if(task.private) {
                File(cacheDir,"private-transfers/"+task.item.id).delete()
                File(cacheDir,"private-transfers/"+task.item.id+".tag").delete()
            }
            Transfers.main.post {
                Transfers.active.remove(task.item.id)
                val owner=Transfers.listener?.get()
                val remove=task.afterCancel
                task.afterCancel=null
                if(remove!=null) remove(result)
                else if(owner!=null && owner.available()) owner.finished(task,result)
                else if(!task.private) Transfers.workers.execute { Store(applicationContext).use { it.put(result) } }
                if(Transfers.active.isEmpty()) stopSelf()
            }
        }
        return START_NOT_STICKY
    }
    override fun onTimeout(startId:Int,fgsType:Int) {
        Transfers.active.values.forEach { if(it.private) it.cancel=true else it.pause=true }
        stopSelf()
    }

    private fun transfer(t:Transfer):Entry {
        val file=if(t.private) File(cacheDir,"private-transfers/"+t.item.id) else part(t.item.id)
        val tag=File(file.path+".tag")
        file.parentFile!!.mkdirs()
        if(!t.resume) {
            discardPart(t.item.id)
            check(!file.exists() && !tag.exists())
        }
        receive(t,file,tag) { Transfers.main.post { Transfers.listener?.get()?.progress(t) } }
        if(t.video) {
            val header=ByteArray(12)
            java.io.DataInputStream(file.inputStream()).use { it.readFully(header) }
            if(!videoHeader(header,t.mime)) { discardPart(t.item.id);throw Denied() }
            val extractor=android.media.MediaExtractor()
            try {
                extractor.setDataSource(file.path)
                check((0 until extractor.trackCount).any {
                    extractor.getTrackFormat(it).getString("mime")?.startsWith("video/")==true
                })
            } finally { extractor.release() }
        }
        t.publishing=true
        val saved=publish(t,file)
        discardPart(t.item.id)
        return saved
    }

    private fun publish(t:Transfer,file:File):Entry {
        val uri=requireNotNull(contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME,t.item.title)
            put(MediaStore.MediaColumns.MIME_TYPE,t.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/Horizon One")
            put(MediaStore.MediaColumns.IS_PENDING,1)
        }))
        try {
            requireNotNull(contentResolver.openOutputStream(uri,"w")).use { out ->
                file.inputStream().use { input -> check(input.copyTo(out,65536)==t.bytes) }
            }
            val name=contentResolver.query(uri,arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),null,null,null)
                ?.use { if(it.moveToFirst()) it.getString(0) else null } ?: t.item.title
            check(!t.cancel)
            check(contentResolver.update(uri,ContentValues().apply {put(MediaStore.MediaColumns.IS_PENDING,0)},null,null)==1)
            return t.item.copy(title=name,extra="saved\n${t.mime}\n$uri\n${t.bytes}")
        } catch(e:Exception) {
            contentResolver.delete(uri,null,null)
            throw e
        }
    }
}

internal class Restart:IOException()
internal class Denied:IOException()

internal fun receive(t:Transfer,file:File,tag:File,update:()->Unit) {
    val offset=file.length()
    t.bytes=offset
    val saved=if(offset>0 && tag.exists()) tag.readLines() else emptyList()
    val validator=saved.firstOrNull().orEmpty()
    if(offset>0 && !validator.startsWith('"')) throw Restart()
    var address=t.url
    for(hop in 0..5) {
        check(!t.cancel && !t.pause)
        val conn=URL(address).openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects=false
            conn.useCaches=false
            conn.connectTimeout=15000
            conn.readTimeout=20000
            conn.setRequestProperty("Accept-Encoding","identity")
            t.agent?.takeUnless { it.any(Char::isISOControl) }?.let { conn.setRequestProperty("User-Agent",it) }
            if(hop==0) t.credentials?.takeUnless { it.any(Char::isISOControl) }?.let { conn.setRequestProperty("Cookie",it) }
            if(offset>0) {
                conn.setRequestProperty("Range","bytes=$offset-")
                conn.setRequestProperty("If-Range",validator)
            }
            val code=conn.responseCode
            if(code in listOf(301,302,303,307,308)) {
                val next=URL(conn.url,requireNotNull(conn.getHeaderField("Location"))).toString()
                address=Address.web(next)?.takeIf { it.startsWith("https://") } ?: throw Denied()
                continue
            }
            if(code==401 || code==403) throw Denied()
            val etag=conn.getHeaderField("ETag").orEmpty()
            val length=conn.contentLengthLong
            if(offset>0) {
                if(code!=206 || etag!=validator || saved.getOrNull(1)!=address) throw Restart()
                t.total=validRange(conn.getHeaderField("Content-Range"),offset,length)
                if(t.total<=0) throw Restart()
            } else {
                check(code==200)
                t.total=length.coerceAtLeast(0)
                if(!t.private && etag.length in 2..512 && etag.startsWith('"') && etag.endsWith('"') && !etag.any(Char::isISOControl)) tag.writeText(etag+"\n"+address)
            }
            check(conn.contentEncoding==null || conn.contentEncoding.equals("identity",true))
            if(conn.contentType?.startsWith("text/html")==true && t.mime!="text/html") throw Denied()
            conn.inputStream.use { input ->
                java.io.FileOutputStream(file,offset>0).use { output ->
                    val buffer=ByteArray(65536)
                    var last=System.nanoTime()/1000000
                    var previous=offset
                    while(true){
                        check(!t.cancel && !t.pause)
                        val count=input.read(buffer)
                        if(count<0) break
                        output.write(buffer,0,count)
                        t.bytes+=count
                        val now=System.nanoTime()/1000000
                        if(now-last>=650) {
                            t.speed=(t.bytes-previous)*1000/(now-last)
                            previous=t.bytes
                            last=now
                            update()
                        }
                    }
                }
            }
            check(t.bytes>0 && (t.total==0L || t.bytes==t.total))
        } finally { conn.disconnect() }
        check(!t.cancel && !t.pause)

        return
    }
    throw IOException()
}
