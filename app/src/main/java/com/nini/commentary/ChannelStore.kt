package com.nini.commentary

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class Channel(val name: String, val url: String)

/** Saves the audio links, the update-list URL and the last delay. */
class ChannelStore(context: Context) {

    private val prefs = context.getSharedPreferences("store", Context.MODE_PRIVATE)

    var channels: List<Channel>
        get() {
            val raw = prefs.getString("channels", null) ?: return emptyList()
            val arr = JSONArray(raw)
            return (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                Channel(o.getString("name"), o.getString("url"))
            }
        }
        set(value) {
            val arr = JSONArray()
            value.forEach { arr.put(JSONObject().put("name", it.name).put("url", it.url)) }
            prefs.edit().putString("channels", arr.toString()).apply()
        }

    /** Uses the URL saved in the app, or the one built in (gradle.properties) if none was saved. */
    var updateUrl: String
        get() = prefs.getString("update_url", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.DEFAULT_UPDATE_URL
        set(value) = prefs.edit().putString("update_url", value.trim()).apply()

    /** Remote key that opens the hidden control panel (0 = not set). */
    var triggerKey: Int
        get() = prefs.getInt("trigger_key", 0)
        set(value) = prefs.edit().putInt("trigger_key", value).apply()

    /** Keys that change the delay directly: index 0..3 = −10s, −1s, +1s, +10s. Defaults: red, green, yellow, blue. */
    fun actionKey(i: Int): Int = prefs.getInt("action_key_$i", DEFAULT_ACTION_KEYS[i])

    fun setActionKey(i: Int, keyCode: Int) = prefs.edit().putInt("action_key_$i", keyCode).apply()

    /** Which delay action this key triggers, or -1. */
    fun actionIndex(keyCode: Int): Int = (0..3).firstOrNull { actionKey(it) == keyCode } ?: -1

    /** Sync keys: 0 = "I saw it", 1 = "I heard it". Defaults: 1 and 2. */
    fun syncKey(i: Int): Int = prefs.getInt("sync_key_$i", DEFAULT_SYNC_KEYS[i])

    fun setSyncKey(i: Int, keyCode: Int) = prefs.edit().putInt("sync_key_$i", keyCode).apply()

    fun syncIndex(keyCode: Int): Int = (0..1).firstOrNull { syncKey(it) == keyCode } ?: -1

    /** Return to the previous app automatically after picking a sound. */
    var autoHide: Boolean
        get() = prefs.getBoolean("auto_hide", true)
        set(value) = prefs.edit().putBoolean("auto_hide", value).apply()

    var delayMs: Int
        get() = prefs.getInt("delay_ms", 0)
        set(value) = prefs.edit().putInt("delay_ms", value).apply()

    var lastChannelUrl: String
        get() = prefs.getString("last_channel", "") ?: ""
        set(value) = prefs.edit().putString("last_channel", value).apply()

    companion object {
        val DEFAULT_ACTION_KEYS = intArrayOf(
            android.view.KeyEvent.KEYCODE_PROG_RED,
            android.view.KeyEvent.KEYCODE_PROG_GREEN,
            android.view.KeyEvent.KEYCODE_PROG_YELLOW,
            android.view.KeyEvent.KEYCODE_PROG_BLUE
        )
        val DEFAULT_SYNC_KEYS = intArrayOf(
            android.view.KeyEvent.KEYCODE_1,
            android.view.KeyEvent.KEYCODE_2
        )
        val ACTION_DELTAS = intArrayOf(-10_000, -1_000, 1_000, 10_000)

        /**
         * Accepts:
         *  - M3U playlists (#EXTINF:-1,Name  then the URL on the next line)
         *  - "Name|URL" lines
         *  - "Name,URL" lines
         *  - bare URLs
         */
        fun parse(text: String): List<Channel> {
            val lines = text.lines().map { it.trim().removePrefix("﻿") }.filter { it.isNotEmpty() }
            val result = mutableListOf<Channel>()
            var pendingName: String? = null
            for (line in lines) {
                when {
                    line.startsWith("#EXTINF", ignoreCase = true) ->
                        pendingName = line.substringAfterLast(',').trim().ifEmpty { null }
                    line.startsWith("#") -> Unit
                    line.contains('|') -> {
                        val name = line.substringBefore('|').trim()
                        val url = line.substringAfter('|').trim()
                        if (isUrl(url)) result += Channel(name.ifEmpty { defaultName(result.size) }, url)
                    }
                    isUrl(line) -> {
                        result += Channel(pendingName ?: defaultName(result.size), line)
                        pendingName = null
                    }
                    line.contains(',') && isUrl(line.substringAfterLast(',').trim()) -> {
                        result += Channel(line.substringBeforeLast(',').trim(), line.substringAfterLast(',').trim())
                    }
                }
            }
            return result
        }

        private fun isUrl(s: String) = s.startsWith("http://", true) || s.startsWith("https://", true)

        private fun defaultName(i: Int) = "صوت ${i + 1}"

        /** Downloads text, following redirects (including http <-> https). Call off the main thread. */
        fun download(address: String): String {
            // Add a timestamp so GitHub/Gist caches always return the latest version.
            val sep = if (address.contains('?')) '&' else '?'
            var url = "$address${sep}t=${System.currentTimeMillis()}"
            repeat(6) {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 15000
                conn.readTimeout = 15000
                conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                conn.setRequestProperty("Cache-Control", "no-cache")
                conn.useCaches = false
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: error("Redirect without location")
                    url = URL(URL(url), loc).toString()
                    conn.disconnect()
                    return@repeat
                }
                if (code !in 200..299) error("HTTP $code")
                return conn.inputStream.bufferedReader().use { r -> r.readText() }
            }
            error("Too many redirects")
        }
    }
}
