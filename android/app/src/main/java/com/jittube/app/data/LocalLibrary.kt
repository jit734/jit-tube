package com.jittube.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class LocalLibrary(context: Context) {
    private val prefs = context.getSharedPreferences("jit_tube_prefs", Context.MODE_PRIVATE)

    fun getHistory(): List<VideoCard> = readList("history")
    fun getLiked(): List<VideoCard> = readList("liked")

    fun addHistory(card: VideoCard) {
        val list = getHistory().toMutableList()
        list.removeAll { it.url == card.url }
        list.add(0, card)
        writeList("history", list.take(60))
    }

    fun clearHistory() {
        prefs.edit().remove("history").apply()
    }

    fun isLiked(url: String): Boolean = getLiked().any { it.url == url }

    fun toggleLike(card: VideoCard): Boolean {
        val list = getLiked().toMutableList()
        val removed = list.removeAll { it.url == card.url }
        if (!removed) {
            list.add(0, card)
        }
        writeList("liked", list)
        return !removed
    }

    fun getDefaultAudioOnly(): Boolean = prefs.getBoolean("default_audio_only", false)
    fun setDefaultAudioOnly(value: Boolean) {
        prefs.edit().putBoolean("default_audio_only", value).apply()
    }

    fun getUpdateRepo(): String = prefs.getString("update_repo", "jit734/jit-tube")?.ifBlank { "jit734/jit-tube" } ?: "jit734/jit-tube"
    fun setUpdateRepo(repo: String) {
        prefs.edit().putString("update_repo", repo.trim()).apply()
    }

    fun getAutoplay(): Boolean = prefs.getBoolean("autoplay_enabled", true)
    fun setAutoplay(value: Boolean) {
        prefs.edit().putBoolean("autoplay_enabled", value).apply()
    }

    private fun readList(key: String): List<VideoCard> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        VideoCard(
                            url = o.getString("url"),
                            title = o.optString("title", ""),
                            uploader = o.optString("uploader", ""),
                            thumbnailUrl = o.optString("thumb", ""),
                            avatarUrl = o.optString("avatar", ""),
                            durationSec = o.optLong("duration", 0L),
                            views = o.optLong("views", 0L),
                            publishedText = o.optString("published", ""),
                            isLive = o.optBoolean("live", false)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeList(key: String, list: List<VideoCard>) {
        val arr = JSONArray()
        for (c in list) {
            arr.put(
                JSONObject().apply {
                    put("url", c.url)
                    put("title", c.title)
                    put("uploader", c.uploader)
                    put("thumb", c.thumbnailUrl)
                    put("avatar", c.avatarUrl)
                    put("duration", c.durationSec)
                    put("views", c.views)
                    put("published", c.publishedText)
                    put("live", c.isLive)
                }
            )
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }
}
