package com.example.animelist

import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache

/**
 * Synchroniczny cache tła anime — przechowuje załadowane Drawable'e
 * w pamięci, żeby przy przewijaniu listy nie uruchamiać ponownie Coila.
 *
 * Coil jest używany TYLKO przy pierwszym ładowaniu każdego obrazu.
 * Przy kolejnych bind-ach adapter sprawdza ten cache i wywołuje
 * setImageDrawable() bezpośrednio — zero async, zero dispatchu na IO.
 *
 * Pojemność: 35% dostępnej sterty JVM (w KB).
 */
object BackdropCache {

    private val maxKb: Int = (Runtime.getRuntime().maxMemory() / 1024 * 0.35).toInt()

    private val cache = object : LruCache<String, Drawable>(maxKb) {
        override fun sizeOf(key: String, value: Drawable): Int {
            // Dla BitmapDrawable liczymy dokładny rozmiar w KB
            return if (value is BitmapDrawable && !value.bitmap.isRecycled) {
                (value.bitmap.byteCount / 1024).coerceAtLeast(1)
            } else {
                64  // fallback dla innych typów drawable
            }
        }
    }

    /** Synchroniczne pobranie — null jeśli brak w cache lub bitmap został recyklingowany. */
    fun get(key: String): Drawable? {
        val d = cache.get(key) ?: return null
        // Sprawdź czy bitmap nie został recyklingowany przez GC/system
        if (d is BitmapDrawable && d.bitmap.isRecycled) {
            cache.remove(key)
            return null
        }
        return d
    }

    /** Zapisuje drawable pod kluczem. Wywoływane przez adapter po udanym ładowaniu Coilem. */
    fun put(key: String, drawable: Drawable) {
        if (drawable is BitmapDrawable && drawable.bitmap.isRecycled) return
        cache.put(key, drawable)
    }

    /** Usuwa wpis (np. po usunięciu anime lub zmianie okładki). */
    fun remove(key: String) {
        cache.remove(key)
    }

    /** Pełne czyszczenie — np. przy zmianie skórki, żeby odświeżyć obrazy. */
    fun evictAll() {
        cache.evictAll()
    }

    val size get(): Int = cache.size()
    val maxSize get(): Int = cache.maxSize()
}
