package com.padkeyext.data.pinyin

import android.util.Log
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Lightweight direct cloud pinyin client using Google China's Input Tools endpoint
 * (verified reachable directly in mainland China without proxy).
 */
object CloudPinyinClient {

    private const val TAG = "PadKeyExtCloud"
    private val cache = LruCache<String, List<String>>(256)
    private val jaCache = LruCache<String, List<String>>(256)

    suspend fun fetchCandidates(pinyin: String): List<String> {
        val clean = pinyin.trim().lowercase()
        if (clean.length < 4) return emptyList()
        return fetchFromGoogleInputTools(clean, "zh-t-i0-pinyin", cache)
    }

    suspend fun fetchJapaneseCandidates(romaji: String): List<String> {
        val clean = romaji.trim().lowercase()
        if (clean.length < 3) return emptyList()
        return fetchFromGoogleInputTools(clean, "ja-t-i0-und", jaCache)
    }

    private suspend fun fetchFromGoogleInputTools(
        clean: String,
        itc: String,
        targetCache: LruCache<String, List<String>>
    ): List<String> {
        targetCache.get(clean)?.let { return it }

        return withContext(Dispatchers.IO) {
            var conn: HttpURLConnection? = null
            try {
                val encoded = URLEncoder.encode(clean, "UTF-8")
                val url = URL("https://www.google.cn/inputtools/request?text=$encoded&itc=$itc&num=5")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 900
                    readTimeout = 900
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                }

                if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                    return@withContext emptyList()
                }

                val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use {
                    it.readText()
                }

                val root = JSONArray(body)
                if (root.optString(0) != "SUCCESS") return@withContext emptyList()

                val entries = root.optJSONArray(1)?.optJSONArray(0) ?: return@withContext emptyList()
                val candArray = entries.optJSONArray(1) ?: return@withContext emptyList()

                val out = ArrayList<String>(candArray.length())
                for (i in 0 until candArray.length()) {
                    val word = candArray.optString(i).trim()
                    if (word.isNotEmpty()) out.add(word)
                }

                if (out.isNotEmpty()) {
                    targetCache.put(clean, out)
                }
                out
            } catch (e: Exception) {
                Log.d(TAG, "Cloud input ($itc) skipped: ${e.message}")
                emptyList()
            } finally {
                conn?.disconnect()
            }
        }
    }
}
