package com.migaleria.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory

// Packs de iconos para las carpetas.
//  - "Clásico": emojis de siempre (el icono se guarda tal cual, p. ej. "📷").
//  - Packs de imagen: cada subcarpeta de assets/icons/ es un pack. Para añadir uno
//    nuevo basta con crear assets/icons/<nombre>/ y meter dentro los .png.
//    El icono se guarda como "pack:<nombre>/<archivo>.png".
object IconPacks {
    const val PREFIX = "pack:"
    const val CLASSIC = "clasico"
    private const val DIR = "icons"

    class Pack(val id: String, val name: String, val icons: List<String>)

    private val classicIcons = listOf(
        "📁", "📷", "💬", "🎬", "💼", "⭐", "🗑", "❤️",
        "🏠", "🚗", "🎁", "📚", "🎮", "📺", "🎵", "🎨",
        "🐶", "🐱", "🌸", "✈️", "🏖", "⚽", "🍕", "🎂",
        "👨‍👩‍👧", "📅", "🛒", "🔍", "📱", "💰", "🎉", "🌙"
    )

    // Nombres bonitos para los packs conocidos; los demás se ponen con mayúscula inicial
    private val names = mapOf(
        CLASSIC to "Clásico",
        "kawaii" to "Kawaii"
    )

    private var cachedPacks: List<Pack>? = null
    private val bitmaps = HashMap<String, Bitmap?>()

    fun isImage(icon: String): Boolean = icon.startsWith(PREFIX)

    fun packOf(icon: String): String {
        if (!isImage(icon)) return CLASSIC
        return icon.substring(PREFIX.length).substringBefore('/')
    }

    // Texto para poner delante del nombre de la carpeta en títulos y listas
    fun textPrefix(icon: String): String = if (isImage(icon) || icon.isEmpty()) "" else "$icon "

    fun packs(c: Context): List<Pack> {
        val cached = cachedPacks
        if (cached != null) return cached
        val list = ArrayList<Pack>()
        list.add(Pack(CLASSIC, names[CLASSIC] ?: "Clásico", classicIcons))
        try {
            val dirs = c.assets.list(DIR) ?: emptyArray()
            for (d in dirs.sorted()) {
                val files = (c.assets.list("$DIR/$d") ?: emptyArray())
                    .filter { it.endsWith(".png", true) || it.endsWith(".webp", true) || it.endsWith(".jpg", true) }
                    .sorted()
                if (files.isEmpty()) continue
                val nice = names[d] ?: d.replaceFirstChar { it.uppercase() }
                list.add(Pack(d, nice, files.map { PREFIX + d + "/" + it }))
            }
        } catch (e: Exception) {
            // sin packs de imagen
        }
        cachedPacks = list
        return list
    }

    fun bitmap(c: Context, icon: String): Bitmap? {
        if (!isImage(icon)) return null
        if (bitmaps.containsKey(icon)) return bitmaps[icon]
        val bmp = try {
            c.assets.open(DIR + "/" + icon.substring(PREFIX.length)).use { BitmapFactory.decodeStream(it) }
        } catch (e: Exception) {
            null
        }
        bitmaps[icon] = bmp
        return bmp
    }
}
