package com.skydive.assistant

import android.content.Context

object Settings {
    private const val PREFS = "skydive"
    const val DEFAULT_BASE_URL = "https://openrouter.ai/api/v1"
    const val DEFAULT_MODEL = "google/gemini-2.5-flash"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun apiKey(context: Context): String =
        prefs(context).getString("api_key", "") ?: ""

    fun setApiKey(context: Context, value: String) {
        prefs(context).edit().putString("api_key", value).apply()
    }

    fun baseUrl(context: Context): String =
        prefs(context).getString("base_url", DEFAULT_BASE_URL)?.takeIf { it.isNotBlank() } ?: DEFAULT_BASE_URL

    fun setBaseUrl(context: Context, value: String) {
        prefs(context).edit().putString("base_url", value).apply()
    }

    fun model(context: Context): String =
        prefs(context).getString("model", DEFAULT_MODEL)?.takeIf { it.isNotBlank() } ?: DEFAULT_MODEL

    fun setModel(context: Context, value: String) {
        prefs(context).edit().putString("model", value).apply()
    }
}
