package com.skydive.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object History {
    private const val PREFS = "skydive"
    private const val KEY = "history"
    private const val MAX_ENTRIES = 30

    data class Entry(val command: String, val time: Long, val result: String)

    fun load(context: Context): MutableList<Entry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        val list = mutableListOf<Entry>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(Entry(o.optString("command"), o.optLong("time"), o.optString("result")))
            }
        } catch (t: Throwable) {
            // Ignore a corrupted history file.
        }
        return list
    }

    fun add(context: Context, command: String, result: String) {
        val list = load(context)
        list.add(0, Entry(command, System.currentTimeMillis(), result.take(200)))
        while (list.size > MAX_ENTRIES) list.removeAt(list.size - 1)
        save(context, list)
    }

    fun clear(context: Context) {
        save(context, mutableListOf())
    }

    private fun save(context: Context, list: MutableList<Entry>) {
        val arr = JSONArray()
        for (e in list) {
            arr.put(JSONObject().put("command", e.command).put("time", e.time).put("result", e.result))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, arr.toString())
            .apply()
    }
}
