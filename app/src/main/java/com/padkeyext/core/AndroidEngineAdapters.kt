package com.padkeyext.core

import android.content.Context
import android.util.Log
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Android implementation of [EngineLogger] delegating to [android.util.Log].
 */
object AndroidEngineLogger : EngineLogger {
    override fun d(tag: String, message: String) {
        Log.d(tag, message)
    }

    override fun i(tag: String, message: String) {
        Log.i(tag, message)
    }

    override fun w(tag: String, message: String, throwable: Throwable?) {
        if (throwable != null) Log.w(tag, message, throwable) else Log.w(tag, message)
    }

    override fun e(tag: String, message: String, throwable: Throwable?) {
        if (throwable != null) Log.e(tag, message, throwable) else Log.e(tag, message)
    }
}

/**
 * Android `AssetManager` implementation of [BinaryBufferSource] using zero-GC `FileChannel.map`
 * for uncompressed APK assets (`noCompress += "bin"`) with stream fallback if compressed.
 */
class AssetBinaryBufferSource(
    private val context: Context,
    private val assetName: String
) : BinaryBufferSource {
    override fun openReadOnlyBuffer(): ByteBuffer {
        return try {
            context.assets.openFd(assetName).use { afd ->
                FileInputStream(afd.fileDescriptor).use { fis ->
                    fis.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
                }
            }
        } catch (_: Exception) {
            context.assets.open(assetName).use { ByteBuffer.wrap(it.readBytes()) }
        }
    }
}
