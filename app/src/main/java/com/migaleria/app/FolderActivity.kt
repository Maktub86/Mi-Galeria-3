package com.migaleria.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

private class ThumbHolder(
    val frame: FrameLayout,
    val img: ImageView,
    val badge: TextView,
    val check: TextView,
    val pdfBadge: TextView
) : RecyclerView.ViewHolder(frame)

class FolderActivity : Activity() {

    private val reqDelete = 5

    private lateinit var folderId: String
    private lateinit var titleTv: TextView
    private lateinit var actions: LinearLayout
    private lateinit var adapter: MediaAdapter
    private var items: List<MediaItem> = emptyList()
    private val selected = LinkedHashSet<String>()
    private var pendingDeleteKeys: List<String> = emptyList()
    private var cellPx = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        folderId = intent.getStringExtra("folder") ?: FolderStore.CAMARA
        cellPx = resources.displayMetrics.widthPixels / 3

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

        actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        bar.addView(actions)
        root.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))

        val recycler = RecyclerView(this)
        recycler.layoutManager = GridLayoutManager(this, 3)
        adapter = MediaAdapter()
        recycler.adapter = adapter
        root.addView(recycler, LinearLayout.LayoutParams(MATCH, 0, 1f))

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        reload()
        if (MediaRepo.items.isEmpty()) {
            MediaRepo.loadAsync(this) { reload() }
        }
        if (folderId == FolderStore.DESCARGAS) DownloadsRepo.loadAsync { reload() }
    }

    private fun reload() {
        val folders = FolderStore.all(this)
        val valid = folders.map { it.id }.toSet()
        val media = MediaRepo.items.filter { FolderStore.folderIdOf(this, it, valid) == folderId }
        // En Descargas salen también los PDF
        items = if (folderId == FolderStore.DESCARGAS) {
            (media + DownloadsRepo.items).sortedByDescending { it.date }
        } else {
            media
        }
        adapter.notifyDataSetChanged()
        updateBar()
    }

    private fun actionBtn(text: String, onClick: () -> Unit): TextView {
        val tv = TextView(this)
        tv.text = text
        tv.textSize = 15f
        tv.setTextColor(Color.WHITE)
        tv.setPadding(dp(10), dp(8), dp(10), dp(8))
        tv.setOnClickListener { onClick() }
        return tv
    }

    private fun updateBar() {
        val folder = FolderStore.all(this).firstOrNull { it.id == folderId }
        actions.removeAllViews()
        if (selected.isEmpty()) {
            titleTv.text = IconPacks.textPrefix(folder?.icon ?: "") + (folder?.name ?: "") + " (" + items.size + ")"
            if (folderId == FolderStore.PAPELERA) {
                actions.addView(actionBtn("Vaciar") { emptyTrash() })
            }
        } else {
            titleTv.text = selected.size.toString() + " seleccionadas"
            actions.addView(actionBtn("📤") { MediaActions.share(this, items.filter { selected.contains(it.key) }) })
            actions.addView(actionBtn("Mover") { moveSelected() })
            if (folderId != FolderStore.PAPELERA) {
                actions.addView(actionBtn("🗑") { trashSelected() })
            }
            actions.addView(actionBtn("✕") {
                selected.clear()
                adapter.notifyDataSetChanged()
                updateBar()
            })
        }
    }

    private fun moveSelected() {
        val folders = FolderStore.mediaFolders(this).filter { it.id != folderId }
        val names = folders.map { IconPacks.textPrefix(it.icon) + it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Mover " + selected.size + " a…")
            .setItems(names) { _, which ->
                val chosen = items.filter { selected.contains(it.key) }
                selected.clear()
                FolderOps.moveTo(this, chosen, folders[which].id) { reload() }
            }
            .show()
    }

    private fun trashSelected() {
        val chosen = items.filter { selected.contains(it.key) }
        selected.clear()
        FolderOps.moveTo(this, chosen, FolderStore.PAPELERA) { reload() }
        Toast.makeText(this, "Movido a la papelera", Toast.LENGTH_SHORT).show()
    }

    // Borra de verdad lo que hay en la papelera (Android pide confirmación)
    private fun emptyTrash() {
        if (items.isEmpty()) {
            Toast.makeText(this, "La papelera está vacía", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setMessage("Se van a borrar de verdad " + items.size + " archivos del móvil. No se puede deshacer. ¿Seguir?")
            .setPositiveButton("Borrar") { _, _ ->
                try {
                    pendingDeleteKeys = items.map { it.key }
                    val pi = MediaStore.createDeleteRequest(contentResolver, items.map { it.uri })
                    startIntentSenderForResult(pi.intentSender, reqDelete, null, 0, 0, 0)
                } catch (e: Exception) {
                    Toast.makeText(this, "No se pudo pedir el borrado", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == reqDelete && resultCode == RESULT_OK) {
            FolderStore.removeAssignments(this, pendingDeleteKeys)
            MediaRepo.loadAsync(this) { reload() }
        }
    }

    private fun onItemClick(position: Int) {
        if (position < 0 || position >= items.size) return
        val item = items[position]
        val pdf = item.pdf
        if (selected.isNotEmpty()) {
            if (pdf == null) toggle(position)
            return
        }
        if (pdf != null) {
            MediaActions.openPdf(this, pdf)
            return
        }
        val i = Intent(this, ViewerActivity::class.java)
        i.putExtra("folder", folderId)
        i.putExtra("key", item.key)
        startActivity(i)
    }

    private fun toggle(position: Int) {
        val key = items[position].key
        if (selected.contains(key)) selected.remove(key) else selected.add(key)
        adapter.notifyItemChanged(position)
        updateBar()
    }

    private inner class MediaAdapter : RecyclerView.Adapter<ThumbHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ThumbHolder {
            val c = parent.context
            val frame = FrameLayout(c)
            frame.layoutParams = RecyclerView.LayoutParams(cellPx, cellPx)
            frame.setPadding(1, 1, 1, 1)

            val img = ImageView(c)
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            img.setBackgroundColor(0xFF2A2B30.toInt())
            frame.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))

            val badge = TextView(c)
            badge.textSize = 11f
            badge.setTextColor(Color.WHITE)
            badge.setShadowLayer(4f, 0f, 1f, Color.BLACK)
            badge.setPadding(dp(4), 0, dp(4), dp(2))
            frame.addView(badge, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START))

            val check = TextView(c)
            check.text = "✓"
            check.textSize = 14f
            check.gravity = Gravity.CENTER
            check.setTextColor(Color.WHITE)
            check.background = rounded(0xFF1E88E5.toInt(), dp(12).toFloat())
            val clp = FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.END)
            clp.setMargins(0, dp(4), dp(4), 0)
            frame.addView(check, clp)

            // Marca "PDF" arriba a la derecha
            val pdfBadge = TextView(c)
            pdfBadge.text = "PDF"
            pdfBadge.textSize = 10f
            pdfBadge.setTypeface(pdfBadge.typeface, Typeface.BOLD)
            pdfBadge.setTextColor(Color.WHITE)
            pdfBadge.setPadding(dp(5), dp(1), dp(5), dp(1))
            pdfBadge.background = rounded(0xFFE53935.toInt(), dp(4).toFloat())
            val plp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END)
            plp.setMargins(0, dp(5), dp(5), 0)
            frame.addView(pdfBadge, plp)

            return ThumbHolder(frame, img, badge, check, pdfBadge)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(h: ThumbHolder, position: Int) {
            val item = items[position]
            h.img.tag = item.key
            h.img.setImageDrawable(null)
            val cached = ThumbLoader.cached(item.key)
            if (cached != null) {
                h.img.setImageBitmap(cached)
            } else {
                ThumbLoader.request(applicationContext, item, cellPx) { bmp ->
                    if (bmp != null && h.img.tag == item.key) h.img.setImageBitmap(bmp)
                }
            }

            h.pdfBadge.visibility = if (item.pdf != null) View.VISIBLE else View.GONE
            if (item.pdf != null) {
                h.badge.visibility = View.VISIBLE
                h.badge.text = item.name
                h.badge.maxLines = 1
            } else if (item.isVideo) {
                h.badge.visibility = View.VISIBLE
                h.badge.text = "▶ " + formatDuration(item.durationMs)
            } else {
                h.badge.visibility = View.GONE
            }

            val sel = selected.contains(item.key)
            h.check.visibility = if (sel) View.VISIBLE else View.GONE
            h.img.alpha = if (sel) 0.55f else 1f

            h.frame.setOnClickListener { onItemClick(h.bindingAdapterPosition) }
            h.frame.setOnLongClickListener {
                val p = h.bindingAdapterPosition
                if (p >= 0 && p < items.size) {
                    val it2 = items[p]
                    if (it2.pdf != null) {
                        MediaActions.pdfMenu(this@FolderActivity, it2, it2.name) { DownloadsRepo.loadAsync { reload() } }
                    } else {
                        toggle(p)
                    }
                }
                true
            }
        }
    }
}
