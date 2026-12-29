package com.padkeyext.data.db

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure-JVM unit tests for [ClipboardRepository] internal-write loopback filtering
 * and short-term duplicate save suppression.
 */
class ClipboardRepositoryTest {

    private class FakeClipDao : ClipDao {
        private val lock = Any()
        private var nextId = 1L
        private val items = mutableListOf<ClipEntity>()
        private val flow = MutableStateFlow<List<ClipEntity>>(emptyList())

        val insertCount = AtomicInteger(0)
        val updateCount = AtomicInteger(0)

        private fun snapshot(): List<ClipEntity> =
            items.sortedWith(
                compareByDescending<ClipEntity> { it.isPinned }
                    .thenByDescending { it.updatedAt }
            )

        override suspend fun getAllClips(): List<ClipEntity> = synchronized(lock) { snapshot() }

        override fun observeAllClips(): Flow<List<ClipEntity>> = flow

        override suspend fun findByExactText(text: String): ClipEntity? =
            synchronized(lock) { items.firstOrNull { it.text == text } }

        override suspend fun insert(entity: ClipEntity): Long = synchronized(lock) {
            insertCount.incrementAndGet()
            items.removeAll { it.text == entity.text }
            val assignedId = if (entity.id == 0L) nextId++ else entity.id
            items.add(entity.copy(id = assignedId))
            flow.value = snapshot()
            assignedId
        }

        override suspend fun update(entity: ClipEntity) = synchronized(lock) {
            updateCount.incrementAndGet()
            val idx = items.indexOfFirst { it.id == entity.id }
            if (idx >= 0) {
                items[idx] = entity
                flow.value = snapshot()
            }
        }

        override suspend fun deleteById(id: Long) = synchronized(lock) {
            items.removeAll { it.id == id }
            flow.value = snapshot()
        }

        override suspend fun setPinned(id: Long, pinned: Boolean, updatedAt: Long) = synchronized(lock) {
            val idx = items.indexOfFirst { it.id == id }
            if (idx >= 0) {
                items[idx] = items[idx].copy(isPinned = pinned, updatedAt = updatedAt)
                flow.value = snapshot()
            }
        }

        override suspend fun updateTextById(id: Long, text: String, updatedAt: Long) = synchronized(lock) {
            val idx = items.indexOfFirst { it.id == id }
            if (idx >= 0) {
                items[idx] = items[idx].copy(text = text, updatedAt = updatedAt)
                flow.value = snapshot()
            }
        }

        override suspend fun recordUse(id: Long, now: Long) = synchronized(lock) {
            val idx = items.indexOfFirst { it.id == id }
            if (idx >= 0) {
                val cur = items[idx]
                items[idx] = cur.copy(useCount = cur.useCount + 1, lastUsedAt = now, updatedAt = now)
                flow.value = snapshot()
            }
        }

        override suspend fun clearNonPinned() = synchronized(lock) {
            items.removeAll { !it.isPinned }
            flow.value = snapshot()
        }

        override suspend fun countNonPinned(): Int = synchronized(lock) {
            items.count { !it.isPinned }
        }

        override suspend fun deleteLowestValueOverflow(limitToDelete: Int) = synchronized(lock) {
            val toDrop = items
                .filter { !it.isPinned }
                .sortedWith(compareBy<ClipEntity> { it.useCount }.thenBy { it.updatedAt })
                .take(limitToDelete)
                .map { it.id }
                .toSet()
            items.removeAll { it.id in toDrop }
            flow.value = snapshot()
        }
    }

    @Before
    fun setUp() {
        ClipboardRepository.resetTransientStateForTest()
    }

    @After
    fun tearDown() {
        ClipboardRepository.resetTransientStateForTest()
    }

    @Test
    fun internalWriteEchoSkipsIdenticalTextWithinWindow() = runBlocking {
        val dao = FakeClipDao()
        val t0 = 10_000L

        ClipboardRepository.recordInternalWrite("internal-text", nowMs = t0)

        assertTrue(
            "Exact-match text within echo window must be flagged as internal loopback",
            ClipboardRepository.shouldSkipInternalWriteEcho("internal-text", nowMs = t0 + 50L)
        )
        assertFalse(
            "saveClipboardText must skip identical internal-write loopback text",
            ClipboardRepository.saveClipboardText(dao, "internal-text", now = t0 + 50L)
        )
        assertEquals(0, dao.insertCount.get())
        assertTrue(dao.getAllClips().isEmpty())
    }

    @Test
    fun internalWriteDoesNotSwallowDifferentTextWithin100Ms() = runBlocking {
        val dao = FakeClipDao()
        val t0 = 20_000L

        ClipboardRepository.recordInternalWrite("internal-copy", nowMs = t0)

        // Different text copied only 50ms later (well inside both 100ms and legacy 600ms cooldown)
        assertFalse(
            "Different text must NOT be treated as an internal loopback echo",
            ClipboardRepository.shouldSkipInternalWriteEcho("user-fresh-copy", nowMs = t0 + 50L)
        )
        assertTrue(
            "Different text copied within 100ms must be persisted normally",
            ClipboardRepository.saveClipboardText(dao, "user-fresh-copy", now = t0 + 50L)
        )
        assertTrue(
            "Another different text copied at 90ms must also be persisted normally",
            ClipboardRepository.saveClipboardText(dao, "user-second-copy", now = t0 + 90L)
        )

        val stored = dao.getAllClips().map { it.text }
        assertEquals(listOf("user-second-copy", "user-fresh-copy"), stored)
        assertEquals(2, dao.insertCount.get())
    }

    @Test
    fun internalWriteSameTextAllowedAfterEchoWindowExpiresOrExternalCopy() = runBlocking {
        val dao = FakeClipDao()
        val t0 = 30_000L

        ClipboardRepository.recordInternalWrite("reusable-text", nowMs = t0)
        assertFalse(ClipboardRepository.saveClipboardText(dao, "reusable-text", now = t0 + 100L))

        val afterWindow = t0 + ClipboardRepository.INTERNAL_WRITE_ECHO_WINDOW_MS + 1L
        assertFalse(ClipboardRepository.shouldSkipInternalWriteEcho("reusable-text", nowMs = afterWindow))
        assertTrue(ClipboardRepository.saveClipboardText(dao, "reusable-text", now = afterWindow))

        // After a different external copy is saved, the stale internal write marker is cleared.
        val t1 = afterWindow + 5_000L
        ClipboardRepository.recordInternalWrite("alpha", nowMs = t1)
        assertTrue(ClipboardRepository.saveClipboardText(dao, "beta", now = t1 + 40L))
        assertTrue(ClipboardRepository.saveClipboardText(dao, "alpha", now = t1 + 80L))

        val stored = dao.getAllClips().map { it.text }
        assertEquals(listOf("alpha", "beta", "reusable-text"), stored)
    }

    @Test
    fun concurrentDuplicateSavesAreDeduplicatedWithoutBlockingDifferentText() = runBlocking {
        val dao = FakeClipDao()
        val t0 = 40_000L

        val results = listOf(
            async(Dispatchers.Default) { ClipboardRepository.saveClipboardText(dao, "shared-clip", now = t0) },
            async(Dispatchers.Default) { ClipboardRepository.saveClipboardText(dao, "shared-clip", now = t0 + 15L) },
            async(Dispatchers.Default) { ClipboardRepository.saveClipboardText(dao, "shared-clip", now = t0 + 30L) }
        ).awaitAll()

        assertEquals("Exactly one concurrent service save should write Room DB", 1, results.count { it })
        assertEquals(1, dao.insertCount.get())
        assertEquals(0, dao.updateCount.get())

        // Different text within 100ms is NOT deduplicated.
        assertTrue(ClipboardRepository.saveClipboardText(dao, "different-clip", now = t0 + 50L))
        assertEquals(2, dao.insertCount.get())

        // Invalidating a deleted clip allows immediate re-copy even inside DUPLICATE_SAVE_WINDOW_MS.
        ClipboardRepository.invalidateRecentSavedText("different-clip")
        assertTrue(ClipboardRepository.saveClipboardText(dao, "different-clip", now = t0 + 80L))
        assertEquals(1, dao.updateCount.get())
    }

    @Test
    fun outOfOrderTimestampsWithinWindowAreDeduplicated() = runBlocking {
        val dao = FakeClipDao()
        val t0 = 45_000L

        assertTrue(ClipboardRepository.saveClipboardText(dao, "out-of-order-clip", now = t0 + 30L))
        assertFalse(
            "Earlier timestamp arriving after a newer save within window must still deduplicate",
            ClipboardRepository.saveClipboardText(dao, "out-of-order-clip", now = t0)
        )
        assertFalse(
            "Subsequent arrival within window must still see intact lastSavedClip",
            ClipboardRepository.saveClipboardText(dao, "out-of-order-clip", now = t0 + 15L)
        )
        assertEquals(1, dao.insertCount.get())
        assertEquals(0, dao.updateCount.get())
    }

    @Test
    fun clearInternalWriteRecordAllowsImmediateSave() = runBlocking {
        val dao = FakeClipDao()
        val t0 = 50_000L

        ClipboardRepository.recordInternalWrite("failed-write", nowMs = t0)
        ClipboardRepository.clearInternalWriteRecord("failed-write")

        assertFalse(ClipboardRepository.shouldSkipInternalWriteEcho("failed-write", nowMs = t0 + 10L))
        assertTrue(ClipboardRepository.saveClipboardText(dao, "failed-write", now = t0 + 10L))
        assertEquals(1, dao.insertCount.get())
    }
}
