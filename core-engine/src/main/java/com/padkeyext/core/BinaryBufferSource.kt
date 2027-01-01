package com.padkeyext.core

import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Platform-neutral read-only [ByteBuffer] provider for zero-GC mmap binary dictionaries and
 * language models. `:app` supplies Android `AssetManager`/`FileChannel.map` implementations,
 * while pure JVM tests supply [FileBinaryBufferSource] or [ByteArrayBinaryBufferSource] directly.
 */
fun interface BinaryBufferSource {
    fun openReadOnlyBuffer(): ByteBuffer?
}

class FileBinaryBufferSource(private val file: File) : BinaryBufferSource {
    override fun openReadOnlyBuffer(): ByteBuffer? {
        if (!file.isFile) return null
        val len = file.length()
        if (len <= 0L || len > Int.MAX_VALUE.toLong()) return null
        return FileInputStream(file).use { fis ->
            fis.channel.map(FileChannel.MapMode.READ_ONLY, 0, len)
        }
    }
}

class ByteArrayBinaryBufferSource(private val bytes: ByteArray) : BinaryBufferSource {
    override fun openReadOnlyBuffer(): ByteBuffer? =
        if (bytes.isEmpty()) null else ByteBuffer.wrap(bytes).asReadOnlyBuffer()
}
