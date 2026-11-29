package com.example.animelist

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Zapisuje ostatnie MAX_SIZE akcji użytkownika w SharedPreferences.
 * Każdy wpis zawiera: czas, typ akcji i opis.
 */
object ActionHistory {

    private const val PREFS_NAME  = "action_history"
    private const val KEY_HISTORY = "history"
    const val MAX_SIZE = 25

    /** Reużywalna instancja per-wątek — SimpleDateFormat nie jest thread-safe. */
    private val TIME_FMT = ThreadLocal.withInitial {
        SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
    }

    data class Entry(val timestamp: Long, val label: String)

    /**
     * Read-modify-write of one JSON string, called from many IO coroutines at once (every list
     * edit logs here). Without the lock two concurrent adds read the same list and the later
     * write silently dropped the other entry.
     */
    @Synchronized
    fun add(context: Context, label: String) {
        val prefs   = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = load(prefs)
        val updated = (listOf(Entry(System.currentTimeMillis(), label)) + current)
            .take(MAX_SIZE)
        val arr = JSONArray()
        updated.forEach { e ->
            arr.put(JSONObject().apply {
                put("ts",    e.timestamp)
                put("label", e.label)
            })
        }
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    fun get(context: Context): List<Entry> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return load(prefs)
    }

    @Synchronized
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().remove(KEY_HISTORY).apply()
    }

    private fun load(prefs: android.content.SharedPreferences): List<Entry> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Entry(o.getLong("ts"), o.getString("label"))
            }
        } catch (_: Exception) { emptyList() }
    }

    fun formatTime(ts: Long): String = checkNotNull(TIME_FMT.get()).format(Date(ts))
}
