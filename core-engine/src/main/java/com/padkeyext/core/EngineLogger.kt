package com.padkeyext.core

/**
 * Platform-neutral logging abstraction for `:core-engine` so core algorithms and mmap codecs
 * never depend on `android.util.Log`. `:app` wires [AndroidEngineLogger] at startup; JVM unit
 * tests use [NoOpEngineLogger] by default.
 */
interface EngineLogger {
    fun d(tag: String, message: String) {}
    fun i(tag: String, message: String) {}
    fun w(tag: String, message: String, throwable: Throwable? = null) {}
    fun e(tag: String, message: String, throwable: Throwable? = null) {}
}

object NoOpEngineLogger : EngineLogger

object EngineLog {
    @Volatile
    var logger: EngineLogger = NoOpEngineLogger

    fun d(tag: String, message: String) = logger.d(tag, message)
    fun i(tag: String, message: String) = logger.i(tag, message)
    fun w(tag: String, message: String, throwable: Throwable? = null) = logger.w(tag, message, throwable)
    fun e(tag: String, message: String, throwable: Throwable? = null) = logger.e(tag, message, throwable)
}
