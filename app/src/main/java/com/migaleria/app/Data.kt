package com.migaleria.app

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

// shape: 0 = cuadrado redondeado, 1 = círculo, 2 = cuadrado
data class Folder(val id: String, val name: String, val icon: String, val color: Int, val shape: Int)

data class MediaItem(
    val key: String,
    val uri: Uri,
    val isVideo: Boolean,
    val date: Long,
    val relPath: String,
    val durationMs: Long,
    val name: String,
    // Solo para los PDF de Descargas (no son fotos del sistema)
    val pdf: File? = null
)

data class Preset(val name: String, val top: Int, val bottom: Int)

object FolderStore {
    const val CAMARA = "camara"
    const val WHATSAPP = "whatsapp"
    const val PELICULAS = "peliculas"
    const val TRABAJO = "trabajo"
    const val IMPORTANTE = "importante"
    const val PAPELERA = "papelera"
    const val COMICS = "comics"
    const val DESCARGAS = "descargas"

    private const val KEY_FOLDERS = "folders"
    private const val KEY_ASSIGN = "assign"

    private var assignCache: HashMap<String, String>? = null

    private fun prefs(c: Context) = c.getSharedPreferences("galeria", Context.MODE_PRIVATE)

    // Carpetas que no se pueden borrar
    fun isCore(id: String): Boolean = id == CAMARA || id == PAPELERA || id == COMICS || id == DESCARGAS

    // Las carpetas fijas (Cámara, Papelera, Cómics) no se borran, pero se pueden ocultar del escritorio
    fun hidden(c: Context): Set<String> =
        (prefs(c).getString("hidden", "") ?: "").split(",").filter { it.isNotEmpty() }.toSet()

    fun setHidden(c: Context, id: String, hide: Boolean) {
        val set = hidden(c).toMutableSet()
        if (hide) set.add(id) else set.remove(id)
        prefs(c).edit().putString("hidden", set.joinToString(",")).apply()
    }

    // Carpetas donde puede haber fotos y vídeos (todas menos Cómics)
    fun mediaFolders(c: Context): List<Folder> = all(c).filter { it.id != COMICS }

    private fun defaults(): List<Folder> = listOf(
        Folder(CAMARA, "Cámara", "📷", 0xFF1E88E5.toInt(), 0),
        Folder(WHATSAPP, "WhatsApp", "💬", 0xFF25D366.toInt(), 0),
        Folder(PELICULAS, "Películas", "🎬", 0xFF8E24AA.toInt(), 0),
        Folder(TRABAJO, "Trabajo", "💼", 0xFF6D4C41.toInt(), 0),
        Folder(IMPORTANTE, "Importante", "⭐", 0xFFFBC02D.toInt(), 0),
        Folder(COMICS, "Cómics", "📚", 0xFFE53935.toInt(), 0),
        Folder(DESCARGAS, "Descargas", "⬇️", 0xFF00897B.toInt(), 0),
        Folder(PAPELERA, "Papelera", "🗑", 0xFF757575.toInt(), 0)
    )

    fun all(c: Context): List<Folder> {
        val raw = prefs(c).getString(KEY_FOLDERS, null)
        if (raw == null) {
            val d = defaults()
            saveFolders(c, d)
            return d
        }
        val list = ArrayList<Folder>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    Folder(
                        o.getString("id"),
                        o.getString("name"),
                        o.optString("icon", "📁"),
                        o.getInt("color"),
                        o.optInt("shape", 0)
                    )
                )
            }
        } catch (e: Exception) {
            return defaults()
        }
        // Quien ya tenía la app: las carpetas fijas nuevas se añaden una vez (antes de la Papelera)
        val extras = listOf(
            Triple(COMICS, "comicsAdded", Folder(COMICS, "Cómics", "📚", 0xFFE53935.toInt(), 0)),
            Triple(DESCARGAS, "descargasAdded", Folder(DESCARGAS, "Descargas", "⬇️", 0xFF00897B.toInt(), 0))
        )
        for ((id, flag, folder) in extras) {
            if (prefs(c).getBoolean(flag, false)) continue
            if (list.none { it.id == id }) {
                val idx = list.indexOfFirst { it.id == PAPELERA }.let { if (it < 0) list.size else it }
                list.add(idx, folder)
                saveFolders(c, list)
            }
            prefs(c).edit().putBoolean(flag, true).apply()
        }
        return list
    }

    private fun saveFolders(c: Context, folders: List<Folder>) {
        val arr = JSONArray()
        for (f in folders) {
            val o = JSONObject()
            o.put("id", f.id)
            o.put("name", f.name)
            o.put("icon", f.icon)
            o.put("color", f.color)
            o.put("shape", f.shape)
            arr.put(o)
        }
        prefs(c).edit().putString(KEY_FOLDERS, arr.toString()).apply()
    }

    fun add(c: Context, name: String, icon: String, color: Int, shape: Int): Folder {
        val list = all(c).toMutableList()
        val f = Folder("f" + System.currentTimeMillis(), name, icon, color, shape)
        list.add(f)
        saveFolders(c, list)
        return f
    }

    fun update(c: Context, folder: Folder) {
        saveFolders(c, all(c).map { if (it.id == folder.id) folder else it })
    }

    fun delete(c: Context, id: String) {
        if (isCore(id)) return
        saveFolders(c, all(c).filter { it.id != id })
    }

    // ---------- Qué foto está en qué carpeta ----------
    private fun assignments(c: Context): HashMap<String, String> {
        val cached = assignCache
        if (cached != null) return cached
        val map = HashMap<String, String>()
        try {
            val o = JSONObject(prefs(c).getString(KEY_ASSIGN, "{}") ?: "{}")
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = o.getString(k)
            }
        } catch (e: Exception) {
            // se ignora
        }
        assignCache = map
        return map
    }

    private fun saveAssign(c: Context, map: HashMap<String, String>) {
        val o = JSONObject()
        for ((k, v) in map) {
            o.put(k, v)
        }
        prefs(c).edit().putString(KEY_ASSIGN, o.toString()).apply()
    }

    fun assign(c: Context, keys: Collection<String>, folderId: String) {
        val map = assignments(c)
        for (k in keys) {
            map[k] = folderId
        }
        saveAssign(c, map)
    }

    // Fotos que están en una carpeta solo "dentro de la app" (sin mover el archivo), menos la papelera
    fun pendingAssignments(c: Context): Map<String, String> =
        assignments(c).filter { it.value != PAPELERA }

    fun removeAssignments(c: Context, keys: Collection<String>) {
        val map = assignments(c)
        for (k in keys) {
            map.remove(k)
        }
        saveAssign(c, map)
    }

    // Carpeta por defecto: WhatsApp si viene de WhatsApp, Películas si está en Movies, si no Cámara
    fun defaultFolder(item: MediaItem): String {
        val p = item.relPath.lowercase()
        if (p.contains("whatsapp")) return WHATSAPP
        if (p.startsWith("download")) return DESCARGAS
        if (p.startsWith("movies")) return PELICULAS
        return CAMARA
    }

    // Ruta en el móvil (dentro de DCIM) -> carpeta. Se recalcula solo si cambian las carpetas
    private var dirCacheRaw: String? = null
    private var dirCache: Map<String, String> = emptyMap()

    private fun dirMap(c: Context): Map<String, String> {
        val raw = prefs(c).getString(KEY_FOLDERS, null)
        if (raw != dirCacheRaw) {
            val m = HashMap<String, String>()
            for (f in all(c)) {
                val d = Storage.dirOf(f) ?: continue
                if (f.id != CAMARA) m[d.lowercase()] = f.id
            }
            dirCache = m
            dirCacheRaw = raw
        }
        return dirCache
    }

    fun folderIdOf(c: Context, item: MediaItem, validIds: Set<String>): String {
        val a = assignments(c)[item.key]
        if (a != null && validIds.contains(a)) return a
        val byDir = dirMap(c)[item.relPath.lowercase()]
        if (byDir != null && validIds.contains(byDir)) return byDir
        val d = defaultFolder(item)
        return if (validIds.contains(d)) d else CAMARA
    }
}

object BackgroundStore {
    val presets = listOf(
        Preset("Noche", 0xFF0F172A.toInt(), 0xFF1E3A8A.toInt()),
        Preset("Atardecer", 0xFF4B2A7B.toInt(), 0xFFFF8A5B.toInt()),
        Preset("Bosque", 0xFF14532D.toInt(), 0xFF65A30D.toInt()),
        Preset("Kawaii", 0xFFFBCFE8.toInt(), 0xFFC4B5FD.toInt()),
        Preset("Neón", 0xFF0B0221.toInt(), 0xFF5B1FA8.toInt()),
        Preset("Océano", 0xFF0369A1.toInt(), 0xFF7DD3FC.toInt()),
        Preset("Betis", 0xFF006B35.toInt(), 0xFFD8F3E3.toInt()),
        Preset("Verano", 0xFFF59E0B.toInt(), 0xFFFDE68A.toInt()),
        Preset("Grafito", 0xFF18181B.toInt(), 0xFF3F3F46.toInt()),
        Preset("Claro", 0xFFE5E7EB.toInt(), 0xFFF9FAFB.toInt()),
        Preset("Aurora", 0xFF0F766E.toInt(), 0xFF7C3AED.toInt()),
        Preset("Fuego", 0xFF7F1D1D.toInt(), 0xFFF97316.toInt()),
        Preset("Menta", 0xFF99F6E4.toInt(), 0xFFECFDF5.toInt()),
        Preset("Lavanda", 0xFFC4B5FD.toInt(), 0xFFF5F3FF.toInt()),
        Preset("Cielo", 0xFF38BDF8.toInt(), 0xFFE0F2FE.toInt()),
        Preset("Rosa", 0xFFF472B6.toInt(), 0xFFFFE4E6.toInt()),
        Preset("Chocolate", 0xFF3B2314.toInt(), 0xFF8B5E3C.toInt()),
        Preset("Medianoche", 0xFF020617.toInt(), 0xFF0F172A.toInt()),
        Preset("Primavera", 0xFF86EFAC.toInt(), 0xFFFDE68A.toInt()),
        Preset("Otoño", 0xFF7C2D12.toInt(), 0xFFFBBF24.toInt()),
        Preset("Navidad", 0xFF7F1D1D.toInt(), 0xFF14532D.toInt()),
        Preset("Hielo", 0xFF1E3A5F.toInt(), 0xFFBAE6FD.toInt()),
        Preset("Feria", 0xFFDC2626.toInt(), 0xFFFEF3C7.toInt()),
        Preset("Café", 0xFF44403C.toInt(), 0xFFD6C3A5.toInt()),
        Preset("Arena", 0xFFF5E6C8.toInt(), 0xFFE7C99A.toInt()),
        Preset("Esmeralda", 0xFF064E3B.toInt(), 0xFF34D399.toInt()),
        Preset("Rubí", 0xFF4C0519.toInt(), 0xFFE11D48.toInt()),
        Preset("Cobalto", 0xFF172554.toInt(), 0xFF3B82F6.toInt()),
        Preset("Mandarina", 0xFFEA580C.toInt(), 0xFFFED7AA.toInt()),
        Preset("Chicle", 0xFFEC4899.toInt(), 0xFFA78BFA.toInt()),
        Preset("Carbón", 0xFF000000.toInt(), 0xFF27272A.toInt()),
        Preset("Negro", 0xFF000000.toInt(), 0xFF000000.toInt()),
        Preset("Blanco", 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt()),
        Preset("Gris", 0xFF71717A.toInt(), 0xFF71717A.toInt()),
        Preset("Crema", 0xFFFEF3C7.toInt(), 0xFFFEF3C7.toInt())
    )

    private fun prefs(c: Context) = c.getSharedPreferences("galeria", Context.MODE_PRIVATE)

    fun get(c: Context): String = prefs(c).getString("bg", "preset:0") ?: "preset:0"

    fun set(c: Context, value: String) {
        prefs(c).edit().putString("bg", value).apply()
    }
}

// Ajustes de aspecto del escritorio (tamaño, separación, marco...)
object SettingsStore {
    private fun prefs(c: Context) = c.getSharedPreferences("galeria", Context.MODE_PRIVATE)

    fun iconSize(c: Context): Int = prefs(c).getInt("iconSize", 60)
    fun gapH(c: Context): Int = prefs(c).getInt("gapH", 6)
    fun gapV(c: Context): Int = prefs(c).getInt("gapV", 6)
    // 0 = automático (tantas columnas como quepan)
    fun cols(c: Context): Int = prefs(c).getInt("cols", 0)
    fun framed(c: Context): Boolean = prefs(c).getBoolean("framed", true)
    fun showCount(c: Context): Boolean = prefs(c).getBoolean("showCount", true)
    fun showNames(c: Context): Boolean = prefs(c).getBoolean("showNames", true)
    // false = cuadrícula, true = libre (cada icono donde quieras)
    fun free(c: Context): Boolean = prefs(c).getBoolean("free", false)

    fun setIconSize(c: Context, v: Int) { prefs(c).edit().putInt("iconSize", v).apply() }
    fun setGapH(c: Context, v: Int) { prefs(c).edit().putInt("gapH", v).apply() }
    fun setGapV(c: Context, v: Int) { prefs(c).edit().putInt("gapV", v).apply() }
    fun setCols(c: Context, v: Int) { prefs(c).edit().putInt("cols", v).apply() }
    fun setFramed(c: Context, v: Boolean) { prefs(c).edit().putBoolean("framed", v).apply() }
    fun setShowCount(c: Context, v: Boolean) { prefs(c).edit().putBoolean("showCount", v).apply() }
    fun setShowNames(c: Context, v: Boolean) { prefs(c).edit().putBoolean("showNames", v).apply() }
    fun setFree(c: Context, v: Boolean) { prefs(c).edit().putBoolean("free", v).apply() }

    fun reset(c: Context) {
        prefs(c).edit()
            .remove("iconSize").remove("gapH").remove("gapV")
            .remove("cols").remove("framed").remove("showCount").remove("showNames").remove("free")
            .apply()
    }
}

// Orden, posición libre y tamaño propio de cada icono del escritorio
object LayoutStore {
    private fun prefs(c: Context) = c.getSharedPreferences("galeria_layout", Context.MODE_PRIVATE)

    fun order(c: Context): List<String> {
        val s = prefs(c).getString("order", "") ?: ""
        return if (s.isEmpty()) emptyList() else s.split(",")
    }

    fun setOrder(c: Context, ids: List<String>) {
        prefs(c).edit().putString("order", ids.joinToString(",")).apply()
    }

    // Límites del tamaño propio de cada icono (en % del tamaño general)
    const val MIN_SCALE = 30
    const val MAX_SCALE = 250
    // Tope absoluto en dp, por si el tamaño general también está muy alto
    const val MAX_ICON_DP = 240

    // Tamaño de un icono en porcentaje (100 = tamaño normal)
    fun scale(c: Context, id: String): Int = prefs(c).getInt("ls_" + id, 100).coerceIn(MIN_SCALE, MAX_SCALE)

    fun setScale(c: Context, id: String, v: Int) {
        prefs(c).edit().putInt("ls_" + id, v.coerceIn(MIN_SCALE, MAX_SCALE)).apply()
    }

    fun hasPos(c: Context, id: String): Boolean {
        val p = prefs(c)
        return p.contains("lx_" + id) && p.contains("ly_" + id)
    }

    // Posición en dp dentro del escritorio libre
    fun posX(c: Context, id: String): Float = prefs(c).getFloat("lx_" + id, 0f)

    fun posY(c: Context, id: String): Float = prefs(c).getFloat("ly_" + id, 0f)

    fun setPos(c: Context, id: String, x: Float, y: Float) {
        prefs(c).edit().putFloat("lx_" + id, x).putFloat("ly_" + id, y).apply()
    }

    fun clearItem(c: Context, id: String) {
        prefs(c).edit().remove("ls_" + id).remove("lx_" + id).remove("ly_" + id).apply()
    }

    fun clearAll(c: Context) {
        prefs(c).edit().clear().apply()
    }
}

object MediaRepo {
    @Volatile
    var items: List<MediaItem> = emptyList()

    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    // Lee fotos y vídeos del móvil en segundo plano y avisa al terminar
    fun loadAsync(c: Context, done: () -> Unit) {
        val app = c.applicationContext
        executor.execute {
            val list = query(app)
            items = list
            handler.post { done() }
        }
    }

    // Tras mover archivos: cambia los datos de esas fotos sin volver a leer todo
    fun replace(updated: Map<String, MediaItem>) {
        if (updated.isEmpty()) return
        items = items.map { updated[it.key] ?: it }
    }

    private fun query(c: Context): List<MediaItem> {
        val list = ArrayList<MediaItem>()
        val cr = c.contentResolver

        try {
            val imgUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val proj = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.RELATIVE_PATH
            )
            cr.query(imgUri, proj, null, null, null)?.use { cur ->
                val iId = cur.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val iName = cur.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val iTaken = cur.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
                val iAdded = cur.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                val iPath = cur.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH)
                while (cur.moveToNext()) {
                    val id = cur.getLong(iId)
                    val taken = cur.getLong(iTaken)
                    val date = if (taken > 0) taken else cur.getLong(iAdded) * 1000
                    list.add(
                        MediaItem(
                            "i" + id,
                            ContentUris.withAppendedId(imgUri, id),
                            false,
                            date,
                            cur.getString(iPath) ?: "",
                            0L,
                            cur.getString(iName) ?: ""
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // sin permiso o error: se queda lo que haya
        }

        try {
            val vidUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val proj = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DATE_TAKEN,
                MediaStore.Video.Media.DATE_ADDED,
                MediaStore.Video.Media.RELATIVE_PATH,
                MediaStore.Video.Media.DURATION
            )
            cr.query(vidUri, proj, null, null, null)?.use { cur ->
                val iId = cur.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val iName = cur.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val iTaken = cur.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_TAKEN)
                val iAdded = cur.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val iPath = cur.getColumnIndexOrThrow(MediaStore.Video.Media.RELATIVE_PATH)
                val iDur = cur.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                while (cur.moveToNext()) {
                    val id = cur.getLong(iId)
                    val taken = cur.getLong(iTaken)
                    val date = if (taken > 0) taken else cur.getLong(iAdded) * 1000
                    list.add(
                        MediaItem(
                            "v" + id,
                            ContentUris.withAppendedId(vidUri, id),
                            true,
                            date,
                            cur.getString(iPath) ?: "",
                            cur.getLong(iDur),
                            cur.getString(iName) ?: ""
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // se ignora
        }

        list.sortByDescending { it.date }
        return list
    }
}

// PDF que hay en la carpeta Download del móvil (salen en la carpeta Descargas)
object DownloadsRepo {
    @Volatile
    var items: List<MediaItem> = emptyList()

    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    fun loadAsync(done: () -> Unit) {
        executor.execute {
            val list = scan()
            items = list
            handler.post { done() }
        }
    }

    private fun scan(): List<MediaItem> {
        if (!Storage.hasAllFiles()) return emptyList()
        val base = File(Storage.root(), "Download")
        if (!base.isDirectory) return emptyList()
        val out = ArrayList<MediaItem>()
        base.walkTopDown().maxDepth(4)
            .filter { it.isFile && it.extension.equals("pdf", true) && !it.name.startsWith(".") }
            .forEach { f ->
                val rel = (f.parentFile?.relativeTo(Storage.root())?.path ?: "Download") + "/"
                out.add(MediaItem("pdf:" + f.absolutePath, Uri.fromFile(f), false, f.lastModified(), rel, 0L, f.name, f))
            }
        return out
    }
}
