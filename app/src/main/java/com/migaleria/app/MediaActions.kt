package com.migaleria.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Acciones sobre fotos, vídeos y PDF: compartir, establecer como, información, renombrar…
object MediaActions {

    fun fileUri(c: Context, f: File): Uri = FileProvider.getUriForFile(c, c.packageName + ".files", f)

    fun mimeOf(item: MediaItem): String = when {
        item.pdf != null -> "application/pdf"
        item.isVideo -> "video/*"
        else -> "image/*"
    }

    private fun shareUri(c: Context, item: MediaItem): Uri {
        val pdf = item.pdf
        return if (pdf != null) fileUri(c, pdf) else item.uri
    }

    // ---------- Compartir ----------
    fun share(a: Activity, items: List<MediaItem>) {
        if (items.isEmpty()) return
        try {
            val i: Intent
            if (items.size == 1) {
                i = Intent(Intent.ACTION_SEND)
                i.type = mimeOf(items[0])
                i.putExtra(Intent.EXTRA_STREAM, shareUri(a, items[0]))
            } else {
                i = Intent(Intent.ACTION_SEND_MULTIPLE)
                val types = items.map { mimeOf(it) }.toSet()
                i.type = if (types.size == 1) types.first() else "*/*"
                i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(items.map { shareUri(a, it) }))
            }
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            a.startActivity(Intent.createChooser(i, "Compartir"))
        } catch (e: Exception) {
            Toast.makeText(a, "No se pudo compartir", Toast.LENGTH_SHORT).show()
        }
    }

    fun shareFile(a: Activity, f: File, mime: String) {
        try {
            val i = Intent(Intent.ACTION_SEND)
            i.type = mime
            i.putExtra(Intent.EXTRA_STREAM, fileUri(a, f))
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            a.startActivity(Intent.createChooser(i, "Compartir"))
        } catch (e: Exception) {
            Toast.makeText(a, "No se pudo compartir", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- Establecer como (fondo de pantalla, foto de contacto…) ----------
    fun setAs(a: Activity, item: MediaItem) {
        try {
            val i = Intent(Intent.ACTION_ATTACH_DATA)
            i.setDataAndType(item.uri, "image/*")
            i.putExtra("mimeType", "image/*")
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            a.startActivity(Intent.createChooser(i, "Establecer como"))
        } catch (e: Exception) {
            Toast.makeText(a, "No hay apps para esto", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- Abrir con otra app ----------
    fun openWith(a: Activity, item: MediaItem) {
        try {
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(shareUri(a, item), mimeOf(item))
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            a.startActivity(Intent.createChooser(i, "Abrir con"))
        } catch (e: Exception) {
            Toast.makeText(a, "No hay otra app para abrirlo", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- Información ----------
    private fun sizeText(bytes: Long): String = when {
        bytes <= 0 -> "—"
        bytes < 1024 * 1024 -> String.format(Locale("es"), "%.0f KB", bytes / 1024.0)
        else -> String.format(Locale("es"), "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    private fun dateText(ms: Long): String =
        if (ms <= 0) "—" else SimpleDateFormat("EEEE d 'de' MMMM 'de' yyyy, HH:mm", Locale("es", "ES")).format(Date(ms))

    fun info(a: Activity, item: MediaItem) {
        val pdf = item.pdf
        if (pdf != null) {
            fileInfo(a, pdf, item.relPath)
            return
        }
        val lines = ArrayList<String>()
        lines.add("📄 Nombre: " + item.name)
        lines.add("📅 Fecha: " + dateText(item.date))
        var size = 0L
        var w = 0
        var h = 0
        try {
            a.contentResolver.query(
                item.uri,
                arrayOf(MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT),
                null, null, null
            )?.use { cur ->
                if (cur.moveToFirst()) {
                    size = cur.getLong(0)
                    w = cur.getInt(1)
                    h = cur.getInt(2)
                }
            }
        } catch (e: Exception) {
            // sin datos
        }
        lines.add("💾 Tamaño: " + sizeText(size))
        if (w > 0 && h > 0) {
            val mp = w.toLong() * h / 1_000_000.0
            lines.add("📐 Resolución: " + w + " × " + h + (if (!item.isVideo) String.format(Locale("es"), "  (%.1f MP)", mp) else ""))
        }
        if (item.isVideo) lines.add("⏱ Duración: " + formatDuration(item.durationMs))
        lines.add("📁 Carpeta del móvil: " + (if (item.relPath.isEmpty()) "—" else item.relPath))

        var lat: Double? = null
        var lon: Double? = null
        if (!item.isVideo) {
            try {
                val canLoc = a.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
                val uri = if (canLoc) MediaStore.setRequireOriginal(item.uri) else item.uri
                a.contentResolver.openInputStream(uri)?.use { input ->
                    val exif = ExifInterface(input)
                    val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim() ?: ""
                    val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim() ?: ""
                    val cam = if (model.startsWith(make, true)) model else (make + " " + model).trim()
                    if (cam.isNotEmpty()) lines.add("📷 Cámara: " + cam)
                    val details = ArrayList<String>()
                    exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.toDoubleOrNull()?.let { details.add(String.format(Locale("es"), "f/%.1f", it)) }
                    exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.toDoubleOrNull()?.let {
                        details.add(if (it < 1) "1/" + Math.round(1 / it) + " s" else String.format(Locale("es"), "%.1f s", it))
                    }
                    exif.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS)?.let { details.add("ISO $it") }
                    exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH)?.let { f ->
                        val p = f.split("/")
                        val mm = if (p.size == 2) (p[0].toDoubleOrNull() ?: 0.0) / (p[1].toDoubleOrNull() ?: 1.0) else (f.toDoubleOrNull() ?: 0.0)
                        if (mm > 0) details.add(String.format(Locale("es"), "%.1f mm", mm))
                    }
                    if (details.isNotEmpty()) lines.add("⚙️ " + details.joinToString("  ·  "))
                    val ll = FloatArray(2)
                    @Suppress("DEPRECATION")
                    if (exif.getLatLong(ll)) {
                        lat = ll[0].toDouble()
                        lon = ll[1].toDouble()
                        lines.add(String.format(Locale.US, "📍 Ubicación: %.5f, %.5f", lat, lon))
                    }
                }
            } catch (e: Exception) {
                // sin EXIF
            }
        }

        val b = AlertDialog.Builder(a)
            .setTitle("Información")
            .setMessage(lines.joinToString("\n\n"))
            .setPositiveButton("Cerrar", null)
        val la = lat
        val lo = lon
        if (la != null && lo != null) {
            b.setNeutralButton("Ver en el mapa") { _, _ ->
                try {
                    a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$la,$lo?q=$la,$lo")))
                } catch (e: Exception) {
                    Toast.makeText(a, "No hay app de mapas", Toast.LENGTH_SHORT).show()
                }
            }
        }
        b.show()
    }

    fun fileInfo(a: Activity, f: File, folder: String? = null) {
        val lines = ArrayList<String>()
        lines.add("📄 Nombre: " + f.name)
        lines.add("📅 Fecha: " + dateText(f.lastModified()))
        lines.add("💾 Tamaño: " + sizeText(f.length()))
        try {
            ComicSource.open(f).use { lines.add("📖 Páginas: " + it.pageCount) }
        } catch (e: Throwable) {
            // no se pudo contar
        }
        lines.add("📁 Carpeta del móvil: " + (folder ?: (f.parentFile?.relativeTo(Storage.root())?.path + "/")))
        AlertDialog.Builder(a)
            .setTitle("Información")
            .setMessage(lines.joinToString("\n\n"))
            .setPositiveButton("Cerrar", null)
            .show()
    }

    // ---------- Renombrar ----------
    fun rename(a: Activity, item: MediaItem, done: () -> Unit) {
        val dot = item.name.lastIndexOf('.')
        val base = if (dot > 0) item.name.substring(0, dot) else item.name
        val ext = if (dot > 0) item.name.substring(dot) else ""
        val et = EditText(a)
        et.inputType = InputType.TYPE_CLASS_TEXT
        et.setText(base)
        et.setSelectAllOnFocus(true)
        AlertDialog.Builder(a)
            .setTitle("Cambiar nombre")
            .setView(et)
            .setPositiveButton("Guardar") { _, _ ->
                val nb = Storage.safeName(et.text.toString())
                val newName = nb + ext
                if (newName == item.name) return@setPositiveButton
                if (!Storage.hasAllFiles()) {
                    Storage.askAllFiles(a, "Para cambiar el nombre de los archivos, Mi Galería necesita acceso a los archivos del móvil.")
                    return@setPositiveButton
                }
                val pdf = item.pdf
                val ok = try {
                    if (pdf != null) {
                        val target = File(pdf.parentFile, newName)
                        !target.exists() && pdf.renameTo(target)
                    } else {
                        val cv = ContentValues()
                        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, newName)
                        a.contentResolver.update(item.uri, cv, null, null) > 0
                    }
                } catch (e: Exception) {
                    false
                }
                if (ok) {
                    if (pdf == null) MediaRepo.replace(mapOf(item.key to item.copy(name = newName)))
                    done()
                } else {
                    Toast.makeText(a, "No se pudo cambiar el nombre (¿ya existe otro igual?)", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ---------- Menú de un PDF (en Descargas y en el lector) ----------
    fun pdfMenu(a: Activity, item: MediaItem, title: String, done: () -> Unit) {
        val f = item.pdf ?: return
        val options = arrayOf("📖  Abrir", "✏️  Editar PDF", "📤  Compartir", "ℹ️  Información", "✎  Cambiar nombre", "↗  Abrir con…", "🗑  Borrar")
        AlertDialog.Builder(a)
            .setTitle(title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openPdf(a, f)
                    1 -> editPdf(a, f)
                    2 -> share(a, listOf(item))
                    3 -> fileInfo(a, f, item.relPath)
                    4 -> rename(a, item, done)
                    5 -> openWith(a, item)
                    else -> AlertDialog.Builder(a)
                        .setTitle("¿Seguro?")
                        .setMessage("Se borra del móvil \"" + f.name + "\". No se puede deshacer.")
                        .setPositiveButton("Sí, borrar") { _, _ ->
                            if (f.delete()) done() else Toast.makeText(a, "No se pudo borrar", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    fun openPdf(a: Activity, f: File) {
        val i = Intent(a, ComicActivity::class.java)
        i.putExtra("path", f.absolutePath)
        i.putExtra("title", f.nameWithoutExtension)
        a.startActivity(i)
    }

    fun editPdf(a: Activity, f: File) {
        val i = Intent(a, PdfEditorActivity::class.java)
        i.putExtra("path", f.absolutePath)
        a.startActivity(i)
    }
}
