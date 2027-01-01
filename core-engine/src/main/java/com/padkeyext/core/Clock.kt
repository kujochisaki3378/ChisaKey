package com.padkeyext.core

/**
 * Platform-neutral millisecond wall-clock abstraction for deterministic unit tests
 * and explicit time injection across `:core-engine` and `:app`.
 */
fun interface Clock {
    fun nowMs(): Long

    companion object {
        val SYSTEM: Clock = Clock { System.currentTimeMillis() }
    }
}
