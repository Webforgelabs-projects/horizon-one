package app.horizon.one

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.util.AtomicFile
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

private object Wallpaper {
    val worker = Executors.newSingleThreadExecutor()
    var cache = WeakReference<Bitmap>(null)
    var radius = -1

    fun load(file: File, blur: Int): Bitmap? {
        if (radius == blur) cache.get()?.let { return it }
        val source = AtomicFile(file).openRead().use { BitmapFactory.decodeStream(it) } ?: return null
        val result = if (blur == 0) source else {
            val ratio = minOf(1f, 720f / max(source.width, source.height))
            val w = max(1, (source.width * ratio).roundToInt())
            val h = max(1, (source.height * ratio).roundToInt())
            val input = IntArray(w * h)
            Bitmap.createScaledBitmap(source, w, h, true).getPixels(input, 0, w, 0, 0, w, h)
            val output = IntArray(input.size)
            val r = max(1, blur / 4)
            repeat(2) {
                pass(input, output, w, h, r)
                pass(output, input, h, w, r)
            }
            Bitmap.createBitmap(input, w, h, Bitmap.Config.ARGB_8888)
        }
        cache = WeakReference(result)
        radius = blur
        return result
    }

    // Transpose as we write so the next pass also reads contiguous rows.
    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val count = 2 * r + 1
        for (y in 0 until h) {
            var red = 0
            var green = 0
            var blue = 0
            for (x in -r until w + r) {
                val pixel = src[y * w + x.coerceIn(0, w - 1)]
                red += Color.red(pixel)
                green += Color.green(pixel)
                blue += Color.blue(pixel)
                if (x < r) continue
                dst[(x - r) * h + y] = Color.rgb(red / count, green / count, blue / count)
                val old = src[y * w + (x - 2 * r).coerceAtLeast(0)]
                red -= Color.red(old)
                green -= Color.green(old)
                blue -= Color.blue(old)
            }
        }
    }
}

internal val MainActivity.wallFile get() = File(noBackupFilesDir, "home.jpg")
internal val imageDefaults = mapOf("zoom" to 0, "x" to 50, "y" to 50, "dim" to 25, "blur" to 0)

internal fun MainActivity.resetHomeImage() {
    val file = wallFile
    Wallpaper.worker.execute {
        Wallpaper.cache.clear()
        AtomicFile(file).delete()
    }
    change("home.image", "false")
    for ((key, value) in imageDefaults) change("home.$key", value.toString())
}

internal fun MainActivity.chooseWallpaper() {
    pick(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        type = "image/*"
        addCategory(Intent.CATEGORY_OPENABLE)
    }) { data ->
        val uri = data?.data?.takeIf { it.scheme == "content" } ?: return@pick
        val target = AtomicFile(wallFile)
        Wallpaper.worker.execute {
            val success = runCatching {
                val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                    val (w, h) = info.size.width to info.size.height
                    require(w in 1..65535 && h in 1..65535)
                    val scale = minOf(1f, 1600f / max(w, h))
                    decoder.setTargetSize(max(1, (w * scale).roundToInt()), max(1, (h * scale).roundToInt()))
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                val stream = target.startWrite()
                try {
                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 93, stream))
                    target.finishWrite(stream)
                    Wallpaper.cache.clear()
                } catch (error: Throwable) {
                    target.failWrite(stream)
                    throw error
                }
            }.isSuccess
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (success) {
                    change("home.image", "true")
                    for (key in listOf("zoom", "x", "y")) change("home.$key", imageDefaults.getValue(key).toString())
                    if (screen == "personalization" || screen == "home") render()
                } else notice(b("Couldn’t open this image", "Не удалось открыть изображение"))
            }
        }
    }
}

internal fun MainActivity.bindWallpaper(parent: FrameLayout): HomeImage? {
    if (setting("home.image", "false") != "true") return null
    return HomeImage(this).also {
        parent.addView(it, 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        it.load()
    }
}

internal class HomeImage(private val host: MainActivity) : View(host) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val rect = RectF()
    private var bitmap: Bitmap? = null
    private var requested = -1
    val values = imageDefaults.mapValues { (key, value) ->
        host.setting("home.$key", "").toIntOrNull()?.coerceIn(0, 100) ?: value
    }.toMutableMap()

    private val refresh = Runnable { load() }
    fun adjust(key: String, value: Int) {
        values[key] = value
        if (key == "blur") {
            removeCallbacks(refresh)
            postDelayed(refresh, 100)
        } else invalidate()
    }

    fun load() {
        val blur = values.getValue("blur")
        if (requested == blur) return
        requested = blur
        val file = host.wallFile
        Wallpaper.worker.execute {
            val photo = runCatching { Wallpaper.load(file, blur) }.getOrNull()
            host.runOnUiThread {
                if (requested == blur && !host.isDestroyed) {
                    bitmap = photo
                    invalidate()
                }
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val image = bitmap ?: return
        val scale = max(width.toFloat() / image.width, height.toFloat() / image.height) *
            (1 + values.getValue("zoom") / 100f)
        val w = image.width * scale
        val h = image.height * scale
        val x = (width - w) * values.getValue("x") / 100f
        val y = (height - h) * values.getValue("y") / 100f
        rect.set(x, y, x + w, y + h)
        canvas.drawBitmap(image, null, rect, paint)
        canvas.drawColor(Color.argb(values.getValue("dim") * 2, 0, 0, 0))
        canvas.drawColor(if (host.dark()) 0x88000000.toInt() else 0xb0ffffff.toInt())
    }
}
