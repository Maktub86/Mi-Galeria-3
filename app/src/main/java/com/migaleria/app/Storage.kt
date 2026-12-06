package com.migaleria.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executors

// Archivos de verdad en el móvil: cada carpeta de la app es una carpeta dentro de DCIM.
// Para mover fotos de cualquier app sin que Android pregunte cada vez hace falta
// el permiso "Acceso a todos los archivos" (también sirve para leer los cómics).
object Storage {
    const val CAMERA_DIR = "DCIM/Camera/"

    fun hasAllFiles(): Boolean = Environment.isExternalStorageManager()

    fun root(): File = Environment.getExternalStorageDirectory()

    fun openAllFilesSettings(a: Activity) {
        try {
            val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
            i.data = Uri.parse("package:" + a.packageName)
            a.startActivity(i)
        } catch (e: Exception) {
            try {
                a.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            } catch (e2: Exception) {
                Toast.makeText(a, "Ábrelo en Ajustes > Apps > Mi Galería > Permisos", Toast.LENGTH_LONG).show()
            }
        }
    }

    // Explica para qué es el permiso y lleva a la pantalla de Android para darlo
    fun askAllFiles(a: Activity, reason: String) {
        AlertDialog.Builder(a)
            .setTitle("Acceso a los archivos")
            .setMessage(
                reason + "\n\nEn la pantalla que se abre, activa \"Permitir acceso para gestionar todos los archivos\" " +
                    "y vuelve atrás. Todo se queda en tu móvil."
            )
            .setPositiveButton("Dar acceso") { _, _ -> openAllFilesSettings(a) }
            .setNegativeButton("Ahora no", null)
            .show()
    }

    // Nombre válido para una carpeta del móvil
    fun safeName(name: String): String {
        val n = name.replace(Regex("[\\\\/:*?\"<>|]"), "").trim().trimEnd('.').trim()
        return if (n.isEmpty()) "Carpeta" else n
    }

    // Carpeta del móvil de cada carpeta de la app (Papelera y Cómics no mueven fotos)
    fun dirOf(f: Folder): String? = when (f.id) {
        FolderStore.CAMARA -> CAMERA_DIR
        FolderStore.DESCARGAS -> "Download/"
        FolderStore.PAPELERA, FolderStore.COMICS -> null
        else -> "DCIM/" + safeName(f.name) + "/"
    }

    fun ensureDir(c: Context, rel: String) {
        if (!hasAllFiles()) return
        val d = File(root(), rel)
        if (!d.exists()) d.mkdirs()
        try {
            MediaScannerConnection.scanFile(c, arrayOf(d.absolutePath), null, null)
        } catch (e: Exception) {
            // no pasa nada
        }
    }

    fun removeDirIfEmpty(c: Context, rel: String) {
        if (!hasAllFiles()) return
        val d = File(root(), rel)
        val inside = d.list()
        if (d.isDirectory && (inside == null || inside.isEmpty())) {
            d.delete()
            try {
                MediaScannerConnection.scanFile(c, arrayOf(d.absolutePath), null, null)
            } catch (e: Exception) {
                // no pasa nada
            }
        }
    }

    // Si ya hay un archivo con ese nombre en la carpeta de destino: "foto (1).jpg"
    private fun freeName(rel: String, name: String): String {
        val dir = File(root(), rel)
        if (!File(dir, name).exists()) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 1
        while (File(dir, "$base ($n)$ext").exists()) n++
        return "$base ($n)$ext"
    }

    // Copia un archivo a otra carpeta del móvil (con el mismo nombre, o "nombre (1)" si ya existe)
    fun copyItem(c: Context, item: MediaItem, rel: String): Boolean {
        if (!hasAllFiles()) return false
        return try {
            val dir = File(root(), rel)
            dir.mkdirs()
            val target = File(dir, freeName(rel, item.name))
            c.contentResolver.openInputStream(item.uri)?.use { input ->
                target.outputStream().use { input.copyTo(it) }
            } ?: return false
            MediaScannerConnection.scanFile(c, arrayOf(target.absolutePath), null, null)
            true
        } catch (e: Exception) {
            false
        }
    }

    // Mueve un archivo a otra carpeta del móvil. Devuelve la foto actualizada o null si no se pudo.
    fun moveItem(c: Context, item: MediaItem, rel: String): MediaItem? {
        if (item.relPath.equals(rel, true)) return item
        if (!hasAllFiles()) return null
        val name = freeName(rel, item.name)
        return try {
            val cv = ContentValues()
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, rel)
            if (name != item.name) cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            val n = c.contentResolver.update(item.uri, cv, null, null)
            if (n > 0) item.copy(relPath = rel, name = name) else null
        } catch (e: Exception) {
            null
        }
    }
}

// Operaciones con carpetas que tocan archivos de verdad (en segundo plano)
object FolderOps {
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var warnedNoAccess = false

    private fun noAccessWarning(a: Activity) {
        if (warnedNoAccess) {
            Toast.makeText(a, "Movido solo dentro de la app (falta el acceso a los archivos)", Toast.LENGTH_SHORT).show()
            return
        }
        warnedNoAccess = true
        Storage.askAllFiles(
            a,
            "Para que las carpetas existan de verdad dentro de DCIM (y se vean igual al conectar el móvil al ordenador), " +
                "Mi Galería tiene que poder mover los archivos. Mientras tanto, lo muevo solo dentro de la app."
        )
    }

    // Mover fotos/vídeos a una carpeta. La papelera es solo de la app; el resto mueve el archivo a DCIM/<carpeta>.
    fun moveTo(a: Activity, items: List<MediaItem>, folderId: String, done: () -> Unit) {
        if (items.isEmpty()) {
            done()
            return
        }
        val keys = items.map { it.key }
        val folder = FolderStore.all(a).firstOrNull { it.id == folderId }
        val rel = if (folder != null) Storage.dirOf(folder) else null
        if (rel == null) {
            FolderStore.assign(a, keys, folderId)
            done()
            return
        }
        if (!Storage.hasAllFiles()) {
            FolderStore.assign(a, keys, folderId)
            noAccessWarning(a)
            done()
            return
        }
        val app = a.applicationContext
        executor.execute {
            Storage.ensureDir(app, rel)
            val moved = HashMap<String, MediaItem>()
            val failed = ArrayList<String>()
            for (it in items) {
                val r = Storage.moveItem(app, it, rel)
                if (r != null) moved[it.key] = r else failed.add(it.key)
            }
            handler.post {
                FolderStore.removeAssignments(app, moved.keys)
                if (failed.isNotEmpty()) {
                    FolderStore.assign(app, failed, folderId)
                    Toast.makeText(app, failed.size.toString() + " no se pudieron mover de verdad", Toast.LENGTH_SHORT).show()
                }
                MediaRepo.replace(moved)
                done()
            }
        }
    }

    fun createFolder(c: Context, f: Folder) {
        val rel = Storage.dirOf(f) ?: return
        val app = c.applicationContext
        executor.execute { Storage.ensureDir(app, rel) }
    }

    // Al cambiar el nombre, la carpeta del móvil también cambia y se llevan sus fotos
    fun renameFolder(c: Context, old: Folder, new: Folder, done: () -> Unit) {
        val oldRel = Storage.dirOf(old)
        val newRel = Storage.dirOf(new)
        if (oldRel == null || newRel == null || oldRel.equals(newRel, true) || !Storage.hasAllFiles()) {
            done()
            return
        }
        val app = c.applicationContext
        val inside = MediaRepo.items.filter { it.relPath.equals(oldRel, true) }
        executor.execute {
            Storage.ensureDir(app, newRel)
            val moved = HashMap<String, MediaItem>()
            for (it in inside) {
                val r = Storage.moveItem(app, it, newRel)
                if (r != null) moved[it.key] = r
            }
            Storage.removeDirIfEmpty(app, oldRel)
            handler.post {
                MediaRepo.replace(moved)
                done()
            }
        }
    }

    // Al borrar una carpeta, sus fotos pasan a Cámara (DCIM/Camera) y la carpeta vacía se quita
    fun deleteFolders(c: Context, folders: List<Folder>, done: () -> Unit) {
        val app = c.applicationContext
        val rels = folders.mapNotNull { Storage.dirOf(it) }.filter { !it.equals(Storage.CAMERA_DIR, true) }
        val ids = folders.map { it.id }.toSet()
        for (f in folders) {
            FolderStore.delete(app, f.id)
            LayoutStore.clearItem(app, f.id)
        }
        // Las fotos que estaban en esas carpetas solo dentro de la app vuelven a su sitio
        val stale = FolderStore.pendingAssignments(app).filter { ids.contains(it.value) }.keys
        FolderStore.removeAssignments(app, stale)
        if (!Storage.hasAllFiles() || rels.isEmpty()) {
            done()
            return
        }
        val inside = MediaRepo.items.filter { m -> rels.any { m.relPath.equals(it, true) } }
        executor.execute {
            val moved = HashMap<String, MediaItem>()
            for (it in inside) {
                val r = Storage.moveItem(app, it, Storage.CAMERA_DIR)
                if (r != null) moved[it.key] = r
            }
            for (r in rels) Storage.removeDirIfEmpty(app, r)
            handler.post {
                MediaRepo.replace(moved)
                done()
            }
        }
    }

    // Con el acceso dado: crea las carpetas en DCIM y mueve de verdad lo que estaba
    // metido en carpetas solo dentro de la app (de antes de este cambio o sin permiso)
    fun syncAll(c: Context, done: () -> Unit) {
        if (!Storage.hasAllFiles()) return
        val app = c.applicationContext
        val folders = FolderStore.all(app)
        val pending = FolderStore.pendingAssignments(app)
        val byKey = MediaRepo.items.associateBy { it.key }
        executor.execute {
            for (f in folders) {
                val rel = Storage.dirOf(f) ?: continue
                if (f.id != FolderStore.CAMARA) Storage.ensureDir(app, rel)
            }
            Storage.ensureDir(app, ComicRepo.DIR + "/")
            val moved = HashMap<String, MediaItem>()
            for ((key, fid) in pending) {
                val item = byKey[key] ?: continue
                val f = folders.firstOrNull { it.id == fid } ?: continue
                val rel = Storage.dirOf(f) ?: continue
                val r = Storage.moveItem(app, item, rel)
                if (r != null) moved[key] = r
            }
            handler.post {
                FolderStore.removeAssignments(app, moved.keys)
                MediaRepo.replace(moved)
                if (moved.isNotEmpty()) done()
            }
        }
    }
}
