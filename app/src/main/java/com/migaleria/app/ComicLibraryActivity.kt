package com.migaleria.app

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

private class ComicHolder(
    val box: LinearLayout,
    val cover: ImageView,
    val badge: TextView,
    val pdfBadge: TextView,
    val title: TextView,
    val sub: TextView
) : RecyclerView.ViewHolder(box)

// Estantería de cómics: portada, título y por qué página vas
class ComicLibraryActivity : Activity() {

    private lateinit var titleTv: TextView
    private lateinit var recycler: RecyclerView
    private lateinit var empty: LinearLayout
    private lateinit var emptyMsg: TextView
    private lateinit var grantBtn: Button
    private val adapter = ComicAdapter()
    private var items: List<ComicFile> = emptyList()
    private var cellW = 0

    private val executor = Executors.newFixedThreadPool(2)
    private val handler = Handler(Looper.getMainLooper())
    private val covers = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cellW = resources.displayMetrics.widthPixels / 3

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(0xFF101114.toInt())

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setBackgroundColor(0xFF1B1C20.toInt())
        bar.setPadding(dp(4), dp(4), dp(4), dp(4))
        val back = TextView(this)
        back.text = "←"
        back.textSize = 24f
        back.setTextColor(Color.WHITE)
        back.setPadding(dp(12), dp(6), dp(12), dp(6))
        back.setOnClickListener { finish() }
        bar.addView(back)
        titleTv = TextView(this)
        titleTv.textSize = 18f
        titleTv.setTypeface(titleTv.typeface, Typeface.BOLD)
        titleTv.setTextColor(Color.WHITE)
        titleTv.maxLines = 1
        bar.addView(titleTv, LinearLayout.LayoutParams(0, WRAP, 1f))
        root.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))

        val body = FrameLayout(this)
        recycler = RecyclerView(this)
        recycler.layoutManager = GridLayoutManager(this, 3)
        recycler.adapter = adapter
        recycler.setPadding(0, dp(6), 0, dp(6))
        recycler.clipToPadding = false
        body.addView(recycler, FrameLayout.LayoutParams(MATCH, MATCH))

        empty = LinearLayout(this)
        empty.orientation = LinearLayout.VERTICAL
        empty.gravity = Gravity.CENTER
        empty.setPadding(dp(24), dp(24), dp(24), dp(24))
        emptyMsg = TextView(this)
        emptyMsg.textSize = 15f
        emptyMsg.setTextColor(Color.WHITE)
        emptyMsg.gravity = Gravity.CENTER
        empty.addView(emptyMsg)
        grantBtn = Button(this)
        grantBtn.text = "Dar acceso a los archivos"
        grantBtn.setOnClickListener { Storage.openAllFilesSettings(this) }
        val blp = LinearLayout.LayoutParams(WRAP, WRAP)
        blp.topMargin = dp(16)
        empty.addView(grantBtn, blp)
        body.addView(empty, FrameLayout.LayoutParams(MATCH, MATCH))

        root.addView(body, LinearLayout.LayoutParams(MATCH, 0, 1f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        show()
        if (Storage.hasAllFiles()) {
            Storage.ensureDir(this, ComicRepo.DIR + "/")
            ComicRepo.loadAsync(this) { show() }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdownNow()
    }

    private fun show() {
        items = ComicRepo.items
        titleTv.text = "📚 Cómics (" + items.size + ")"
        adapter.notifyDataSetChanged()
        if (!Storage.hasAllFiles()) {
            emptyMsg.text = "Para leer tus cómics, Mi Galería necesita acceso a los archivos del móvil.\n\nTodo se queda en tu móvil."
            grantBtn.visibility = View.VISIBLE
            empty.visibility = View.VISIBLE
        } else if (items.isEmpty()) {
            emptyMsg.text = "Aún no hay cómics.\n\nConecta el móvil al ordenador y mete tus cómics (.cbr, .cbz o .pdf) en la carpeta:\n\nDCIM / Comics\n\nSi haces subcarpetas dentro (una por colección), aquí salen agrupados."
            grantBtn.visibility = View.GONE
            empty.visibility = View.VISIBLE
        } else {
            empty.visibility = View.GONE
        }
    }

    private fun open(c: ComicFile) {
        val i = Intent(this, ComicActivity::class.java)
        i.putExtra("path", c.file.absolutePath)
        i.putExtra("title", c.title)
        startActivity(i)
    }

    private inner class ComicAdapter : RecyclerView.Adapter<ComicHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ComicHolder {
            val c = parent.context
            val box = LinearLayout(c)
            box.orientation = LinearLayout.VERTICAL
            box.layoutParams = RecyclerView.LayoutParams(cellW, WRAP)
            box.setPadding(dp(5), dp(5), dp(5), dp(8))

            val coverFrame = FrameLayout(c)
            val cover = ImageView(c)
            cover.scaleType = ImageView.ScaleType.CENTER_CROP
            cover.background = rounded(0xFF2A2B30.toInt(), dp(6).toFloat())
            cover.clipToOutline = true
            coverFrame.addView(cover, FrameLayout.LayoutParams(MATCH, MATCH))
            val badge = TextView(c)
            badge.textSize = 10f
            badge.setTextColor(Color.WHITE)
            badge.setPadding(dp(5), dp(2), dp(5), dp(2))
            badge.background = rounded(0xCC1E88E5.toInt(), dp(8).toFloat())
            val bl = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END)
            bl.setMargins(0, 0, dp(4), dp(4))
            coverFrame.addView(badge, bl)
            val pdfBadge = TextView(c)
            pdfBadge.text = "PDF"
            pdfBadge.textSize = 10f
            pdfBadge.setTypeface(pdfBadge.typeface, Typeface.BOLD)
            pdfBadge.setTextColor(Color.WHITE)
            pdfBadge.setPadding(dp(5), dp(1), dp(5), dp(1))
            pdfBadge.background = rounded(0xFFE53935.toInt(), dp(4).toFloat())
            val pl = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END)
            pl.setMargins(0, dp(4), dp(4), 0)
            coverFrame.addView(pdfBadge, pl)
            val coverH = ((cellW - dp(10)) * 1.5f).toInt()
            box.addView(coverFrame, LinearLayout.LayoutParams(MATCH, coverH))

            val title = TextView(c)
            title.textSize = 12f
            title.setTextColor(Color.WHITE)
            title.maxLines = 2
            title.setPadding(0, dp(4), 0, 0)
            box.addView(title)

            val sub = TextView(c)
            sub.textSize = 10f
            sub.setTextColor(0xFF9AA0A6.toInt())
            sub.maxLines = 1
            box.addView(sub)
            return ComicHolder(box, cover, badge, pdfBadge, title, sub)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(h: ComicHolder, position: Int) {
            val comic = items[position]
            val key = comic.file.absolutePath
            h.title.text = comic.title
            h.pdfBadge.visibility = if (comic.file.extension.equals("pdf", true)) View.VISIBLE else View.GONE
            h.sub.text = comic.series
            h.sub.visibility = if (comic.series.isEmpty()) View.GONE else View.VISIBLE

            val page = ComicProgress.page(this@ComicLibraryActivity, comic.file)
            val total = ComicProgress.total(this@ComicLibraryActivity, comic.file)
            if (total <= 0) {
                h.badge.text = "Nuevo"
            } else if (page >= total - 1) {
                h.badge.text = "✓ Leído"
            } else {
                h.badge.text = (page + 1).toString() + " / " + total
            }

            h.cover.tag = key
            val cached = covers.get(key)
            if (cached != null) {
                h.cover.setImageBitmap(cached)
            } else {
                h.cover.setImageDrawable(null)
                val app = applicationContext
                try {
                    executor.execute {
                        val bmp = ComicCovers.load(app, comic.file)
                        handler.post {
                            if (bmp != null) {
                                covers.put(key, bmp)
                                if (h.cover.tag == key) h.cover.setImageBitmap(bmp)
                            }
                        }
                    }
                } catch (e: Exception) {
                    // pantalla cerrándose
                }
            }
            h.box.setOnClickListener { open(comic) }
        }
    }
}
