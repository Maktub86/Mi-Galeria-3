package com.migaleria.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

// Editor de fotos: recortar, girar/voltear, dibujar y luz y color.
// Se guarda como copia (al lado de la original) o encima de la original.
class PhotoEditorActivity : Activity() {

    private lateinit var canvasView: EditCanvasView
    private lateinit var panel: LinearLayout
    private lateinit var tabsRow: LinearLayout
    private lateinit var undoBtn: TextView
    private lateinit var uri: Uri
    private var name = "foto.jpg"
    private var relPath = ""
    private var date = 0L

    private var base: Bitmap? = null
    private val history = ArrayList<Bitmap>()
    private var tab = -1
    private var changed = false

    // Luz y color
    private var brightness = 0   // -100..100
    private var contrast = 100   // 50..150 (%)
    private var saturation = 100 // 0..200 (%)
    private var warmth = 0       // -100..100

    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val colors = intArrayOf(
        0xFFE53935.toInt(), 0xFFFB8C00.toInt(), 0xFFFDD835.toInt(), 0xFF43A047.toInt(),
        0xFF1E88E5.toInt(), 0xFF8E24AA.toInt(), 0xFFEC407A.toInt(), Color.WHITE, Color.BLACK
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        uri = intent.data ?: run { finish(); return }
        name = intent.getStringExtra("name") ?: "foto.jpg"
        relPath = intent.getStringExtra("relPath") ?: ""
        date = intent.getLongExtra("date", 0L)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(0xFF0E0F12.toInt())

        // Barra de arriba: cerrar, deshacer, guardar
        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.setPadding(dp(4), dp(6), dp(8), dp(6))
        top.addView(topBtn("✕") { askClose() })
        val title = TextView(this)
        title.text = "Editar"
        title.textSize = 17f
        title.setTextColor(Color.WHITE)
        top.addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))
        undoBtn = topBtn("↶ Deshacer") { undo() }
        top.addView(undoBtn)
        val save = topBtn("Guardar") { askSave() }
        save.background = rounded(0xFF1E88E5.toInt(), dp(16).toFloat())
        val slp = LinearLayout.LayoutParams(WRAP, WRAP)
        slp.leftMargin = dp(6)
        top.addView(save, slp)
        root.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))

        canvasView = EditCanvasView(this)
        canvasView.onChanged = {
            changed = true
            updateUndo()
        }
        root.addView(canvasView, LinearLayout.LayoutParams(MATCH, 0, 1f))

        // Opciones de la herramienta elegida
        panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setPadding(dp(12), dp(8), dp(12), dp(4))
        panel.setBackgroundColor(0xFF17181C.toInt())
        root.addView(panel, LinearLayout.LayoutParams(MATCH, WRAP))

        // Herramientas
        tabsRow = LinearLayout(this)
        tabsRow.orientation = LinearLayout.HORIZONTAL
        tabsRow.setBackgroundColor(0xFF17181C.toInt())
        tabsRow.setPadding(0, dp(2), 0, dp(14))
        val names = arrayOf("✂️\nRecortar", "🔄\nGirar", "✏️\nDibujar", "☀️\nLuz y color")
        for (i in names.indices) {
            val t = TextView(this)
            t.text = names[i]
            t.textSize = 12f
            t.gravity = Gravity.CENTER
            t.setTextColor(Color.WHITE)
            t.setPadding(0, dp(8), 0, dp(8))
            t.setOnClickListener { selectTab(i) }
            tabsRow.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        root.addView(tabsRow, LinearLayout.LayoutParams(MATCH, WRAP))

        setContentView(root)
        updateUndo()

        val loading = Toast.makeText(this, "Abriendo…", Toast.LENGTH_SHORT)
        loading.show()
        val app = applicationContext
        executor.execute {
            val b = loadFull(app, uri, 3200)
            handler.post {
                if (b == null) {
                    Toast.makeText(this, "No se pudo abrir la foto", Toast.LENGTH_LONG).show()
                    finish()
                    return@post
                }
                base = if (b.isMutable) b else b.copy(Bitmap.Config.ARGB_8888, false)
                canvasView.bitmap = base
                selectTab(0)
            }
        }
    }

    override fun onBackPressed() {
        askClose()
    }

    private fun topBtn(text: String, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 15f
        t.setTextColor(Color.WHITE)
        t.setPadding(dp(12), dp(7), dp(12), dp(7))
        t.setOnClickListener { onClick() }
        return t
    }

    private fun chip(text: String, on: Boolean = false, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 14f
        t.setTextColor(Color.WHITE)
        t.gravity = Gravity.CENTER
        t.setPadding(dp(14), dp(9), dp(14), dp(9))
        t.background = rounded(if (on) 0xFF1E88E5.toInt() else 0xFF2C2E34.toInt(), dp(18).toFloat())
        t.setOnClickListener { onClick() }
        return t
    }

    private fun chipRow(views: List<View>): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        for (v in views) {
            val lp = LinearLayout.LayoutParams(WRAP, WRAP)
            lp.rightMargin = dp(8)
            row.addView(v, lp)
        }
        val sc = HorizontalScrollView(this)
        sc.isHorizontalScrollBarEnabled = false
        sc.addView(row)
        return sc
    }

    private fun updateUndo() {
        val can = history.isNotEmpty() || canvasView.strokes.isNotEmpty()
        undoBtn.alpha = if (can) 1f else 0.35f
    }

    // Guarda el estado actual para poder deshacer (como mucho 4 pasos, por memoria)
    private fun pushHistory() {
        val b = base ?: return
        history.add(b)
        while (history.size > 4) history.removeAt(0)
    }

    private fun setBase(b: Bitmap) {
        base = b
        canvasView.bitmap = b
        changed = true
        updateUndo()
    }

    private fun undo() {
        if (tab == 2 && canvasView.undoStroke()) {
            updateUndo()
            return
        }
        if (history.isEmpty()) return
        base = history.removeAt(history.size - 1)
        canvasView.bitmap = base
        if (tab == 0) canvasView.resetCrop()
        updateUndo()
    }

    // Antes de cambiar de herramienta, los dibujos se quedan pintados en la foto
    private fun commitStrokes() {
        if (canvasView.strokes.isEmpty()) return
        val baked = canvasView.bakeStrokes() ?: return
        pushHistory()
        setBase(baked)
    }

    private fun selectTab(i: Int) {
        if (base == null) return
        if (tab == 2 && i != 2) commitStrokes()
        tab = i
        for (k in 0 until tabsRow.childCount) {
            (tabsRow.getChildAt(k) as TextView).setTextColor(if (k == i) 0xFF64B5F6.toInt() else Color.WHITE)
        }
        panel.removeAllViews()
        when (i) {
            0 -> showCropPanel()
            1 -> showRotatePanel()
            2 -> showDrawPanel()
            else -> showColorPanel()
        }
    }

    // ---------- Recortar ----------
    private fun showCropPanel() {
        canvasView.mode = EditCanvasView.Mode.CROP
        canvasView.cropAspect = 0f
        val ratios = listOf("Libre" to 0f, "1:1" to 1f, "4:3" to 4f / 3f, "3:4" to 3f / 4f, "16:9" to 16f / 9f, "9:16" to 9f / 16f)
        val chips = ArrayList<TextView>()
        fun paint(sel: Int) {
            for (k in chips.indices) chips[k].background = rounded(if (k == sel) 0xFF1E88E5.toInt() else 0xFF2C2E34.toInt(), dp(18).toFloat())
        }
        for (k in ratios.indices) {
            chips.add(chip(ratios[k].first, k == 0) {
                canvasView.cropAspect = ratios[k].second
                paint(k)
            })
        }
        panel.addView(chipRow(chips))
        val apply = chip("✓ Aplicar recorte", true) {
            val c = canvasView.croppedBitmap() ?: return@chip
            if (c == base) return@chip
            pushHistory()
            setBase(c)
            canvasView.cropAspect = canvasView.cropAspect
        }
        val lp = LinearLayout.LayoutParams(MATCH, WRAP)
        lp.topMargin = dp(8)
        lp.bottomMargin = dp(4)
        panel.addView(apply, lp)
    }

    // ---------- Girar ----------
    private fun showRotatePanel() {
        canvasView.mode = EditCanvasView.Mode.VIEW
        fun transform(m: Matrix) {
            val b = base ?: return
            pushHistory()
            setBase(Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true))
        }
        panel.addView(
            chipRow(
                listOf(
                    chip("↺ Izquierda") { transform(Matrix().apply { postRotate(-90f) }) },
                    chip("↻ Derecha") { transform(Matrix().apply { postRotate(90f) }) },
                    chip("⇋ Espejo") { transform(Matrix().apply { postScale(-1f, 1f) }) },
                    chip("⇅ Voltear") { transform(Matrix().apply { postScale(1f, -1f) }) }
                )
            )
        )
        addSpace()
    }

    // ---------- Dibujar ----------
    private fun showDrawPanel() {
        canvasView.mode = EditCanvasView.Mode.DRAW
        val swatches = ArrayList<View>()
        val views = ArrayList<View>()
        fun paintSel() {
            for (k in swatches.indices) {
                val g = rounded(colors[k], dp(16).toFloat())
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
            val wrap = FrameLayout(this)
            wrap.addView(v, FrameLayout.LayoutParams(dp(32), dp(32)))
            views.add(wrap)
        }
        paintSel()
        panel.addView(chipRow(views))
        val label = TextView(this)
        label.setTextColor(Color.WHITE)
        label.textSize = 13f
        label.text = "Grosor: " + canvasView.penSizeDp.toInt()
        label.setPadding(0, dp(8), 0, 0)
        panel.addView(label)
        val sb = SeekBar(this)
        sb.max = 38
        sb.progress = canvasView.penSizeDp.toInt() - 2
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                canvasView.penSizeDp = (p + 2).toFloat()
                label.text = "Grosor: " + (p + 2)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        panel.addView(sb)
    }

    // ---------- Luz y color ----------
    private fun colorFilter(): ColorMatrixColorFilter? {
        if (brightness == 0 && contrast == 100 && saturation == 100 && warmth == 0) return null
        val m = ColorMatrix()
        m.setSaturation(saturation / 100f)
        val c = contrast / 100f
        val t = (1f - c) * 128f + brightness * 1.5f
        m.postConcat(ColorMatrix(floatArrayOf(
            c, 0f, 0f, 0f, t,
            0f, c, 0f, 0f, t,
            0f, 0f, c, 0f, t,
            0f, 0f, 0f, 1f, 0f
        )))
        val w = warmth * 0.35f
        m.postConcat(ColorMatrix(floatArrayOf(
            1f, 0f, 0f, 0f, w,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, -w,
            0f, 0f, 0f, 1f, 0f
        )))
        return ColorMatrixColorFilter(m)
    }

    private fun showColorPanel() {
        canvasView.mode = EditCanvasView.Mode.VIEW
        val sliders = ArrayList<Pair<SeekBar, () -> Int>>()
        fun slider(title: String, min: Int, max: Int, get: () -> Int, set: (Int) -> Unit) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            val l = TextView(this)
            l.text = title
            l.textSize = 13f
            l.setTextColor(Color.WHITE)
            row.addView(l, LinearLayout.LayoutParams(dp(92), WRAP))
            val sb = SeekBar(this)
            sb.max = max - min
            sb.progress = get() - min
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    set(p + min)
                    changed = true
                    canvasView.filter = colorFilter()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
            row.addView(sb, LinearLayout.LayoutParams(0, WRAP, 1f))
            panel.addView(row)
            sliders.add(sb to { get() - min })
        }
        slider("Brillo", -100, 100, { brightness }, { brightness = it })
        slider("Contraste", 50, 150, { contrast }, { contrast = it })
        slider("Saturación", 0, 200, { saturation }, { saturation = it })
        slider("Calidez", -100, 100, { warmth }, { warmth = it })
        fun refreshSliders() {
            for ((sb, g) in sliders) sb.progress = g()
            canvasView.filter = colorFilter()
        }
        panel.addView(
            chipRow(
                listOf(
                    chip("Blanco y negro") { saturation = 0; changed = true; refreshSliders() },
                    chip("Vivo") { saturation = 140; contrast = 115; changed = true; refreshSliders() },
                    chip("Cálido") { warmth = 45; changed = true; refreshSliders() },
                    chip("Frío") { warmth = -45; changed = true; refreshSliders() },
                    chip("Quitar ajustes") { brightness = 0; contrast = 100; saturation = 100; warmth = 0; refreshSliders() }
                )
            )
        )
    }

    private fun addSpace() {
        val v = View(this)
        panel.addView(v, LinearLayout.LayoutParams(MATCH, dp(12)))
    }

    // ---------- Cerrar y guardar ----------
    private fun askClose() {
        if (!changed && canvasView.strokes.isEmpty()) {
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setMessage("¿Salir sin guardar los cambios?")
            .setPositiveButton("Salir") { _, _ -> finish() }
            .setNegativeButton("Seguir editando", null)
            .show()
    }

    private fun askSave() {
        if (base == null) return
        AlertDialog.Builder(this)
            .setTitle("Guardar")
            .setItems(arrayOf("📄  Guardar como copia (la original no se toca)", "💾  Sustituir la original")) { _, which ->
                if (which == 0) save(false) else {
                    AlertDialog.Builder(this)
                        .setMessage("La foto original se cambiará por la editada. ¿Seguro?")
                        .setPositiveButton("Sí, sustituir") { _, _ -> save(true) }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun finalBitmap(): Bitmap? {
        val b = canvasView.bakeStrokes() ?: return null
        val f = colorFilter() ?: return b
        val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        p.colorFilter = f
        Canvas(out).drawBitmap(b, 0f, 0f, p)
        return out
    }

    // Datos de la foto original que se conservan (fecha, cámara, ubicación…)
    private val keepTags = arrayOf(
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF
    )

    private fun readExif(): Map<String, String> {
        val m = HashMap<String, String>()
        try {
            val canLoc = checkSelfPermission(android.Manifest.permission.ACCESS_MEDIA_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
            contentResolver.openInputStream(if (canLoc) MediaStore.setRequireOriginal(uri) else uri)?.use {
                val e = ExifInterface(it)
                for (t in keepTags) e.getAttribute(t)?.let { v -> m[t] = v }
            }
        } catch (e: Exception) {
            // sin datos
        }
        return m
    }

    private fun writeExif(target: Uri, tags: Map<String, String>) {
        try {
            contentResolver.openFileDescriptor(target, "rw")?.use { pfd ->
                val e = ExifInterface(pfd.fileDescriptor)
                for ((k, v) in tags) e.setAttribute(k, v)
                e.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                e.saveAttributes()
            }
        } catch (e: Exception) {
            // no pasa nada
        }
    }

    private fun save(overwrite: Boolean) {
        val toast = Toast.makeText(this, "Guardando…", Toast.LENGTH_SHORT)
        toast.show()
        executor.execute {
            var newKey: String? = null
            val ok = try {
                val bmp = finalBitmap() ?: throw Exception()
                val png = name.endsWith(".png", true)
                val bos = ByteArrayOutputStream()
                bmp.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, bos)
                val bytes = bos.toByteArray()
                val tags = if (png) emptyMap() else readExif()
                if (overwrite) {
                    contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: throw Exception()
                    if (!png) writeExif(uri, tags)
                } else {
                    val dot = name.lastIndexOf('.')
                    val baseName = if (dot > 0) name.substring(0, dot) else name
                    val ext = if (png) ".png" else ".jpg"
                    val cv = ContentValues()
                    cv.put(MediaStore.MediaColumns.DISPLAY_NAME, baseName + "_editada" + ext)
                    cv.put(MediaStore.MediaColumns.MIME_TYPE, if (png) "image/png" else "image/jpeg")
                    cv.put(MediaStore.MediaColumns.RELATIVE_PATH, if (relPath.startsWith("DCIM/") || relPath.startsWith("Pictures/")) relPath else Storage.CAMERA_DIR)
                    if (date > 0) cv.put(MediaStore.Images.Media.DATE_TAKEN, date)
                    cv.put(MediaStore.MediaColumns.IS_PENDING, 1)
                    val target = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: throw Exception()
                    contentResolver.openOutputStream(target)?.use { it.write(bytes) } ?: throw Exception()
                    if (!png) writeExif(target, tags)
                    val done = ContentValues()
                    done.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    contentResolver.update(target, done, null, null)
                    newKey = "i" + (target.lastPathSegment ?: "")
                }
                true
            } catch (e: Throwable) {
                false
            }
            handler.post {
                if (ok) {
                    Toast.makeText(this, if (overwrite) "Foto guardada" else "Copia guardada", Toast.LENGTH_SHORT).show()
                    val data = Intent()
                    if (newKey != null) data.putExtra("newKey", newKey)
                    setResult(RESULT_OK, data)
                    finish()
                } else {
                    Toast.makeText(
                        this,
                        if (overwrite) "No se pudo sustituir la original. Prueba a guardar como copia." else "No se pudo guardar",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }
}
