package com.migaleria.app

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs

private class ComicPageHolder(
    val frame: FrameLayout,
    val img: ZoomImageView,
    val shade: View,
    val loading: TextView
) : RecyclerView.ViewHolder(frame)

// Lector de cómics: las páginas se pasan como en un cómic de papel (la hoja gira sobre
// el lomo), tocando los bordes o deslizando, y cada página se amplía con los dedos.
class ComicActivity : Activity() {

    private lateinit var file: File
    private lateinit var pager: ViewPager2
    private lateinit var topBar: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var pageTv: TextView
    private lateinit var seek: SeekBar
    private lateinit var msg: TextView
    private var source: ComicSource? = null
    private var count = 0
    private var barsVisible = false

    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<Int, Bitmap>(64 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: Bitmap): Int = value.byteCount
    }
    private var maxSide = 2400

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        file = File(intent.getStringExtra("path") ?: "")
        val title = intent.getStringExtra("title") ?: file.nameWithoutExtension
        maxSide = (maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels) * 1.4f).toInt().coerceIn(1600, 2600)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        pager = ViewPager2(this)
        pager.offscreenPageLimit = 1
        pager.setPageTransformer { page, pos -> turnPage(page, pos) }
        root.addView(pager, FrameLayout.LayoutParams(MATCH, MATCH))

        msg = TextView(this)
        msg.text = "Abriendo…"
        msg.textSize = 16f
        msg.setTextColor(Color.WHITE)
        msg.gravity = Gravity.CENTER
        msg.setPadding(dp(24), dp(24), dp(24), dp(24))
        root.addView(msg, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER))

        topBar = LinearLayout(this)
        topBar.orientation = LinearLayout.HORIZONTAL
        topBar.gravity = Gravity.CENTER_VERTICAL
        topBar.setBackgroundColor(0xCC000000.toInt())
        topBar.setPadding(dp(4), dp(28), dp(4), dp(4))
        val back = TextView(this)
        back.text = "←"
        back.textSize = 24f
        back.setTextColor(Color.WHITE)
        back.setPadding(dp(12), dp(6), dp(12), dp(6))
        back.setOnClickListener { finish() }
        topBar.addView(back)
        val titleTv = TextView(this)
        titleTv.text = title
        titleTv.textSize = 15f
        titleTv.setTextColor(Color.WHITE)
        titleTv.maxLines = 1
        topBar.addView(titleTv, LinearLayout.LayoutParams(0, WRAP, 1f))
        // Compartir, información y (en los PDF) editar
        if (file.extension.equals("pdf", true)) {
            topBar.addView(barIcon("✏️") { MediaActions.editPdf(this, file) })
        }
        topBar.addView(barIcon("📤") {
            MediaActions.shareFile(this, file, if (file.extension.equals("pdf", true)) "application/pdf" else "application/octet-stream")
        })
        topBar.addView(barIcon("ℹ️") { MediaActions.fileInfo(this, file) })
        root.addView(topBar, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))

        bottomBar = LinearLayout(this)
        bottomBar.orientation = LinearLayout.VERTICAL
        bottomBar.setBackgroundColor(0xCC000000.toInt())
        bottomBar.setPadding(dp(12), dp(8), dp(12), dp(24))
        pageTv = TextView(this)
        pageTv.textSize = 13f
        pageTv.setTextColor(Color.WHITE)
        pageTv.gravity = Gravity.CENTER
        bottomBar.addView(pageTv, LinearLayout.LayoutParams(MATCH, WRAP))
        seek = SeekBar(this)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) pageTv.text = "Página " + (progress + 1) + " de " + count
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                pager.setCurrentItem(seek.progress, false)
            }
        })
        bottomBar.addView(seek, LinearLayout.LayoutParams(MATCH, WRAP))
        root.addView(bottomBar, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))

        setContentView(root)
        setBars(false)

        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updatePage()
                ComicProgress.save(this@ComicActivity, file, position, count)
                resetZoomOfOtherPages()
                preload(position + 1)
            }
        })

        executor.execute {
            val result = try {
                Result.success(ComicSource.open(file))
            } catch (e: ComicException) {
                Result.failure(e)
            } catch (e: Throwable) {
                Result.failure(ComicException("No se pudo abrir este cómic"))
            }
            handler.post {
                if (isDestroyed) {
                    result.getOrNull()?.close()
                    return@post
                }
                val src = result.getOrNull()
                if (src == null) {
                    msg.text = result.exceptionOrNull()?.message ?: "No se pudo abrir este cómic"
                    setBars(true)
                    return@post
                }
                source = src
                count = src.pageCount
                msg.visibility = View.GONE
                seek.max = (count - 1).coerceAtLeast(0)
                pager.adapter = PageAdapter()
                val start = ComicProgress.page(this, file).coerceIn(0, (count - 1).coerceAtLeast(0))
                pager.setCurrentItem(start, false)
                updatePage()
                ComicProgress.save(this, file, start, count)
                if (start > 0) Toast.makeText(this, "Sigues por la página " + (start + 1), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private var openedStamp = 0L

    override fun onResume() {
        super.onResume()
        // Si el PDF se ha sustituido al editarlo, se vuelve a abrir
        val stamp = file.lastModified()
        if (openedStamp == 0L) openedStamp = stamp
        else if (stamp != openedStamp) recreate()
    }

    private fun barIcon(text: String, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 19f
        t.setPadding(dp(10), dp(6), dp(10), dp(6))
        t.setOnClickListener { onClick() }
        return t
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.execute {
            try {
                source?.close()
            } catch (e: Exception) {
                // nada
            }
        }
        executor.shutdown()
        cache.evictAll()
    }

    // Pantalla completa para leer
    private fun hideSystemBars() {
        val c = window.insetsController ?: return
        c.hide(WindowInsets.Type.systemBars())
        c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun setBars(show: Boolean) {
        barsVisible = show
        val v = if (show) View.VISIBLE else View.GONE
        topBar.visibility = v
        bottomBar.visibility = v
    }

    private fun updatePage() {
        val p = pager.currentItem
        pageTv.text = "Página " + (p + 1) + " de " + count
        seek.progress = p
    }

    // Tocar a la izquierda = página anterior, a la derecha = siguiente, en medio = menú
    private fun onTap(x: Float, img: ZoomImageView) {
        val w = pager.width
        if (!img.isZoomed() && x < w * 0.28f) {
            if (pager.currentItem > 0) pager.setCurrentItem(pager.currentItem - 1, true)
        } else if (!img.isZoomed() && x > w * 0.72f) {
            if (pager.currentItem < count - 1) pager.setCurrentItem(pager.currentItem + 1, true)
            else Toast.makeText(this, "Fin del cómic", Toast.LENGTH_SHORT).show()
        } else {
            setBars(!barsVisible)
        }
    }

    // Efecto de pasar la hoja: la página de arriba gira sobre su borde izquierdo (el lomo)
    // y deja ver la siguiente, que está debajo y se va aclarando.
    private fun turnPage(page: View, pos: Float) {
        val shade = page.findViewWithTag<View>("shade")
        page.cameraDistance = 12000f * resources.displayMetrics.density
        when {
            pos <= -1f || pos >= 1f -> {
                page.alpha = 0f
                page.translationX = 0f
                page.rotationY = 0f
                page.translationZ = 0f
                shade?.alpha = 0f
            }
            pos <= 0f -> {
                page.alpha = 1f
                page.translationX = -pos * page.width
                page.pivotX = 0f
                page.pivotY = page.height / 2f
                page.rotationY = 90f * pos
                page.translationZ = 2f
                shade?.alpha = abs(pos) * 0.6f
            }
            else -> {
                page.alpha = 1f
                page.translationX = -pos * page.width
                page.rotationY = 0f
                page.translationZ = 0f
                shade?.alpha = pos * 0.7f
            }
        }
    }

    private fun resetZoomOfOtherPages() {
        val rv = pager.getChildAt(0) as? RecyclerView ?: return
        for (i in 0 until rv.childCount) {
            val h = rv.getChildViewHolder(rv.getChildAt(i)) as? ComicPageHolder ?: continue
            if (h.bindingAdapterPosition != pager.currentItem) h.img.resetZoom()
        }
    }

    private fun preload(index: Int) {
        val src = source ?: return
        if (index < 0 || index >= count || cache.get(index) != null) return
        try {
            executor.execute {
                if (cache.get(index) == null) {
                    val bmp = try { src.page(index, maxSide) } catch (e: Throwable) { null }
                    if (bmp != null) cache.put(index, bmp)
                }
            }
        } catch (e: Exception) {
            // cerrando
        }
    }

    private inner class PageAdapter : RecyclerView.Adapter<ComicPageHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ComicPageHolder {
            val c = parent.context
            val frame = FrameLayout(c)
            frame.layoutParams = ViewGroup.LayoutParams(MATCH, MATCH)
            frame.setBackgroundColor(Color.BLACK)

            val loading = TextView(c)
            loading.text = "…"
            loading.textSize = 22f
            loading.setTextColor(0xFF777777.toInt())
            frame.addView(loading, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))

            val img = ZoomImageView(c)
            frame.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))

            val shade = View(c)
            shade.tag = "shade"
            shade.setBackgroundColor(Color.BLACK)
            shade.alpha = 0f
            shade.isClickable = false
            frame.addView(shade, FrameLayout.LayoutParams(MATCH, MATCH))
            return ComicPageHolder(frame, img, shade, loading)
        }

        override fun getItemCount(): Int = count

        override fun onBindViewHolder(h: ComicPageHolder, position: Int) {
            h.img.tag = position
            h.img.setImageDrawable(null)
            h.loading.text = "…"
            h.loading.textSize = 22f
            h.loading.visibility = View.VISIBLE
            h.img.onTapAt = { x -> onTap(x, h.img) }

            val cached = cache.get(position)
            if (cached != null) {
                h.img.setImageBitmap(cached)
                h.loading.visibility = View.GONE
                return
            }
            val src = source ?: return
            try {
                executor.execute {
                    var bmp = cache.get(position)
                    if (bmp == null) {
                        bmp = try { src.page(position, maxSide) } catch (e: Throwable) { null }
                        if (bmp != null) cache.put(position, bmp)
                    }
                    handler.post {
                        if (h.img.tag == position) {
                            if (bmp != null) {
                                h.img.setImageBitmap(bmp)
                                h.loading.visibility = View.GONE
                            } else {
                                h.loading.text = "No se pudo cargar esta página"
                                h.loading.textSize = 14f
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                // cerrando
            }
        }
    }
}
