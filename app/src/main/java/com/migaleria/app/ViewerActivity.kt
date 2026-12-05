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
    private lateinit var adapter: PagerAdapter
    private var items: List<MediaItem> = emptyList()
    private var barsVisible = true
    private val executor = Executors.newFixedThreadPool(2)
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        folderId = intent.getStringExtra("folder") ?: FolderStore.CAMARA
        val start = intent.getIntExtra("position", 0)

        val valid = FolderStore.all(this).map { it.id }.toSet()
        items = MediaRepo.items.filter { FolderStore.folderIdOf(this, it, valid) == folderId }
        if (items.isEmpty()) {
            finish()
            return
        }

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
        bottomBar.addView(barBtn("📁 Mover") { moveCurrent() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (folderId != FolderStore.PAPELERA) {
            bottomBar.addView(barBtn("🗑 Papelera") { trashCurrent() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        bottomBar.addView(barBtn("🔍 Abrir con…") { openWith() }, LinearLayout.LayoutParams(0, WRAP, 1f))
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
        tv.textSize = 14f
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
        val folders = FolderStore.all(this).filter { it.id != folderId }
        val names = folders.map { IconPacks.textPrefix(it.icon) + it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Mover a…")
            .setItems(names) { _, which ->
                FolderStore.assign(this, listOf(item.key), folders[which].id)
                afterChange()
            }
            .show()
    }

    private fun trashCurrent() {
        val item = current() ?: return
        FolderStore.assign(this, listOf(item.key), FolderStore.PAPELERA)
        Toast.makeText(this, "Movido a la papelera", Toast.LENGTH_SHORT).show()
        afterChange()
    }

    private fun openWith() {
        val item = current() ?: return
        try {
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(item.uri, if (item.isVideo) "video/*" else "image/*")
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(i)
        } catch (e: Exception) {
            Toast.makeText(this, "No hay otra app para abrirlo", Toast.LENGTH_SHORT).show()
        }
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
