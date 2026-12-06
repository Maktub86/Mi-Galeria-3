package com.migaleria.app

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.media.MediaScannerConnection
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

// Editor de PDF: pintar/escribir a mano encima, girar páginas y quitar páginas.
// Al guardar sigue siendo el mismo PDF: el texto original se conserva y lo dibujado
// se añade encima como una capa. Solo si eso falla se guarda cada página como imagen.
class PdfEditorActivity : Activity() {

    private class PageState {
        var deleted = false
        var rot = 0                // giros de 90° añadidos (0..3)
        var overlay: File? = null  // lo dibujado, en PNG transparente, sin el giro añadido
    }

    private lateinit var file: File
    private lateinit var canvasView: EditCanvasView
    private lateinit var pageTv: TextView
    private lateinit var penBtn: TextView
    private lateinit var deleteBtn: TextView
    private lateinit var drawOptions: LinearLayout

    private var pfd: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null
    private val pages = ArrayList<PageState>()
    private val ptW = ArrayList<Int>()
    private val ptH = ArrayList<Int>()
    private var index = 0
    private var changed = false
    private var drawing = false
    private val renderW = 1500

    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var tmpDir: File

    private val colors = intArrayOf(
        0xFFE53935.toInt(), 0xFF1E88E5.toInt(), 0xFF43A047.toInt(), 0xFFFDD835.toInt(),
        0xFF8E24AA.toInt(), Color.BLACK, Color.WHITE
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        file = File(intent.getStringExtra("path") ?: "")
        tmpDir = File(cacheDir, "pdfedit")
        tmpDir.deleteRecursively()
        tmpDir.mkdirs()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(0xFF0E0F12.toInt())

        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.setPadding(dp(4), dp(6), dp(8), dp(6))
        top.addView(btn("✕") { askClose() })
        val title = TextView(this)
        title.text = "Editar PDF"
        title.textSize = 17f
        title.setTextColor(Color.WHITE)
        top.addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))
        val save = btn("Guardar") { askSave() }
        save.background = rounded(0xFF1E88E5.toInt(), dp(16).toFloat())
        top.addView(save)
        root.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))

        canvasView = EditCanvasView(this)
        canvasView.onChanged = { changed = true }
        canvasView.onSwipe = { dir -> go(index + dir) }
        root.addView(canvasView, LinearLayout.LayoutParams(MATCH, 0, 1f))

        // Navegación entre páginas
        val nav = LinearLayout(this)
        nav.orientation = LinearLayout.HORIZONTAL
        nav.gravity = Gravity.CENTER_VERTICAL
        nav.setBackgroundColor(0xFF17181C.toInt())
        nav.setPadding(dp(8), dp(4), dp(8), dp(4))
        nav.addView(btn("◀") { go(index - 1) })
        pageTv = TextView(this)
        pageTv.setTextColor(Color.WHITE)
        pageTv.textSize = 14f
        pageTv.gravity = Gravity.CENTER
        nav.addView(pageTv, LinearLayout.LayoutParams(0, WRAP, 1f))
        nav.addView(btn("▶") { go(index + 1) })
        root.addView(nav, LinearLayout.LayoutParams(MATCH, WRAP))

        // Opciones del lápiz
        drawOptions = LinearLayout(this)
        drawOptions.orientation = LinearLayout.VERTICAL
        drawOptions.setBackgroundColor(0xFF17181C.toInt())
        drawOptions.setPadding(dp(12), dp(4), dp(12), dp(4))
        drawOptions.visibility = View.GONE
        buildDrawOptions()
        root.addView(drawOptions, LinearLayout.LayoutParams(MATCH, WRAP))

        // Herramientas
        val tools = LinearLayout(this)
        tools.orientation = LinearLayout.HORIZONTAL
        tools.setBackgroundColor(0xFF17181C.toInt())
        tools.setPadding(0, dp(2), 0, dp(14))
        penBtn = tool("✏️\nDibujar") { toggleDraw() }
        tools.addView(penBtn, LinearLayout.LayoutParams(0, WRAP, 1f))
        tools.addView(tool("↶\nDeshacer") { if (!canvasView.undoStroke()) Toast.makeText(this, "Nada que deshacer en esta página", Toast.LENGTH_SHORT).show() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        tools.addView(tool("↻\nGirar página") { rotatePage() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        deleteBtn = tool("🗑\nQuitar página") { toggleDelete() }
        tools.addView(deleteBtn, LinearLayout.LayoutParams(0, WRAP, 1f))
        root.addView(tools, LinearLayout.LayoutParams(MATCH, WRAP))

        setContentView(root)

        try {
            val p = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            pfd = p
            val r = PdfRenderer(p)
            renderer = r
            for (i in 0 until r.pageCount) {
                pages.add(PageState())
                r.openPage(i).use {
                    ptW.add(it.width)
                    ptH.add(it.height)
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "No se pudo abrir este PDF (puede que tenga contraseña)", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        if (pages.isEmpty()) {
            finish()
            return
        }
        show(0)
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.execute {
            try {
                renderer?.close()
                pfd?.close()
            } catch (e: Exception) {
                // nada
            }
        }
        executor.shutdown()
    }

    override fun onBackPressed() {
        askClose()
    }

    private fun btn(text: String, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 15f
        t.setTextColor(Color.WHITE)
        t.setPadding(dp(14), dp(8), dp(14), dp(8))
        t.setOnClickListener { onClick() }
        return t
    }

    private fun tool(text: String, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 12f
        t.gravity = Gravity.CENTER
        t.setTextColor(Color.WHITE)
        t.setPadding(0, dp(8), 0, dp(8))
        t.setOnClickListener { onClick() }
        return t
    }

    private fun buildDrawOptions() {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val swatches = ArrayList<View>()
        fun paintSel() {
            for (k in swatches.indices) {
                val g = rounded(colors[k], dp(15).toFloat())
                if (colors[k] == canvasView.penColor) g.setStroke(dp(3), 0xFF64B5F6.toInt()) else g.setStroke(dp(1), 0x55FFFFFF)
                swatches[k].background = g
            }
        }
        for (k in colors.indices) {
            val v = View(this)
            v.setOnClickListener {
                canvasView.penColor = colors[k]
                paintSel()
            }
            swatches.add(v)
            val lp = LinearLayout.LayoutParams(dp(30), dp(30))
            lp.rightMargin = dp(8)
            row.addView(v, lp)
        }
        // Rotulador fluorescente (amarillo transparente) para subrayar
        val marker = TextView(this)
        marker.text = "🖍 Subrayar"
        marker.textSize = 13f
        marker.setTextColor(Color.WHITE)
        marker.setPadding(dp(12), dp(6), dp(12), dp(6))
        marker.background = rounded(0xFF2C2E34.toInt(), dp(15).toFloat())
        marker.setOnClickListener {
            canvasView.penColor = 0x66FFEB3B
            canvasView.penSizeDp = 18f
            paintSel()
        }
        row.addView(marker)
        canvasView.penSizeDp = 3f
        paintSel()
        val sc = HorizontalScrollView(this)
        sc.isHorizontalScrollBarEnabled = false
        sc.addView(row)
        drawOptions.addView(sc)
        val sb = SeekBar(this)
        sb.max = 28
        sb.progress = 1
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) canvasView.penSizeDp = (p + 2).toFloat()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        drawOptions.addView(sb)
    }

    private fun toggleDraw() {
        drawing = !drawing
        canvasView.mode = if (drawing) EditCanvasView.Mode.DRAW else EditCanvasView.Mode.VIEW
        drawOptions.visibility = if (drawing) View.VISIBLE else View.GONE
        penBtn.setTextColor(if (drawing) 0xFF64B5F6.toInt() else Color.WHITE)
        if (drawing) Toast.makeText(this, "Para pasar de página usa ◀ ▶", Toast.LENGTH_SHORT).show()
    }

    private fun rotated(b: Bitmap, quarters: Int): Bitmap {
        val q = ((quarters % 4) + 4) % 4
        if (q == 0) return b
        val m = Matrix()
        m.postRotate(90f * q)
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    private fun renderH(i: Int): Int = (renderW.toFloat() * ptH[i] / ptW[i]).toInt().coerceAtLeast(1)

    // Página del PDF original con lo dibujado encima, sin el giro añadido
    private fun pageBase(i: Int): Bitmap? {
        val r = renderer ?: return null
        val w = renderW
        val h = renderH(i)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        synchronized(r) {
            r.openPage(i).use { it.render(bmp, Rect(0, 0, w, h), null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
        }
        val o = pages[i].overlay
        if (o != null && o.exists()) {
            BitmapFactory.decodeFile(o.absolutePath)?.let { Canvas(bmp).drawBitmap(it, null, Rect(0, 0, w, h), null) }
        }
        return bmp
    }

    // Tal y como se ve (con el giro añadido)
    private fun pageBitmap(i: Int): Bitmap? = pageBase(i)?.let { rotated(it, pages[i].rot) }

    // Guarda lo dibujado en la página actual (en su capa) antes de irse de ella
    private fun commitPage() {
        if (canvasView.strokes.isEmpty()) return
        val shown = canvasView.bitmap ?: return
        val i = index
        val layer = Bitmap.createBitmap(shown.width, shown.height, Bitmap.Config.ARGB_8888)
        val cv = Canvas(layer)
        for (st in canvasView.strokes) cv.drawPath(st.path, st.paint)
        canvasView.strokes.clear()
        // Se deshace el giro para guardarlo en la orientación de la página original
        val back = rotated(layer, -pages[i].rot)
        val w = renderW
        val h = renderH(i)
        val merged = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val mc = Canvas(merged)
        val old = pages[i].overlay
        if (old != null && old.exists()) BitmapFactory.decodeFile(old.absolutePath)?.let { mc.drawBitmap(it, null, Rect(0, 0, w, h), null) }
        mc.drawBitmap(back, null, Rect(0, 0, w, h), null)
        val f = File(tmpDir, "o$i.png")
        FileOutputStream(f).use { merged.compress(Bitmap.CompressFormat.PNG, 100, it) }
        pages[i].overlay = f
        changed = true
    }

    private fun show(i: Int) {
        index = i
        canvasView.bitmap = pageBitmap(i)
        canvasView.dimmed = pages[i].deleted
        updateLabels()
    }

    private fun go(i: Int) {
        if (i < 0 || i >= pages.size) return
        commitPage()
        show(i)
    }

    private fun updateLabels() {
        val gone = pages.count { it.deleted }
        pageTv.text = "Página " + (index + 1) + " de " + pages.size + (if (pages[index].deleted) "  ·  se quitará" else "") +
            (if (gone > 0 && !pages[index].deleted) "  ·  " + gone + " quitada" + (if (gone > 1) "s" else "") else "")
        deleteBtn.text = if (pages[index].deleted) "♻️\nRecuperar" else "🗑\nQuitar página"
    }

    private fun rotatePage() {
        commitPage()
        pages[index].rot = (pages[index].rot + 1) % 4
        changed = true
        show(index)
    }

    private fun toggleDelete() {
        val st = pages[index]
        if (!st.deleted && pages.count { !it.deleted } <= 1) {
            Toast.makeText(this, "El PDF tiene que tener al menos una página", Toast.LENGTH_SHORT).show()
            return
        }
        st.deleted = !st.deleted
        changed = true
        canvasView.dimmed = st.deleted
        updateLabels()
    }

    private fun askClose() {
        if (!changed && canvasView.strokes.isEmpty()) {
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setMessage("¿Salir sin guardar los cambios del PDF?")
            .setPositiveButton("Salir") { _, _ -> finish() }
            .setNegativeButton("Seguir editando", null)
            .show()
    }

    private fun askSave() {
        commitPage()
        if (!Storage.hasAllFiles()) {
            Storage.askAllFiles(this, "Para guardar el PDF, Mi Galería necesita acceso a los archivos del móvil.")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Guardar PDF")
            .setMessage("Se guarda como PDF normal: el texto se sigue pudiendo seleccionar y lo que has dibujado queda encima.")
            .setPositiveButton("Guardar como copia") { _, _ -> save(false) }
            .setNeutralButton("Sustituir el original") { _, _ ->
                AlertDialog.Builder(this)
                    .setMessage("El PDF original se cambiará por el editado. ¿Seguro?")
                    .setPositiveButton("Sí, sustituir") { _, _ -> save(true) }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun save(overwrite: Boolean) {
        Toast.makeText(this, "Guardando PDF…", Toast.LENGTH_SHORT).show()
        executor.execute {
            val dir = file.parentFile ?: Storage.root()
            val tmp = File(dir, "." + file.nameWithoutExtension + ".tmp.pdf")
            var target: File? = null
            var asImages = false
            val ok = try {
                try {
                    saveKeepingText(tmp)
                } catch (e: Throwable) {
                    tmp.delete()
                    saveAsImages(tmp)
                    asImages = true
                }
                val t = if (overwrite) file else freeFile(dir, file.nameWithoutExtension + " (editado)", ".pdf")
                if (overwrite) {
                    renderer?.close()
                    pfd?.close()
                    renderer = null
                    pfd = null
                    // Primero se aparta el original; solo se borra cuando el nuevo ya está en su sitio
                    val backup = File(dir, "." + file.name + ".bak")
                    if (!file.renameTo(backup)) throw Exception()
                    if (!tmp.renameTo(t)) {
                        backup.renameTo(file)
                        throw Exception()
                    }
                    backup.delete()
                } else if (!tmp.renameTo(t)) {
                    throw Exception()
                }
                target = t
                MediaScannerConnection.scanFile(applicationContext, arrayOf(t.absolutePath), null, null)
                true
            } catch (e: Throwable) {
                tmp.delete()
                false
            }
            handler.post {
                if (ok) {
                    Toast.makeText(
                        this,
                        "Guardado: " + (target?.name ?: "") + (if (asImages) "\n(este PDF no dejaba añadir capas: se ha guardado con las páginas como imagen)" else ""),
                        Toast.LENGTH_LONG
                    ).show()
                    setResult(RESULT_OK)
                    finish()
                } else {
                    Toast.makeText(this, "No se pudo guardar el PDF", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // Abre el PDF original, quita y gira páginas y pone lo dibujado encima. El texto se conserva.
    private fun saveKeepingText(out: File) {
        PDFBoxResourceLoader.init(applicationContext)
        PDDocument.load(file).use { doc ->
            for (i in pages.indices) {
                val st = pages[i]
                if (st.deleted) continue
                val page = doc.getPage(i)
                val r0 = page.rotation
                val o = st.overlay
                if (o != null && o.exists()) {
                    val layer = BitmapFactory.decodeFile(o.absolutePath) ?: continue
                    // La capa está como se ve la página; se pasa a la orientación interna del PDF
                    val inner = rotated(layer, -(r0 / 90))
                    val box = page.cropBox
                    val img = LosslessFactory.createFromImage(doc, inner)
                    PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                        cs.drawImage(img, box.lowerLeftX, box.lowerLeftY, box.width, box.height)
                    }
                }
                if (st.rot != 0) page.rotation = (r0 + st.rot * 90) % 360
            }
            for (i in pages.indices.reversed()) {
                if (pages[i].deleted) doc.removePage(i)
            }
            doc.save(out)
        }
    }

    // Plan B: cada página como imagen (para PDF que no dejan añadir capas)
    private fun saveAsImages(out: File) {
        val doc = PdfDocument()
                var n = 0
                for (i in pages.indices) {
                    if (pages[i].deleted) continue
                    val bmp = pageBitmap(i) ?: continue
                    // Tamaño de la hoja en puntos, igual que el original (y girado si se giró)
                    val k = ptW[i].toFloat() / renderW
                    val wPt = (bmp.width * k).toInt().coerceAtLeast(1)
                    val hPt = (bmp.height * k).toInt().coerceAtLeast(1)
                    n++
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(wPt, hPt, n).create())
                    page.canvas.drawBitmap(bmp, null, Rect(0, 0, wPt, hPt), null)
                    doc.finishPage(page)
                    bmp.recycle()
                }
                FileOutputStream(out).use { doc.writeTo(it) }
                doc.close()
    }

    private fun freeFile(dir: File, base: String, ext: String): File {
        var f = File(dir, base + ext)
        var n = 2
        while (f.exists()) {
            f = File(dir, "$base $n$ext")
            n++
        }
        return f
    }
}
