package com.padkeyext.data.english

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream

/**
 * Memory-compact offline English next-word bigram index loaded from gzipped `assets/english_bigram.bin`
 * (16K+ trigger words, 64K+ high-frequency transitions compiled from MIT SymSpell bigrams).
 */
object EnglishBigramIndex {

    private const val TAG = "PadKeyExtEnBigram"
    private const val ASSET_NAME = "english_bigram.bin"

    private val loadLock = Any()

    @Volatile
    private var isLoaded = false

    @Volatile
    private var nextWordsByPrev: Map<String, Array<String>> = emptyMap()

    fun isLoaded(): Boolean = isLoaded

    fun triggerCount(): Int = nextWordsByPrev.size

    fun lookupNextWords(prevLower: String): Array<String>? {
        if (prevLower.isEmpty()) return null
        return nextWordsByPrev[prevLower]
    }

    suspend fun ensureLoaded(context: Context) {
        if (isLoaded) return
        withContext(Dispatchers.IO) {
            ensureLoadedBlocking(context)
        }
    }

    internal fun ensureLoadedBlocking(context: Context) {
        if (isLoaded) return
        synchronized(loadLock) {
            if (isLoaded) return
            val startMs = System.currentTimeMillis()
            try {
                val count = context.assets.open(ASSET_NAME).use { raw ->
                    loadFromStream(raw)
                }
                val elapsed = System.currentTimeMillis() - startMs
                Log.i(TAG, "Loaded $count English bigram triggers in ${elapsed}ms")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load $ASSET_NAME", e)
            }
        }
    }

    internal fun loadFromStreamForTest(inputStream: InputStream) {
        synchronized(loadLock) {
            loadFromStream(inputStream)
        }
    }

    private fun loadFromStream(raw: InputStream): Int {
        val map = HashMap<String, Array<String>>(24_576)
        GZIPInputStream(raw).use { gz ->
            BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    val tab = line.indexOf('\t')
                    if (tab > 0 && tab + 1 < line.length) {
                        val prev = line.substring(0, tab)
                        val rest = line.substring(tab + 1)
                        val tokens = rest.split(' ')
                        if (tokens.isNotEmpty()) {
                            map[prev] = tokens.toTypedArray()
                        }
                    }
                    line = reader.readLine()
                }
            }
        }
        nextWordsByPrev = map
        isLoaded = true
        return map.size
    }
}
