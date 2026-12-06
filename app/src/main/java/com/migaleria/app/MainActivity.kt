package com.migaleria.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

class MainActivity : Activity() {

    private val reqPerm = 1
    private val reqBg = 2

    private lateinit var root: FrameLayout
    private lateinit var bgImage: ImageView
    private lateinit var bgShade: View
    private lateinit var content: LinearLayout
    private var appliedBg = ""
    private var fg = Color.WHITE

    private class DesktopItem(
        val id: String,
        val label: String,
        val icon: String,
        val color: Int,
        val shape: Int,
        val folder: Folder?
    )

    private val tileViews = LinkedHashMap<String, View>()

    private val palette = listOf(
        0xFF1E88E5.toInt(), 0xFF25D366.toInt(), 0xFF8E24AA.toInt(), 0xFFE53935.toInt(),
        0xFFFBC02D.toInt(), 0xFFFB8C00.toInt(), 0xFFEC4899.toInt(), 0xFF00897B.toInt(),
        0xFF6D4C41.toInt(), 0xFF757575.toInt(), 0xFF29B6F6.toInt(), 0xFF9CCC65.toInt()
    )

    private lateinit var scroller: ScrollView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        root = FrameLayout(this)

        bgImage = ImageView(this)
        bgImage.scaleType = ImageView.ScaleType.CENTER_CROP
        bgImage.visibility = View.GONE
        root.addView(bgImage, FrameLayout.LayoutParams(MATCH, MATCH))

        bgShade = View(this)
        bgShade.setBackgroundColor(0x55000000)
        bgShade.visibility = View.GONE
        root.addView(bgShade, FrameLayout.LayoutParams(MATCH, MATCH))

        content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(dp(6), dp(6), dp(6), dp(24))
        scroller = ScrollView(this)
        scroller.isVerticalScrollBarEnabled = false
        scroller.overScrollMode = View.OVER_SCROLL_NEVER
        scroller.addView(content)
        root.addView(scroller, FrameLayout.LayoutParams(MATCH, MATCH))

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        applyBackground()
        if (hasPermission()) {
            render()
            loadAll()
        } else {
            renderNoPermission()
        }
    }

    // Lee fotos y cómics; con acceso a los archivos, pone al día las carpetas de DCIM
    private fun loadAll() {
        MediaRepo.loadAsync(this) {
            render()
            FolderOps.syncAll(this) { render() }
        }
        if (Storage.hasAllFiles()) {
            ComicRepo.loadAsync(this) { render() }
            DownloadsRepo.loadAsync { render() }
        } else {
            val p = getSharedPreferences("galeria", MODE_PRIVATE)
            if (!p.getBoolean("askedAllFiles", false)) {
                p.edit().putBoolean("askedAllFiles", true).apply()
                Storage.askAllFiles(
                    this,
                    "Para que tus carpetas sean carpetas de verdad dentro de DCIM (y se vean igual en el ordenador) " +
                        "y para poder leer tus cómics, Mi Galería necesita acceso a los archivos del móvil."
                )
            }
        }
    }

    // ---------------- Permiso ----------------
    private fun neededPermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= 33) {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    private fun hasPermission(): Boolean {
        for (p in neededPermissions()) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false
        }
        return true
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == reqPerm) {
            if (hasPermission()) {
                render()
                loadAll()
            } else {
                Toast.makeText(this, "Sin permiso no puedo mostrar tus fotos", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun renderNoPermission() {
        content.removeAllViews()
        content.addView(headerRow())
        val msg = TextView(this)
        msg.text = "Mi Galería necesita permiso para ver tus fotos y vídeos.\nSolo se leen en tu móvil, no se envían a ningún sitio."
        msg.textSize = 15f
        styleText(msg)
        msg.setPadding(dp(12), dp(24), dp(12), dp(12))
        content.addView(msg)
        val btn = Button(this)
        btn.text = "Dar permiso"
        btn.setOnClickListener { requestPermissions(neededPermissions() + Manifest.permission.ACCESS_MEDIA_LOCATION, reqPerm) }
        content.addView(btn)
    }

    // ---------------- Fondo ----------------
    private fun applyBackground() {
        val mode = BackgroundStore.get(this)
        if (mode == appliedBg) return
        appliedBg = mode
        if (mode.startsWith("img:")) {
            val bmp = loadFull(this, Uri.parse(mode.substring(4)), 1600)
            if (bmp != null) {
                bgImage.setImageBitmap(bmp)
                bgImage.visibility = View.VISIBLE
                bgShade.visibility = View.VISIBLE
                root.setBackgroundColor(Color.BLACK)
                fg = Color.WHITE
                return
            }
        }
        bgImage.visibility = View.GONE
        bgShade.visibility = View.GONE
        val idx = if (mode.startsWith("preset:")) (mode.substring(7).toIntOrNull() ?: 0) else 0
        val p = BackgroundStore.presets[idx.coerceIn(0, BackgroundStore.presets.size - 1)]
        root.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(p.top, p.bottom))
        val avg = Color.rgb(
            (Color.red(p.top) + Color.red(p.bottom)) / 2,
            (Color.green(p.top) + Color.green(p.bottom)) / 2,
            (Color.blue(p.top) + Color.blue(p.bottom)) / 2
        )
        fg = textColorFor(avg)
    }

    // Texto legible sobre el fondo elegido (blanco con sombra en fondos oscuros, negro en claros)
    private fun styleText(tv: TextView) {
        tv.setTextColor(fg)
        if (fg == Color.WHITE) {
            tv.setShadowLayer(4f, 0f, 1f, Color.BLACK)
        } else {
            tv.setShadowLayer(0f, 0f, 0f, 0)
        }
    }

    private fun refresh() {
        if (hasPermission()) render() else renderNoPermission()
    }

    private fun showBackgroundDialog() {
        val holder = arrayOfNulls<AlertDialog>(1)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16), dp(8), dp(16), dp(8))

        val pick = TextView(this)
        pick.text = "📷 Elegir una imagen de mi galería…"
        pick.textSize = 15f
        pick.setTextColor(Color.WHITE)
        pick.setPadding(dp(12), dp(12), dp(12), dp(12))
        pick.background = rounded(0xFF546E7A.toInt(), dp(12).toFloat())
        pick.setOnClickListener {
            holder[0]?.dismiss()
            pickBackgroundImage()
        }
        box.addView(pick)

        val presets = BackgroundStore.presets
        val cols = 4
        var i = 0
        while (i < presets.size) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.setPadding(0, dp(10), 0, 0)
            for (c in 0 until cols) {
                val idx = i + c
                if (idx < presets.size) {
                    val p = presets[idx]
                    val cell = LinearLayout(this)
                    cell.orientation = LinearLayout.VERTICAL
                    cell.gravity = Gravity.CENTER_HORIZONTAL

                    val sw = View(this)
                    val g = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(p.top, p.bottom))
                    g.cornerRadius = dp(12).toFloat()
                    g.setStroke(dp(1), 0x66888888)
                    sw.background = g
                    cell.addView(sw, LinearLayout.LayoutParams(dp(56), dp(56)))

                    val nm = TextView(this)
                    nm.text = p.name
                    nm.textSize = 11f
                    nm.gravity = Gravity.CENTER
                    nm.maxLines = 1
                    cell.addView(nm, LinearLayout.LayoutParams(MATCH, WRAP))

                    cell.setOnClickListener {
                        BackgroundStore.set(this, "preset:" + idx)
                        applyBackground()
                        refresh()
                        holder[0]?.dismiss()
                    }
                    row.addView(cell, LinearLayout.LayoutParams(0, WRAP, 1f))
                } else {
                    row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                }
            }
            box.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
            i += cols
        }

        val sv = ScrollView(this)
        sv.addView(box)
        val dlg = AlertDialog.Builder(this)
            .setTitle("Fondo del escritorio")
            .setView(sv)
            .setNegativeButton("Cerrar", null)
            .create()
        holder[0] = dlg
        dlg.show()
    }

    private fun pickBackgroundImage() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "image/*"
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        try {
            startActivityForResult(i, reqBg)
        } catch (e: Exception) {
            Toast.makeText(this, "No se pudo abrir el selector de imágenes", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == reqBg && resultCode == RESULT_OK) {
            val uri = data?.data
            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (e: Exception) {
                    // algunas fuentes no lo permiten
                }
                BackgroundStore.set(this, "img:" + uri.toString())
                applyBackground()
                refresh()
            }
        }
    }

    // ---------------- Escritorio ----------------
    private fun headerButton(label: String, onClick: () -> Unit): TextView {
        val b = TextView(this)
        b.text = label
        b.textSize = 18f
        b.gravity = Gravity.CENTER
        b.setTextColor(Color.WHITE)
        b.setPadding(dp(10), dp(6), dp(10), dp(6))
        b.background = rounded(0x66000000, dp(16).toFloat())
        b.setOnClickListener { onClick() }
        return b
    }

    private fun headerRow(): View {
        val row = FrameLayout(this)
        row.setPadding(dp(6), dp(4), dp(6), dp(10))

        // El título ocupa todo el ancho y va centrado en la pantalla
        val title = TextView(this)
        title.text = "Mi Galería"
        title.textSize = 24f
        title.setTypeface(title.typeface, Typeface.BOLD)
        title.gravity = Gravity.CENTER
        title.setTextColor(fg)
        if (fg == Color.WHITE) {
            title.setShadowLayer(6f, 0f, 2f, Color.BLACK)
        } else {
            title.setShadowLayer(0f, 0f, 0f, 0)
        }
        row.addView(title, FrameLayout.LayoutParams(MATCH, dp(44)))

        // Los botones van a la derecha, encima, sin mover el título
        val buttons = LinearLayout(this)
        buttons.orientation = LinearLayout.HORIZONTAL
        buttons.gravity = Gravity.CENTER_VERTICAL
        buttons.addView(headerButton("⚙️") { showSettingsMenu() })
        val lp = FrameLayout.LayoutParams(WRAP, dp(44))
        lp.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        row.addView(buttons, lp)
        return row
    }

    private fun tile(
        label: String,
        icon: String,
        color: Int,
        shape: Int,
        iconPx: Int,
        framed: Boolean,
        onClick: () -> Unit
    ): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(0, dp(2), 0, dp(2))

        box.addView(iconView(icon, color, shape, iconPx, framed), LinearLayout.LayoutParams(iconPx, iconPx))

        val tv = TextView(this)
        tv.text = label
        tv.textSize = (11f * iconPx / dp(60)).coerceIn(9f, 18f)
        tv.gravity = Gravity.CENTER
        tv.maxLines = 2
        styleText(tv)
        val lp = LinearLayout.LayoutParams(MATCH, WRAP)
        lp.topMargin = dp(3)
        if (label.isEmpty()) tv.visibility = View.GONE
        box.addView(tv, lp)

        box.setOnClickListener { onClick() }
        return box
    }

    // Dibuja un icono: emoji (pack Clásico) o imagen (packs como Kawaii), con o sin marco
    private fun iconView(icon: String, color: Int, shape: Int, iconPx: Int, framed: Boolean): View {
        val frame = FrameLayout(this)
        if (framed) frame.background = folderShape(color, shape, iconPx)
        if (IconPacks.isImage(icon)) {
            val iv = ImageView(this)
            iv.scaleType = ImageView.ScaleType.FIT_CENTER
            iv.setImageBitmap(IconPacks.bitmap(this, icon))
            val inner = if (framed) (iconPx * 0.74f).toInt() else iconPx
            frame.addView(iv, FrameLayout.LayoutParams(inner, inner, Gravity.CENTER))
        } else {
            val ic = TextView(this)
            ic.text = icon
            ic.gravity = Gravity.CENTER
            ic.includeFontPadding = false
            ic.setTextColor(fg)
            ic.setTextSize(TypedValue.COMPLEX_UNIT_PX, iconPx * (if (framed) 0.47f else 0.78f))
            frame.addView(ic, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        return frame
    }

    // Mantener pulsado = coger el icono y arrastrarlo. Si se suelta sin moverlo sale un menú.
    private fun attachDrag(v: View, item: DesktopItem, free: Boolean) {
        var dragging = false
        var moved = false
        var downX = 0f
        var downY = 0f
        val slop = ViewConfiguration.get(this).scaledTouchSlop

        v.setOnLongClickListener {
            dragging = true
            moved = false
            // Deja que el icono se dibuje fuera de su fila mientras se arrastra
            var p = v.parent
            while (p is ViewGroup) {
                p.clipChildren = false
                p = p.parent
            }
            v.parent?.requestDisallowInterceptTouchEvent(true)
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            // Por encima de los demás (bringToFront movería el icono dentro de su fila)
            v.elevation = dp(12).toFloat()
            val par = v.parent
            if (par is View) par.elevation = dp(12).toFloat()
            v.alpha = 0.85f
            v.scaleX = 1.08f
            v.scaleY = 1.08f
            true
        }

        v.setOnTouchListener { view, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    dragging = false
                    moved = false
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragging) {
                        val dx = ev.rawX - downX
                        val dy = ev.rawY - downY
                        if (abs(dx) > slop || abs(dy) > slop) moved = true
                        view.translationX = dx
                        view.translationY = dy
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        dragging = false
                        val mv = moved
                        view.post { dropTile(view, item, mv, free) }
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging = false
                        view.post { refresh() }
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }
    }

    private fun dropTile(view: View, item: DesktopItem, moved: Boolean, free: Boolean) {
        if (!moved) {
            refresh()
            if (item.folder != null) showItemMenu(item)
            return
        }

        if (free) {
            // Modo libre: se guarda dónde lo has soltado
            val d = resources.displayMetrics.density
            val maxX = (resources.displayMetrics.widthPixels - dp(12) - view.width).coerceAtLeast(0).toFloat()
            val nx = view.x.coerceIn(0f, maxX)
            val ny = view.y.coerceAtLeast(0f)
            LayoutStore.setPos(this, item.id, nx / d, ny / d)
            refresh()
            return
        }

        // Cuadrícula: el icono ocupa el sitio del icono más cercano
        if (item.folder == null) {
            refresh()
            return
        }
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        val cx = loc[0] + view.width / 2f
        val cy = loc[1] + view.height / 2f
        var best: String? = null
        var bestD = Float.MAX_VALUE
        for ((id, tv) in tileViews) {
            if (id == item.id) continue
            val l = IntArray(2)
            tv.getLocationOnScreen(l)
            val ox = l[0] + tv.width / 2f
            val oy = l[1] + tv.height / 2f
            val dd = (ox - cx) * (ox - cx) + (oy - cy) * (oy - cy)
            if (dd < bestD) {
                bestD = dd
                best = id
            }
        }
        if (best != null) {
            val ids = ArrayList<String>()
            for (f in sortedFolders()) ids.add(f.id)
            val from = ids.indexOf(item.id)
            val to = ids.indexOf(best)
            if (from >= 0 && to >= 0) {
                ids.removeAt(from)
                ids.add(to, item.id)
                LayoutStore.setOrder(this, ids)
            }
        }
        refresh()
    }

    private fun sortedFolders(): List<Folder> {
        val list = FolderStore.all(this)
        val order = LayoutStore.order(this)
        if (order.isEmpty()) return list
        val idx = HashMap<String, Int>()
        for (i in order.indices) idx[order[i]] = i
        return list.sortedBy { idx[it.id] ?: (1000 + list.indexOf(it)) }
    }

    private fun showItemMenu(item: DesktopItem) {
        val f = item.folder ?: return
        val canDelete = !FolderStore.isCore(f.id)
        val options = ArrayList<String>()
        options.add("✏️  Editar carpeta")
        options.add("🔍  Tamaño")
        options.add("↩  Por defecto")
        options.add(if (canDelete) "🗑  Borrar carpeta" else "🙈  Ocultar carpeta")
        AlertDialog.Builder(this)
            .setTitle(f.name)
            .setItems(options.toTypedArray()) { _, which ->
                when (which) {
                    0 -> showFolderEditor(f)
                    1 -> showSizeDialog(item)
                    2 -> {
                        LayoutStore.clearItem(this, item.id)
                        refresh()
                    }
                    else -> confirmDelete(listOf(f))
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun showSizeDialog(item: DesktopItem) {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), dp(8))

        val cur = LayoutStore.scale(this, item.id).coerceIn(LayoutStore.MIN_SCALE, LayoutStore.MAX_SCALE)
        val label = TextView(this)
        label.text = "Tamaño de este icono: " + cur + " %"
        box.addView(label)

        val note = TextView(this)
        note.text = "Solo cambia este icono. Máximo " + LayoutStore.MAX_SCALE + " % (y nunca más ancho que la pantalla)."
        note.textSize = 12f
        box.addView(note)

        val sb = SeekBar(this)
        sb.max = LayoutStore.MAX_SCALE - LayoutStore.MIN_SCALE
        sb.progress = cur - LayoutStore.MIN_SCALE
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val v = progress + LayoutStore.MIN_SCALE
                label.text = "Tamaño de este icono: " + v + " %"
                if (fromUser) {
                    LayoutStore.setScale(this@MainActivity, item.id, v)
                    refresh()
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        box.addView(sb)

        val dlg = AlertDialog.Builder(this)
            .setTitle("Tamaño del icono")
            .setView(box)
            .setPositiveButton("Listo", null)
            .setNeutralButton("Normal (100 %)", null)
            .create()
        dlg.show()

        val w = dlg.window
        if (w != null) {
            w.setGravity(Gravity.BOTTOM)
            w.setDimAmount(0f)
        }

        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            LayoutStore.setScale(this, item.id, 100)
            dlg.dismiss()
            refresh()
        }
    }

    private fun render() {
        content.removeAllViews()
        tileViews.clear()
        content.addView(headerRow())

        val allFolders = sortedFolders()
        val valid = allFolders.map { it.id }.toSet()
        val hiddenIds = FolderStore.hidden(this)
        val folders = allFolders.filter { !hiddenIds.contains(it.id) }
        val counts = HashMap<String, Int>()
        for (m in MediaRepo.items) {
            val f = FolderStore.folderIdOf(this, m, valid)
            counts[f] = (counts[f] ?: 0) + 1
        }

        // Medidas según los ajustes
        val d = resources.displayMetrics.density
        val avail = resources.displayMetrics.widthPixels - dp(12)
        val gapH = dp(SettingsStore.gapH(this))
        val gapV = dp(SettingsStore.gapV(this))
        val wantPx = dp(SettingsStore.iconSize(this))
        val framed = SettingsStore.framed(this)
        val showCount = SettingsStore.showCount(this)
        val showNames = SettingsStore.showNames(this)
        val colsSetting = SettingsStore.cols(this)
        val free = SettingsStore.free(this)

        val items = ArrayList<DesktopItem>()
        for (f in folders) {
            val n = when (f.id) {
                FolderStore.COMICS -> ComicRepo.items.size
                FolderStore.DESCARGAS -> (counts[f.id] ?: 0) + DownloadsRepo.items.size
                else -> counts[f.id] ?: 0
            }
            val parts = ArrayList<String>()
            if (showNames) parts.add(f.name)
            if (showCount) parts.add(n.toString())
            val label = parts.joinToString("\n")
            items.add(DesktopItem(f.id, label, f.icon, f.color, f.shape, f))
        }
        // La celda de la cuadrícula sale del tamaño GENERAL, no del icono más grande.
        // Así agrandar un icono no agranda ni separa los demás.
        val baseW = minOf(maxOf(wantPx, dp(56)), avail)
        val cols: Int
        val cellW: Int
        if (colsSetting <= 0) {
            cols = maxOf(1, (avail + gapH) / (baseW + gapH))
            cellW = baseW
        } else {
            cols = colsSetting
            val maxW = (avail - (cols - 1) * gapH) / cols
            cellW = maxOf(minOf(baseW, maxW), dp(20))
        }
        val gridW = cols * cellW + (cols - 1) * gapH

        // Tamaño de cada icono (cada uno el suyo, con tope). Un icono grande ocupa
        // varias celdas seguidas en vez de empujar a todos.
        val maxIconPx = minOf(dp(LayoutStore.MAX_ICON_DP), gridW)
        val tileWs = IntArray(items.size)
        val iconPxs = IntArray(items.size)
        val spans = IntArray(items.size)
        val spanWs = IntArray(items.size)
        for (k in items.indices) {
            val want = (wantPx * LayoutStore.scale(this, items[k].id) / 100f).toInt().coerceIn(dp(20), maxIconPx)
            val tw = minOf(maxOf(want, dp(56)), avail)
            var span = (tw + gapH + cellW + gapH - 1) / (cellW + gapH)
            span = span.coerceIn(1, cols)
            val sw = span * cellW + (span - 1) * gapH
            spans[k] = span
            spanWs[k] = sw
            tileWs[k] = if (free) tw else sw
            iconPxs[k] = minOf(want, tileWs[k])
        }

        // Reparto en filas: cada icono ocupa "span" celdas; si no cabe, pasa a la fila siguiente
        val rowOf = IntArray(items.size)
        val colOf = IntArray(items.size)
        var curRow = 0
        var used = 0
        for (k in items.indices) {
            if (used > 0 && used + spans[k] > cols) {
                curRow++
                used = 0
            }
            rowOf[k] = curRow
            colOf[k] = used
            used += spans[k]
        }
        val rowCount = if (items.isEmpty()) 0 else curRow + 1

        // Altura aproximada de cada icono con su nombre
        val estH = IntArray(items.size)
        for (k in items.indices) {
            val lblSp = (11f * iconPxs[k] / dp(60)).coerceIn(9f, 18f)
            val lines = (if (showNames) 1 else 0) + (if (showCount) 1 else 0)
            estH[k] = iconPxs[k] + dp(8) + (if (lines == 0) 0 else dp(6) + (lblSp * d * 1.3f * lines).toInt())
        }

        val views = ArrayList<View>()
        for (k in items.indices) {
            val item = items[k]
            val folder = item.folder
            val v = tile(item.label, item.icon, item.color, item.shape, iconPxs[k], framed) {
                if (folder != null && folder.id == FolderStore.COMICS) {
                    startActivity(Intent(this, ComicLibraryActivity::class.java))
                } else if (folder != null) {
                    val intent = Intent(this, FolderActivity::class.java)
                    intent.putExtra("folder", folder.id)
                    startActivity(intent)
                } else {
                    showFolderEditor(null)
                }
            }
            attachDrag(v, item, free)
            tileViews[item.id] = v
            views.add(v)
        }

        if (!free) {
            // Cuadrícula centrada; las filas se alinean a la izquierda
            val grid = LinearLayout(this)
            grid.orientation = LinearLayout.VERTICAL
            var k = 0
            for (r in 0 until rowCount) {
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                row.isBaselineAligned = false
                while (k < views.size && rowOf[k] == r) {
                    val lp = LinearLayout.LayoutParams(spanWs[k], WRAP)
                    lp.gravity = Gravity.TOP
                    if (colOf[k] + spans[k] < cols) lp.rightMargin = gapH
                    row.addView(views[k], lp)
                    k++
                }
                val rlp = LinearLayout.LayoutParams(WRAP, WRAP)
                if (r < rowCount - 1) rlp.bottomMargin = gapV
                grid.addView(row, rlp)
            }
            val glp = LinearLayout.LayoutParams(gridW, WRAP)
            glp.gravity = Gravity.CENTER_HORIZONTAL
            content.addView(grid, glp)
        } else {
            // Modo libre: cada icono va donde lo dejaste. Los que no has movido
            // empiezan en el sitio que tendrían en la cuadrícula.
            val rowH = IntArray(rowCount)
            for (k in items.indices) {
                if (estH[k] > rowH[rowOf[k]]) rowH[rowOf[k]] = estH[k]
            }
            val x0 = maxOf(0, (avail - gridW) / 2)

            val canvas = FrameLayout(this)
            canvas.clipChildren = false
            var maxBottom = 0
            for (k in items.indices) {
                val id = items[k].id
                var px = 0
                var py = 0
                if (LayoutStore.hasPos(this, id)) {
                    px = (LayoutStore.posX(this, id) * d).toInt()
                    py = (LayoutStore.posY(this, id) * d).toInt()
                } else {
                    var yy = 0
                    for (r in 0 until rowOf[k]) yy += rowH[r] + gapV
                    px = x0 + colOf[k] * (cellW + gapH) + (spanWs[k] - tileWs[k]) / 2
                    py = yy
                }
                px = px.coerceIn(0, maxOf(0, avail - tileWs[k]))
                if (py < 0) py = 0
                val lp = FrameLayout.LayoutParams(tileWs[k], WRAP)
                lp.leftMargin = px
                lp.topMargin = py
                canvas.addView(views[k], lp)
                if (py + estH[k] > maxBottom) maxBottom = py + estH[k]
            }
            // Ocupa la pantalla visible; solo se puede bajar si hay iconos más abajo
            val screenH = if (scroller.height > 0) scroller.height else resources.displayMetrics.heightPixels - dp(48)
            val visible = screenH - dp(44) - dp(6) - dp(24) - dp(4)
            val canvasH = maxOf(visible, maxBottom + dp(8))
            content.addView(canvas, LinearLayout.LayoutParams(MATCH, canvasH))
        }

    }

    // ---------------- Ajustes de aspecto ----------------
    // Menú del botón ⚙️: solo las 4 opciones; cada una abre lo suyo
    private fun showSettingsMenu() {
        val options = arrayOf(
            "🖥  Ajustes del escritorio",
            "🎨  Fondo de escritorio",
            "📁  Crear carpeta",
            "🗑  Borrar carpeta"
        )
        AlertDialog.Builder(this)
            .setTitle("Ajustes")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showSettingsDialog()
                    1 -> showBackgroundDialog()
                    2 -> showCreateDialog()
                    else -> showDeleteFoldersDialog()
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    // Crear carpeta: una nueva, o volver a poner en el escritorio una de las fijas que esté oculta
    private fun showCreateDialog() {
        val hiddenIds = FolderStore.hidden(this)
        val hiddenFolders = FolderStore.all(this).filter { hiddenIds.contains(it.id) }
        if (hiddenFolders.isEmpty()) {
            showFolderEditor(null)
            return
        }
        val options = ArrayList<String>()
        options.add("＋  Carpeta nueva")
        for (f in hiddenFolders) options.add("↩  Volver a poner " + IconPacks.textPrefix(f.icon) + f.name)
        AlertDialog.Builder(this)
            .setTitle("Crear carpeta")
            .setItems(options.toTypedArray()) { _, which ->
                if (which == 0) {
                    showFolderEditor(null)
                } else {
                    val f = hiddenFolders[which - 1]
                    FolderStore.setHidden(this, f.id, false)
                    refresh()
                    Toast.makeText(this, f.name + " vuelve a estar en el escritorio", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // Borrar varias carpetas a la vez. Las fijas (Cámara, Papelera, Cómics) no se borran: se ocultan
    private fun showDeleteFoldersDialog() {
        val hiddenIds = FolderStore.hidden(this)
        val list = sortedFolders().filter { !hiddenIds.contains(it.id) }
        if (list.isEmpty()) {
            Toast.makeText(this, "No hay carpetas en el escritorio", Toast.LENGTH_SHORT).show()
            return
        }
        val names = list.map {
            IconPacks.textPrefix(it.icon) + it.name + (if (FolderStore.isCore(it.id)) "  (se oculta)" else "")
        }.toTypedArray()
        val checked = BooleanArray(list.size)
        AlertDialog.Builder(this)
            .setTitle("Elige las carpetas que quieres borrar")
            .setMultiChoiceItems(names, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("Borrar") { _, _ ->
                val chosen = list.filterIndexed { i, _ -> checked[i] }
                if (chosen.isEmpty()) {
                    Toast.makeText(this, "No has elegido ninguna carpeta", Toast.LENGTH_SHORT).show()
                } else {
                    confirmDelete(chosen)
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // Confirma antes de borrar (las normales) y ocultar (las fijas)
    private fun confirmDelete(folders: List<Folder>) {
        val toDelete = folders.filter { !FolderStore.isCore(it.id) }
        val toHide = folders.filter { FolderStore.isCore(it.id) }
        val sb = StringBuilder()
        if (toDelete.isNotEmpty()) {
            sb.append(if (toDelete.size == 1) "Se borra la carpeta:\n" else "Se borran estas " + toDelete.size + " carpetas:\n")
            for (f in toDelete) sb.append("• ").append(f.name).append("\n")
            sb.append("Las fotos no se borran: pasan a Cámara.\n")
        }
        if (toHide.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append("\n")
            sb.append(if (toHide.size == 1) "Se oculta del escritorio:\n" else "Se ocultan del escritorio:\n")
            for (f in toHide) sb.append("• ").append(f.name).append("\n")
            sb.append("No se pierde nada. Las vuelves a poner en Ajustes > Crear carpeta.")
            if (toHide.any { it.id == FolderStore.CAMARA }) {
                sb.append("\n\nOjo: mientras Cámara esté oculta, las fotos nuevas de la cámara no se verán en el escritorio.")
            }
        }
        val onlyHide = toDelete.isEmpty()
        AlertDialog.Builder(this)
            .setTitle("¿Seguro?")
            .setMessage(sb.toString().trim())
            .setPositiveButton(if (onlyHide) "Sí, ocultar" else "Sí, borrar") { _, _ ->
                for (f in toHide) FolderStore.setHidden(this, f.id, true)
                if (toDelete.isNotEmpty()) FolderOps.deleteFolders(this, toDelete) { refresh() }
                refresh()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showSettingsDialog() {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(4), dp(20), dp(8))

        // Lo que en modo libre no se usa (ahí cada icono se cambia por separado) se pone en gris
        val gridOnly = ArrayList<View>()
        val freeNote = TextView(this)

        fun addSlider(title: String, min: Int, max: Int, value: Int, fmt: (Int) -> String, onChange: (Int) -> Unit) {
            val label = TextView(this)
            label.text = title + ": " + fmt(value)
            label.setPadding(0, dp(12), 0, 0)
            box.addView(label)
            val sb = SeekBar(this)
            sb.max = max - min
            sb.progress = value - min
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val v = progress + min
                    label.text = title + ": " + fmt(v)
                    if (fromUser) {
                        onChange(v)
                        refresh()
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
            box.addView(sb)
            gridOnly.add(label)
            gridOnly.add(sb)
        }

        fun applyFreeState() {
            val free = SettingsStore.free(this)
            for (v in gridOnly) {
                v.isEnabled = !free
                v.alpha = if (free) 0.35f else 1f
            }
            freeNote.visibility = if (free) View.VISIBLE else View.GONE
        }

        // Modo: dos botones grandes, el elegido resaltado
        val modeRow = LinearLayout(this)
        modeRow.orientation = LinearLayout.HORIZONTAL
        val modeBtns = ArrayList<TextView>()
        fun paintModes() {
            val free = SettingsStore.free(this)
            for (i in modeBtns.indices) {
                val on = (i == 1) == free
                modeBtns[i].background = rounded(if (on) 0xFF1E88E5.toInt() else 0xFF546E7A.toInt(), dp(14).toFloat())
                modeBtns[i].alpha = if (on) 1f else 0.6f
            }
        }
        val modeNames = arrayOf("▦  Cuadrícula", "✥  Modo libre")
        for (i in modeNames.indices) {
            val b = TextView(this)
            b.text = modeNames[i]
            b.textSize = 18f
            b.setTypeface(b.typeface, Typeface.BOLD)
            b.setTextColor(Color.WHITE)
            b.gravity = Gravity.CENTER
            b.setPadding(dp(8), dp(16), dp(8), dp(16))
            b.setOnClickListener {
                SettingsStore.setFree(this, i == 1)
                paintModes()
                applyFreeState()
                refresh()
            }
            val lp = LinearLayout.LayoutParams(0, WRAP, 1f)
            if (i == 0) lp.rightMargin = dp(8)
            modeRow.addView(b, lp)
            modeBtns.add(b)
        }
        paintModes()
        val mlp = LinearLayout.LayoutParams(MATCH, WRAP)
        mlp.topMargin = dp(12)
        box.addView(modeRow, mlp)

        freeNote.text = "En modo libre cada icono se mueve y se cambia de tamaño por separado: mantén pulsado un icono."
        freeNote.textSize = 13f
        freeNote.setPadding(dp(4), dp(10), dp(4), 0)
        box.addView(freeNote)

        addSlider("Tamaño de los iconos", 36, 140, SettingsStore.iconSize(this), { it.toString() }) {
            SettingsStore.setIconSize(this, it)
        }
        addSlider("Separación horizontal", 0, 40, SettingsStore.gapH(this), { it.toString() }) {
            SettingsStore.setGapH(this, it)
        }
        addSlider("Separación vertical", 0, 40, SettingsStore.gapV(this), { it.toString() }) {
            SettingsStore.setGapV(this, it)
        }
        addSlider("Columnas", 0, 8, SettingsStore.cols(this), { if (it == 0) "automático" else it.toString() }) {
            SettingsStore.setCols(this, it)
        }

        // Interruptores con Sí / No
        fun addSwitch(title: String, value: Boolean, onChange: (Boolean) -> Unit) {
            val sw = Switch(this)
            sw.text = title
            sw.textOn = "Sí"
            sw.textOff = "No"
            sw.showText = true
            sw.isChecked = value
            sw.setPadding(0, dp(14), 0, dp(4))
            sw.setOnCheckedChangeListener { _, checked ->
                onChange(checked)
                refresh()
            }
            box.addView(sw)
        }
        addSwitch("Marco de color alrededor del icono", SettingsStore.framed(this)) { SettingsStore.setFramed(this, it) }
        addSwitch("Mostrar cuántas fotos hay", SettingsStore.showCount(this)) { SettingsStore.setShowCount(this, it) }
        addSwitch("Mostrar nombres", SettingsStore.showNames(this)) { SettingsStore.setShowNames(this, it) }
        applyFreeState()

        val reset = TextView(this)
        reset.text = "↺ Recolocar todo y poner todos los tamaños iguales"
        reset.textSize = 14f
        reset.setTextColor(Color.WHITE)
        reset.gravity = Gravity.CENTER
        reset.setPadding(dp(12), dp(12), dp(12), dp(12))
        reset.background = rounded(0xFF546E7A.toInt(), dp(12).toFloat())
        reset.setOnClickListener {
            LayoutStore.clearAll(this)
            refresh()
            Toast.makeText(this, "Iconos recolocados", Toast.LENGTH_SHORT).show()
        }
        val rlp = LinearLayout.LayoutParams(MATCH, WRAP)
        rlp.topMargin = dp(16)
        box.addView(reset, rlp)

        val sv = ScrollView(this)
        sv.addView(box)

        val dlg = AlertDialog.Builder(this)
            .setTitle("Ajustes del escritorio")
            .setView(sv)
            .setPositiveButton("Listo", null)
            .setNeutralButton("Restablecer", null)
            .create()
        dlg.show()

        // El cuadro va abajo y deja ver el escritorio para ver los cambios en directo
        val w = dlg.window
        if (w != null) {
            w.setGravity(Gravity.BOTTOM)
            w.setDimAmount(0f)
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.5).toInt())
        }

        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            SettingsStore.reset(this)
            dlg.dismiss()
            refresh()
            showSettingsDialog()
        }
    }

    // ---------------- Crear / editar carpeta ----------------
    private fun showFolderEditor(existing: Folder?) {
        val core = existing != null && FolderStore.isCore(existing.id)
        var color = existing?.color ?: palette[0]
        var shape = existing?.shape ?: 0

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(10), dp(20), dp(10))

        val nameEt = EditText(this)
        nameEt.hint = "Nombre"
        nameEt.setText(existing?.name ?: "")
        nameEt.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        box.addView(nameEt)

        // ----- Icono: se elige por packs (Clásico, Kawaii, y los que se añadan) -----
        var icon = existing?.icon ?: "📁"
        val packs = IconPacks.packs(this)
        var packIdx = packs.indexOfFirst { it.id == IconPacks.packOf(icon) }.coerceAtLeast(0)

        val iconTitle = TextView(this)
        iconTitle.text = "Icono"
        iconTitle.setPadding(0, dp(10), 0, dp(2))
        box.addView(iconTitle)

        val tabs = LinearLayout(this)
        tabs.orientation = LinearLayout.HORIZONTAL
        val tabScroll = android.widget.HorizontalScrollView(this)
        tabScroll.isHorizontalScrollBarEnabled = false
        tabScroll.addView(tabs)
        box.addView(tabScroll)

        val iconEt = EditText(this)
        iconEt.hint = "…o escribe un emoji"
        iconEt.setText(if (IconPacks.isImage(icon)) "" else icon)
        box.addView(iconEt)

        val iconGrid = LinearLayout(this)
        iconGrid.orientation = LinearLayout.VERTICAL
        box.addView(iconGrid)

        val tabViews = ArrayList<TextView>()
        val cellViews = HashMap<String, View>()

        fun markSelected() {
            for ((ic, v) in cellViews) {
                v.background = if (ic == icon) {
                    val g = rounded(0x33FFFFFF, dp(10).toFloat())
                    g.setStroke(dp(2), 0xFF1E88E5.toInt())
                    g
                } else {
                    null
                }
            }
        }

        fun showPack() {
            for (i in tabViews.indices) tabViews[i].alpha = if (i == packIdx) 1f else 0.45f
            val pack = packs[packIdx]
            iconEt.visibility = if (pack.id == IconPacks.CLASSIC) View.VISIBLE else View.GONE
            iconGrid.removeAllViews()
            cellViews.clear()
            for (chunk in pack.icons.chunked(6)) {
                val rowLl = LinearLayout(this)
                rowLl.orientation = LinearLayout.HORIZONTAL
                for (ic in chunk) {
                    val cell = FrameLayout(this)
                    cell.setPadding(dp(3), dp(3), dp(3), dp(3))
                    val inner = iconView(ic, 0, 0, dp(38), false)
                    if (inner is FrameLayout && inner.childCount > 0) {
                        val child = inner.getChildAt(0)
                        if (child is TextView) child.setTextColor(Color.BLACK)
                    }
                    cell.addView(inner, FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER))
                    cell.setOnClickListener {
                        icon = ic
                        if (!IconPacks.isImage(ic)) iconEt.setText(ic)
                        markSelected()
                    }
                    rowLl.addView(cell, LinearLayout.LayoutParams(dp(46), dp(46)))
                    cellViews[ic] = cell
                }
                iconGrid.addView(rowLl)
            }
            markSelected()
        }

        for (i in packs.indices) {
            val tv = TextView(this)
            tv.text = packs[i].name
            tv.textSize = 13f
            tv.setTextColor(Color.WHITE)
            tv.setPadding(dp(12), dp(7), dp(12), dp(7))
            tv.background = rounded(0xFF546E7A.toInt(), dp(14).toFloat())
            tv.setOnClickListener {
                packIdx = i
                showPack()
            }
            val lp = LinearLayout.LayoutParams(WRAP, WRAP)
            lp.setMargins(0, dp(2), dp(6), dp(6))
            tabs.addView(tv, lp)
            tabViews.add(tv)
        }

        iconEt.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val t = s?.toString()?.trim() ?: ""
                if (t.isNotEmpty() && t != icon) {
                    icon = t
                    markSelected()
                }
            }
        })
        showPack()

        val colors = ArrayList<Int>(palette)
        if (!colors.contains(color)) colors.add(0, color)
        val swatches = ArrayList<TextView>()

        fun refreshSwatches() {
            for (i in colors.indices) {
                swatches[i].text = if (colors[i] == color) "✓" else ""
            }
        }

        val colorTitle = TextView(this)
        colorTitle.text = "Color"
        colorTitle.setPadding(0, dp(10), 0, dp(2))
        box.addView(colorTitle)

        for (chunk in colors.chunked(6)) {
            val rowLl = LinearLayout(this)
            rowLl.orientation = LinearLayout.HORIZONTAL
            for (c in chunk) {
                val sw = TextView(this)
                sw.gravity = Gravity.CENTER
                sw.textSize = 18f
                sw.setTextColor(textColorFor(c))
                sw.background = rounded(c, dp(8).toFloat())
                sw.setOnClickListener {
                    color = c
                    refreshSwatches()
                }
                val lp = LinearLayout.LayoutParams(dp(40), dp(40))
                lp.setMargins(dp(3), dp(3), dp(3), dp(3))
                rowLl.addView(sw, lp)
                swatches.add(sw)
            }
            box.addView(rowLl)
        }
        refreshSwatches()

        val shapeTitle = TextView(this)
        shapeTitle.text = "Forma del icono"
        shapeTitle.setPadding(0, dp(10), 0, dp(2))
        box.addView(shapeTitle)

        val shapeViews = ArrayList<TextView>()
        fun refreshShapes() {
            for (i in shapeViews.indices) {
                shapeViews[i].alpha = if (i == shape) 1f else 0.35f
            }
        }
        val shapeRow = LinearLayout(this)
        shapeRow.orientation = LinearLayout.HORIZONTAL
        val shapeNames = arrayOf("▢ Redondeado", "○ Círculo", "■ Cuadrado")
        for (i in shapeNames.indices) {
            val tv = TextView(this)
            tv.text = shapeNames[i]
            tv.textSize = 13f
            tv.setTextColor(Color.WHITE)
            tv.setPadding(dp(10), dp(8), dp(10), dp(8))
            tv.background = rounded(0xFF546E7A.toInt(), dp(10).toFloat())
            tv.setOnClickListener {
                shape = i
                refreshShapes()
            }
            val lp = LinearLayout.LayoutParams(WRAP, WRAP)
            lp.setMargins(0, dp(2), dp(6), dp(2))
            shapeRow.addView(tv, lp)
            shapeViews.add(tv)
        }
        refreshShapes()
        box.addView(shapeRow)

        val sv = ScrollView(this)
        sv.addView(box)

        val builder = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Nueva carpeta" else "Editar carpeta")
            .setView(sv)
            .setPositiveButton("Guardar", null)
            .setNegativeButton("Cancelar", null)
        if (existing != null && !core) {
            builder.setNeutralButton("Borrar", null)
        }
        val dlg = builder.create()
        dlg.show()

        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = nameEt.text.toString().trim()
            if (name.isEmpty()) {
                Toast.makeText(this, "Ponle un nombre", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            var finalIcon = icon.trim()
            if (finalIcon.isEmpty()) finalIcon = "📁"
            if (existing == null) {
                val f = FolderStore.add(this, name, finalIcon, color, shape)
                FolderOps.createFolder(this, f)
            } else {
                val updated = Folder(existing.id, name, finalIcon, color, shape)
                FolderStore.update(this, updated)
                if (existing.name != name) FolderOps.renameFolder(this, existing, updated) { render() }
            }
            dlg.dismiss()
            render()
        }

        if (existing != null && !core) {
            dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                AlertDialog.Builder(this)
                    .setMessage("¿Borrar la carpeta \"" + existing.name + "\"? Las fotos no se borran: pasan a Cámara.")
                    .setPositiveButton("Borrar") { _, _ ->
                        FolderOps.deleteFolders(this, listOf(existing)) { render() }
                        dlg.dismiss()
                        render()
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
        }
    }
}
