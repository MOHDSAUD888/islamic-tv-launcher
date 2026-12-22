package com.gathin.friendglobe.data

import android.content.Context
import org.json.JSONArray

data class EmojiEntry(val glyph: String, val name: String, val category: String)

object EmojiCatalog {
    val CATEGORIES = listOf("All", "Smileys", "People", "Animals", "Sports", "Vehicles", "Food", "Fun")

    @Volatile
    private var cached: List<EmojiEntry>? = null

    fun load(context: Context): List<EmojiEntry> {
        cached?.let { return it }
        return synchronized(this) {
            cached?.let { return it }
            val list = ArrayList<EmojiEntry>(1024)
            runCatching {
                val raw = context.assets.open("emojis.json").bufferedReader().use { it.readText() }
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONArray(i) ?: continue
                    val g = item.optString(0)
                    val n = item.optString(1)
                    val c = item.optString(2)
                    if (g.isNotEmpty()) list.add(EmojiEntry(g, n, c))
                }
            }
            if (list.isEmpty()) {
                list.add(EmojiEntry("\uD83D\uDE0E", "Smiling Face With Sunglasses", "Smileys"))
                list.add(EmojiEntry("\uD83E\uDD81", "Lion", "Animals"))
                list.add(EmojiEntry("\uD83D\uDE0A", "Smiling Face With Smiling Eyes", "Smileys"))
            }
            cached = list
            list
        }
    }
}
