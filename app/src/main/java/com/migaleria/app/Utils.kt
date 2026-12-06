package com.migaleria.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.Size
import android.view.ViewGroup
import java.util.concurrent.Executors

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun rounded(color: Int, radiusPx: Float): GradientDrawable {
    val d = GradientDrawable()
    d.setColor(color)
    d.cornerRadius = radiusPx
    return d
}

// Forma del icono de una carpeta: 0 = redondeado, 1 = círculo, 2 = cuadrado
fun folderShape(color: Int, shape: Int, sizePx: Int): GradientDrawable {
    val d = GradientDrawable()
    d.setColor(color)
    if (shape == 1) {
        d.shape = GradientDrawable.OVAL
    } else {
        d.shape = GradientDrawable.RECTANGLE
        d.cornerRadius = if (shape == 2) sizePx * 0.06f else sizePx * 0.24f
    }
    return d
}

fun textColorFor(bg: Int): Int {
    val lum = (0.299 * Color.red(bg) + 0.587 * Color.green(bg) + 0.114 * Color.blue(bg)) / 255.0
    return if (lum > 0.6) Color.BLACK else Color.WHITE
}

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    val m = s / 60
    return "%d:%02d".format(m, s % 60)
}

// Carga una foto reducida (lado mayor de unos maxSide píxeles) y la gira según sus datos EXIF.
fun loadFull(c: Context, uri: Uri, maxSide: Int): Bitmap? {
    try {
        val bounds = BitmapFactory.Options()
        bounds.inJustDecodeBounds = true
        c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) {
            sample *= 2
        }
        val opts = BitmapFactory.Options()
        opts.inSampleSize = sample
        var decoded: Bitmap? = null
        c.contentResolver.openInputStream(uri)?.use { decoded = BitmapFactory.decodeStream(it, null, opts) }
        val b = decoded ?: return null
        var degrees = 0
        try {
            c.contentResolver.openInputStream(uri)?.use {
                val exif = ExifInterface(it)
                val o = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                degrees = when (o) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            }
        } catch (e: Exception) {
            // sin datos de giro
        }
        if (degrees == 0) return b
        val m = Matrix()
        m.postRotate(degrees.toFloat())
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    } catch (e: Exception) {
        return null
    }
}

// Carga miniaturas en segundo plano con una pequeña memoria para que el scroll vaya fluido
object ThumbLoader {
    private val executor = Executors.newFixedThreadPool(3)
    private val handler = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun cached(key: String): Bitmap? = cache.get(key)

    // Para que se vuelva a sacar la miniatura de una foto que se ha editado
    fun forget(key: String) {
        cache.remove(key)
    }

    fun request(app: Context, item: MediaItem, sizePx: Int, onDone: (Bitmap?) -> Unit) {
        executor.execute {
            val pdf = item.pdf
            val bmp: Bitmap? = try {
                if (pdf != null) ComicCovers.load(app, pdf)
                else app.contentResolver.loadThumbnail(item.uri, Size(sizePx, sizePx), null)
            } catch (e: Throwable) {
                null
            }
            if (bmp != null) cache.put(item.key, bmp)
            handler.post { onDone(bmp) }
        }
    }
}
