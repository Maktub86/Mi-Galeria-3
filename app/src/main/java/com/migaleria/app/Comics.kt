package com.migaleria.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import com.github.junrar.Archive
import com.github.junrar.rarfile.FileHeader
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

// ---------------- Lista de cómics: todo lo que haya en DCIM/Comics (y sus subcarpetas) ----------------

data class ComicFile(val file: File, val title: String, val series: String)

object ComicRepo {
    const val DIR = "DCIM/Comics"
    private val extra = listOf("DCIM/Cómics")
    private val exts = setOf("cbr", "cbz", "pdf")

    @Volatile
    var items: List<ComicFile> = emptyList()

    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    fun loadAsync(c: Context, done: () -> Unit) {
        executor.execute {
            val list = scan()
            items = list
            handler.post { done() }
        }
    }

    private fun scan(): List<ComicFile> {
        if (!Storage.hasAllFiles()) return emptyList()
        val out = ArrayList<ComicFile>()
        for (d in listOf(DIR) + extra) {
            val base = File(Storage.root(), d)
            if (!base.isDirectory) continue
            base.walkTopDown().filter { it.isFile && exts.contains(it.extension.lowercase()) }.forEach { f ->
                val parent = f.parentFile
                val series = if (parent == null || parent == base) "" else parent.relativeTo(base).path
                out.add(ComicFile(f, f.nameWithoutExtension, series))
            }
        }
        return out.sortedWith(Comparator { a, b ->
            val s = NaturalOrder.compare(a.series, b.series)
            if (s != 0) s else NaturalOrder.compare(a.title, b.title)
        })
    }
}

// Orden "natural": pagina2 antes que pagina10
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ei = i
                while (ei < a.length && a[ei].isDigit()) ei++
                var ej = j
                while (ej < b.length && b[ej].isDigit()) ej++
                val na = a.substring(i, ei).trimStart('0')
                val nb = b.substring(j, ej).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
                i = ei
                j = ej
            } else {
                val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (c != 0) return c
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}

// Por dónde va cada cómic
object ComicProgress {
    private fun prefs(c: Context) = c.getSharedPreferences("comics", Context.MODE_PRIVATE)
    fun page(c: Context, f: File): Int = prefs(c).getInt("p_" + f.absolutePath, 0)
    fun total(c: Context, f: File): Int = prefs(c).getInt("t_" + f.absolutePath, 0)
    fun save(c: Context, f: File, page: Int, total: Int) {
        prefs(c).edit().putInt("p_" + f.absolutePath, page).putInt("t_" + f.absolutePath, total).apply()
    }
}

// ---------------- Abrir un cómic (CBR = RAR, CBZ = ZIP, o PDF) ----------------

class ComicException(msg: String) : Exception(msg)

abstract class ComicSource : Closeable {
    abstract val pageCount: Int
    abstract fun page(index: Int, maxSide: Int): Bitmap?

    companion object {
        private val imageExts = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

        fun isImageName(name: String): Boolean {
            val n = name.replace('\\', '/')
            if (n.startsWith("__MACOSX/") || n.substringAfterLast('/').startsWith(".")) return false
            return imageExts.contains(n.substringAfterLast('.', "").lowercase())
        }

        // Se mira cómo empieza el archivo, no la extensión (hay .cbr que en realidad son ZIP)
        fun open(file: File): ComicSource {
            val head = ByteArray(5)
            val n = FileInputStream(file).use { it.read(head) }
            if (n < 4) throw ComicException("El archivo está vacío o dañado")
            return when {
                head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() -> ZipComic(file)
                head[0] == 'R'.code.toByte() && head[1] == 'a'.code.toByte() && head[2] == 'r'.code.toByte() -> RarComic(file)
                head[0] == '%'.code.toByte() && head[1] == 'P'.code.toByte() && head[2] == 'D'.code.toByte() -> PdfComic(file)
                else -> throw ComicException("No reconozco el formato de este archivo")
            }
        }

        // Decodifica una página sin pasarse de memoria
        fun decode(bytes: ByteArray, maxSide: Int): Bitmap? {
            val o = BitmapFactory.Options()
            o.inJustDecodeBounds = true
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            if (o.outWidth <= 0 || o.outHeight <= 0) return null
            var sample = 1
            while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2
            val o2 = BitmapFactory.Options()
            o2.inSampleSize = sample
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o2) ?: return null
            val big = maxOf(bmp.width, bmp.height)
            if (big <= maxSide) return bmp
            val k = maxSide.toFloat() / big
            val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt().coerceAtLeast(1), (bmp.height * k).toInt().coerceAtLeast(1), true)
            if (scaled != bmp) bmp.recycle()
            return scaled
        }
    }
}

private class ZipComic(file: File) : ComicSource() {
    private val zip = ZipFile(file)
    private val entries: List<ZipEntry> = zip.entries().toList()
        .filter { !it.isDirectory && isImageName(it.name) }
        .sortedWith(Comparator { a, b -> NaturalOrder.compare(a.name, b.name) })

    init {
        if (entries.isEmpty()) throw ComicException("Este cómic no tiene páginas")
    }

    override val pageCount: Int get() = entries.size

    @Synchronized
    override fun page(index: Int, maxSide: Int): Bitmap? {
        val e = entries.getOrNull(index) ?: return null
        val bytes = zip.getInputStream(e).use { it.readBytes() }
        return decode(bytes, maxSide)
    }

    override fun close() {
        zip.close()
    }
}

private class RarComic(file: File) : ComicSource() {
    private val archive: Archive
    private val headers: List<FileHeader>

    init {
        try {
            archive = Archive(file)
        } catch (e: Exception) {
            val name = e.javaClass.simpleName
            throw ComicException(
                when {
                    name.contains("V5", true) -> "Este CBR está en formato RAR5 y no lo puedo abrir. Conviértelo a CBZ (con un programa como Calibre o 7-Zip) y vuelve a meterlo."
                    name.contains("Encrypt", true) || name.contains("Password", true) -> "Este cómic tiene contraseña"
                    else -> "No se pudo abrir este CBR"
                }
            )
        }
        if (archive.isEncrypted) throw ComicException("Este cómic tiene contraseña")
        headers = archive.fileHeaders
            .filter { !it.isDirectory && isImageName(it.fileName) }
            .sortedWith(Comparator { a, b -> NaturalOrder.compare(a.fileName, b.fileName) })
        if (headers.isEmpty()) throw ComicException("Este cómic no tiene páginas")
    }

    override val pageCount: Int get() = headers.size

    @Synchronized
    override fun page(index: Int, maxSide: Int): Bitmap? {
        val h = headers.getOrNull(index) ?: return null
        val bos = ByteArrayOutputStream()
        archive.extractFile(h, bos)
        return decode(bos.toByteArray(), maxSide)
    }

    override fun close() {
        archive.close()
    }
}

private class PdfComic(file: File) : ComicSource() {
    private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try {
        PdfRenderer(pfd)
    } catch (e: Exception) {
        pfd.close()
        throw ComicException("No se pudo abrir este PDF (puede que tenga contraseña)")
    }

    override val pageCount: Int get() = renderer.pageCount

    @Synchronized
    override fun page(index: Int, maxSide: Int): Bitmap? {
        if (index < 0 || index >= renderer.pageCount) return null
        renderer.openPage(index).use { p ->
            val k = maxSide.toFloat() / maxOf(p.width, p.height)
            val w = (p.width * k).toInt().coerceAtLeast(1)
            val h = (p.height * k).toInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bmp
        }
    }

    override fun close() {
        renderer.close()
        pfd.close()
    }
}

// ---------------- Portadas (se guardan para no sacarlas cada vez) ----------------

object ComicCovers {
    private fun cacheFile(c: Context, f: File): File {
        val key = (f.absolutePath + "|" + f.length() + "|" + f.lastModified()).hashCode().toUInt().toString(16)
        val dir = File(c.cacheDir, "covers")
        dir.mkdirs()
        return File(dir, "$key.jpg")
    }

    // Se llama en segundo plano
    fun load(c: Context, f: File): Bitmap? {
        val cached = cacheFile(c, f)
        if (cached.exists()) {
            val b = BitmapFactory.decodeFile(cached.absolutePath)
            if (b != null) return b
        }
        return try {
            ComicSource.open(f).use { src ->
                val b = src.page(0, 480) ?: return null
                try {
                    FileOutputStream(cached).use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                } catch (e: Exception) {
                    // sin caché, no pasa nada
                }
                b
            }
        } catch (e: Throwable) {
            null
        }
    }
}
