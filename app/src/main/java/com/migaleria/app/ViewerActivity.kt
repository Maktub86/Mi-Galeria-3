package com.migaleria.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import java.util.concurrent.Executors

private class PageHolder(
    val frame: FrameLayout,
    val img: ZoomImageView,
    val play: TextView
) : RecyclerView.ViewHolder(frame)

class ViewerActivity : Activity() {

    private lateinit var folderId: String
    private lateinit var pager: ViewPager2
    private lateinit var topBar: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var titleTv: TextView
    private lateinit var editBtn: TextView
    private lateinit var adapter: PagerAdapter
    private var items: List<MediaItem> = emptyList()
    private var barsVisible = true
    private val executor = Executors.newFixedThreadPool(2)
    private val handler = Handler(Looper.getMainLooper())
    private val reqEdit = 7

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        folderId = intent.getStringExtra("folder") ?: FolderStore.CAMARA
        val valid = FolderStore.all(this).map { it.id }.toSet()
        items = MediaRepo.items.filter { FolderStore.folderIdOf(this, it, valid) == folderId }
        if (items.isEmpty()) {
            finish()
            return
        }
        val key = intent.getStringExtra("key")
        val byKey = if (key != null) items.indexOfFirst { it.key == key } else -1
        val start = if (byKey >= 0) byKey else intent.getIntExtra("position", 0)

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        pager = ViewPager2(this)
        adapter = PagerAdapter()
        pager.adapter = adapter
        root.addView(pager, FrameLayout.LayoutParams(MATCH, MATCH))

        topBar = LinearLayout(this)
        topBar.orientation = LinearLayout.HORIZONTAL
        topBar.gravity = Gravity.CENTER_VERTICAL
        topBar.setBackgroundColor(0xAA000000.toInt())
        topBar.setPadding(dp(4), dp(4), dp(4), dp(4))
        val back = TextView(this)
        back.text = "←"
        back.textSize = 24f
        back.setTextColor(Color.WHITE)
        back.setPadding(dp(12), dp(6), dp(12), dp(6))
        back.setOnClickListener { finish() }
        topBar.addView(back)
        titleTv = TextView(this)
        titleTv.textSize = 14f
        titleTv.setTextColor(Color.WHITE)
        titleTv.maxLines = 1
        topBar.addView(titleTv, LinearLayout.LayoutParams(0, WRAP, 1f))
        root.addView(topBar, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))

        bottomBar = LinearLayout(this)
        bottomBar.orientation = LinearLayout.HORIZONTAL
        bottomBar.gravity = Gravity.CENTER
        bottomBar.setBackgroundColor(0xAA000000.toInt())
        bottomBar.setPadding(dp(4), dp(8), dp(4), dp(8))
        bottomBar.addView(barBtn("📤\nCompartir") { current()?.let { MediaActions.share(this, listOf(it)) } }, LinearLayout.LayoutParams(0, WRAP, 1f))
        editBtn = barBtn("✏️\nEditar") { editCurrent() }
        bottomBar.addView(editBtn, LinearLayout.LayoutParams(0, WRAP, 1f))
        bottomBar.addView(barBtn("📁\nMover") { moveCurrent() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (folderId != FolderStore.PAPELERA) {
            bottomBar.addView(barBtn("🗑\nPapelera") { trashCurrent() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        bottomBar.addView(barBtn("⋯\nMás") { moreMenu() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        root.addView(bottomBar, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))

        setContentView(root)

        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updateTitle()
                resetZoomOfOtherPages()
            }
        })
        pager.setCurrentItem(start.coerceIn(0, items.size - 1), false)
        updateTitle()
    }

    // Al pasar de foto, las demás vuelven a su tamaño normal
    private fun resetZoomOfOtherPages() {
        val rv = pager.getChildAt(0) as? RecyclerView ?: return
        for (i in 0 until rv.childCount) {
            val h = rv.getChildViewHolder(rv.getChildAt(i)) as? PageHolder ?: continue
            if (h.bindingAdapterPosition != pager.currentItem) h.img.resetZoom()
        }
    }

    private fun barBtn(text: String, onClick: () -> Unit): TextView {
        val tv = TextView(this)
        tv.text = text
        tv.textSize = 12f
        tv.gravity = Gravity.CENTER
        tv.setTextColor(Color.WHITE)
        tv.setPadding(dp(6), dp(10), dp(6), dp(10))
        tv.setOnClickListener { onClick() }
        return tv
    }

    private fun updateTitle() {
        if (items.isEmpty()) return
        val pos = pager.currentItem.coerceIn(0, items.size - 1)
        titleTv.text = (pos + 1).toString() + " / " + items.size + "  ·  " + items[pos].name
        // Los vídeos no se editan aquí
        editBtn.alpha = if (items[pos].isVideo) 0.35f else 1f
    }

    private fun toggleBars() {
        barsVisible = !barsVisible
        val v = if (barsVisible) View.VISIBLE else View.GONE
        topBar.visibility = v
        bottomBar.visibility = v
    }

    private fun current(): MediaItem? {
        if (items.isEmpty()) return null
        return items[pager.currentItem.coerceIn(0, items.size - 1)]
    }

    private fun afterChange() {
        val valid = FolderStore.all(this).map { it.id }.toSet()
        val pos = pager.currentItem
        items = MediaRepo.items.filter { FolderStore.folderIdOf(this, it, valid) == folderId }
        if (items.isEmpty()) {
            finish()
            return
        }
        adapter.notifyDataSetChanged()
        pager.setCurrentItem(pos.coerceIn(0, items.size - 1), false)
        updateTitle()
    }

    private fun moveCurrent() {
        val item = current() ?: return
        val folders = FolderStore.mediaFolders(this).filter { it.id != folderId }
        val names = folders.map { IconPacks.textPrefix(it.icon) + it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Mover a…")
            .setItems(names) { _, which ->
                FolderOps.moveTo(this, listOf(item), folders[which].id) { afterChange() }
            }
            .show()
    }

    private fun trashCurrent() {
        val item = current() ?: return
        FolderOps.moveTo(this, listOf(item), FolderStore.PAPELERA) { afterChange() }
        Toast.makeText(this, "Movido a la papelera", Toast.LENGTH_SHORT).show()
    }

    private fun editCurrent() {
        val item = current() ?: return
        if (item.isVideo) {
            Toast.makeText(this, "Los vídeos no se pueden editar aquí", Toast.LENGTH_SHORT).show()
            return
        }
        val i = Intent(this, PhotoEditorActivity::class.java)
        i.data = item.uri
        i.putExtra("key", item.key)
        i.putExtra("name", item.name)
        i.putExtra("relPath", item.relPath)
        i.putExtra("date", item.date)
        startActivityForResult(i, reqEdit)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == reqEdit && resultCode == RESULT_OK) {
            val key = current()?.key
            if (key != null) ThumbLoader.forget(key)
            val newKey = data?.getStringExtra("newKey")
            MediaRepo.loadAsync(this) {
                afterChange()
                val idx = items.indexOfFirst { it.key == (newKey ?: key) }
                if (idx >= 0) pager.setCurrentItem(idx, false)
                adapter.notifyDataSetChanged()
                updateTitle()
            }
        }
    }

    // Más opciones de la foto o el vídeo
    private fun moreMenu() {
        val item = current() ?: return
        val opts = ArrayList<Pair<String, () -> Unit>>()
        if (!item.isVideo) opts.add("🖼  Establecer como…" to { MediaActions.setAs(this, item) })
        opts.add("ℹ️  Información" to { showInfo(item) })
        opts.add("✎  Cambiar nombre" to { MediaActions.rename(this, item) { afterChange() } })
        opts.add("↗  Abrir con…" to { MediaActions.openWith(this, item) })
        opts.add("📄  Copiar a carpeta…" to { copyCurrent() })
        AlertDialog.Builder(this)
            .setTitle(item.name)
            .setItems(opts.map { it.first }.toTypedArray()) { _, which -> opts[which].second() }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    // Para ver dónde se hizo la foto, Android pide un permiso aparte (se pide una vez)
    private fun showInfo(item: MediaItem) {
        val p = getSharedPreferences("galeria", MODE_PRIVATE)
        if (checkSelfPermission(android.Manifest.permission.ACCESS_MEDIA_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            !p.getBoolean("askedLocation", false)
        ) {
            p.edit().putBoolean("askedLocation", true).apply()
            pendingInfo = item
            requestPermissions(arrayOf(android.Manifest.permission.ACCESS_MEDIA_LOCATION), 9)
            return
        }
        MediaActions.info(this, item)
    }

    private var pendingInfo: MediaItem? = null

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val it = pendingInfo ?: return
        pendingInfo = null
        MediaActions.info(this, it)
    }

    // Hace una copia de la foto en otra carpeta (la original se queda donde está)
    private fun copyCurrent() {
        val item = current() ?: return
        if (!Storage.hasAllFiles()) {
            Storage.askAllFiles(this, "Para copiar archivos a otra carpeta, Mi Galería necesita acceso a los archivos del móvil.")
            return
        }
        val folders = FolderStore.mediaFolders(this).filter { Storage.dirOf(it) != null }
        val names = folders.map { IconPacks.textPrefix(it.icon) + it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Copiar a…")
            .setItems(names) { _, which ->
                val rel = Storage.dirOf(folders[which]) ?: return@setItems
                executor.execute {
                    val ok = Storage.copyItem(applicationContext, item, rel)
                    handler.post {
                        Toast.makeText(this, if (ok) "Copiado en " + folders[which].name else "No se pudo copiar", Toast.LENGTH_SHORT).show()
                        if (ok) MediaRepo.loadAsync(this) { afterChange() }
                    }
                }
            }
            .show()
    }

    private fun playVideo(item: MediaItem) {
        val i = Intent(this, VideoActivity::class.java)
        i.data = item.uri
        startActivity(i)
    }

    private inner class PagerAdapter : RecyclerView.Adapter<PageHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageHolder {
            val c = parent.context
            val frame = FrameLayout(c)
            frame.layoutParams = ViewGroup.LayoutParams(MATCH, MATCH)

            val img = ZoomImageView(c)
            frame.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))

            val play = TextView(c)
            play.text = "▶"
            play.textSize = 56f
            play.setTextColor(Color.WHITE)
            play.setShadowLayer(8f, 0f, 2f, Color.BLACK)
            frame.addView(play, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))

            return PageHolder(frame, img, play)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(h: PageHolder, position: Int) {
            val item = items[position]
            h.img.tag = item.key
            h.img.setImageDrawable(null)
            // Las fotos se amplían con los dedos; los vídeos no (al tocarlos se reproducen)
            h.img.zoomEnabled = !item.isVideo
            h.img.onTap = { if (item.isVideo) playVideo(item) else toggleBars() }
            h.play.visibility = if (item.isVideo) View.VISIBLE else View.GONE

            val app = applicationContext
            executor.execute {
                val bmp = if (item.isVideo) {
                    try {
                        app.contentResolver.loadThumbnail(item.uri, Size(1080, 1080), null)
                    } catch (e: Exception) {
                        null
                    }
                } else {
                    loadFull(app, item.uri, 2048)
                }
                handler.post {
                    if (bmp != null && h.img.tag == item.key) h.img.setImageBitmap(bmp)
                }
            }
        }
    }
}
