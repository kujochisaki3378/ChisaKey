package com.padkeyext.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM unit tests for [CloudSyncManager] auto-sync throttling, Wi-Fi gating,
 * tombstone JSON serialization/expiry pruning, device list persistence, and form-factor detection.
 */
class CloudSyncManagerTest {

    private val sixHoursMs = CloudSyncManager.AUTO_SYNC_INTERVAL_MS
    private val backoffMs = CloudSyncManager.AUTO_SYNC_FAILURE_BACKOFF_MS
    private val dayMs = 24L * 60L * 60L * 1000L

    @Test
    fun autoSyncThrottleRespectsEnableFlagsIntervalWifiAndFailureBackoff() {
        val now = 1_800_000_000_000L

        // Disabled globally or autoSync off or missing credentials -> never triggers
        assertFalse(
            CloudSyncManager.shouldTriggerAutoSync(
                enabled = false, autoSyncEnabled = true, autoSyncWifiOnly = true,
                isWifiValidated = true, hasRequiredCredentials = true,
                lastSyncedAtMs = 0L, lastAttemptAtMs = 0L, nowMs = now
            )
        )
        assertFalse(
            CloudSyncManager.shouldTriggerAutoSync(
                enabled = true, autoSyncEnabled = false, autoSyncWifiOnly = true,
                isWifiValidated = true, hasRequiredCredentials = true,
                lastSyncedAtMs = 0L, lastAttemptAtMs = 0L, nowMs = now
            )
        )
        assertFalse(
            CloudSyncManager.shouldTriggerAutoSync(
                enabled = true, autoSyncEnabled = true, autoSyncWifiOnly = false,
                isWifiValidated = false, hasRequiredCredentials = false,
                lastSyncedAtMs = 0L, lastAttemptAtMs = 0L, nowMs = now
            )
        )

        // Wi-Fi only gate: blocked on cellular, allowed on validated Wi-Fi
        assertFalse(
            CloudSyncManager.shouldTriggerAutoSync(
                enabled = true, autoSyncEnabled = true, autoSyncWifiOnly = true,
                isWifiValidated = false, hasRequiredCredentials = true,
                lastSyncedAtMs = 0L, lastAttemptAtMs = 0L, nowMs = now
            )
        )
        assertTrue(
            CloudSyncManager.shouldTriggerAutoSync(
                enabled = true, autoSyncEnabled = true, autoSyncWifiOnly = true,
                isWifiValidated = true, hasRequiredCredentials = true,
                lastSyncedAtMs = 0L, lastAttemptAtMs = 0L, nowMs = now
            )
        )
        // Wi-Fi-only disabled -> allowed on cellular too
        assertTrue(
            CloudSyncManager.shouldTriggerAutoSync(
                enabled = true, autoSyncEnabled = true, autoSyncWifiOnly = false,
                isWifiValidated = false, hasRequiredCredentials = true,
                lastSyncedAtMs = 0L, lastAttemptAtMs = 0L, nowMs = now
            )
        )

        // 6-hour interval gate: 5h59m blocked, exact 6h allowed
        assertFalse(
            CloudSyncManager.shouldTriggerAutoSync(
                enabled = true, autoSyncEnabled = true, autoSyncWifiOnly = true,
                isWifiValidated = true, hasRequiredCredentials = true,
                lastSyncedAtMs = now - (sixHoursMs - 60_000L), lastAttemptAtMs = 0L, nowMs = now
            )
        )
        assertTrue(
            CloudSyncManager.shouldTriggerAutoSync(
                enabled = true, autoSyncEnabled = true, autoSyncWifiOnly = true,
                isWifiValidated = true, hasRequiredCredentials = true,
                lastSyncedAtMs = now - sixHoursMs, lastAttemptAtMs = 0L, nowMs = now
            )
        )

        // Failure backoff gate: recent failed attempt within 30 min blocks rapid retry
        assertFalse(
            CloudSyncManager.shouldTriggerAutoSync(
                enabled = true, autoSyncEnabled = true, autoSyncWifiOnly = true,
                isWifiValidated = true, hasRequiredCredentials = true,
                lastSyncedAtMs = now - sixHoursMs - 10_000L,
                lastAttemptAtMs = now - (backoffMs - 1_000L),
                nowMs = now
            )
        )
        assertTrue(
            CloudSyncManager.shouldTriggerAutoSync(
                enabled = true, autoSyncEnabled = true, autoSyncWifiOnly = true,
                isWifiValidated = true, hasRequiredCredentials = true,
                lastSyncedAtMs = now - sixHoursMs - 10_000L,
                lastAttemptAtMs = now - backoffMs,
                nowMs = now
            )
        )
    }

    @Test
    fun tombstoneSerializationRoundTripsAndPrunesAfter90Days() {
        val t0 = 10_000_000L
        val k1 = SyncKeys.wordKey("ck", "ChisaKey")
        val k2 = SyncKeys.kaomojiKey("(\u3000^ω^)\n\"quote\"")

        var map = CloudSyncManager.recordTombstoneAndPrune(emptyMap(), k1, nowMs = t0)
        map = CloudSyncManager.recordTombstoneAndPrune(map, k2, nowMs = t0 + 10L * dayMs)

        val encoded = CloudSyncManager.encodeTombstonesJson(map)
        val decoded = CloudSyncManager.decodeTombstonesJson(encoded)
        assertEquals(map, decoded)
        assertEquals(t0, decoded[k1])
        assertEquals(t0 + 10L * dayMs, decoded[k2])

        // At day 91 from t0: k1 (>90 days) must be pruned, k2 (81 days) survives
        val day91 = t0 + 91L * dayMs
        val k3 = SyncKeys.wordKey("new", "新删词")
        val pruned = CloudSyncManager.recordTombstoneAndPrune(decoded, k3, nowMs = day91)
        assertFalse("k1 should expire after 90 days", k1 in pruned)
        assertTrue("k2 should survive at 81 days", k2 in pruned)
        assertEquals(day91, pruned[k3])

        // Malformed JSON degrades gracefully to empty map
        assertTrue(CloudSyncManager.decodeTombstonesJson("not-json").isEmpty())
        assertTrue(CloudSyncManager.decodeTombstonesJson(null).isEmpty())
    }

    @Test
    fun knownDevicesSerializationAndFormFactorDetectionWorkReliably() {
        assertEquals(SyncDeviceFormFactor.PHONE, CloudSyncManager.detectFormFactor(360))
        assertEquals(SyncDeviceFormFactor.PHONE, CloudSyncManager.detectFormFactor(599))
        assertEquals(SyncDeviceFormFactor.TABLET, CloudSyncManager.detectFormFactor(600))
        assertEquals(SyncDeviceFormFactor.TABLET, CloudSyncManager.detectFormFactor(840))

        val devices = listOf(
            SyncManifestDevice("dev-1", "Pixel 9", SyncDeviceFormFactor.PHONE, 123_456L),
            SyncManifestDevice("dev-2", "Pad Pro 13\"", SyncDeviceFormFactor.TABLET, 789_012L)
        )
        val json = CloudSyncManager.encodeKnownDevicesJson(devices)
        val restored = CloudSyncManager.decodeKnownDevicesJson(json)
        assertEquals(devices, restored)

        val summary = CloudSyncManager.formatRunSummary(
            SyncRunResult(
                success = true,
                discoveredDevices = 2,
                wordsAdded = 3,
                wordsDeleted = 1,
                symbolsAdded = 2
            )
        )
        assertTrue(summary.contains("2 台设备"))
        assertTrue(summary.contains("新增词 3"))
        assertTrue(summary.contains("删除词 1"))
        assertTrue(summary.contains("符号 2"))
    }

    @Test
    fun settingsTimestampUsesInitialSentinelOneAndOnlyBumpsOnRealLocalChange() {
        val t1000 = 1_700_000_000_000L
        val t1005 = t1000 + 5 * 60_000L
        val t1010 = t1000 + 10 * 60_000L

        // Brand-new device (never synced: prevHash == null && prevTs == 0L) -> returns 1L (NOT nowMs)
        assertEquals(
            1L,
            CloudSyncManager.computeSettingsTimestamp(
                prevHash = null,
                prevTs = 0L,
                currentHash = "hash-default",
                nowMs = t1005
            )
        )

        // Repeated sync with unchanged hash after initial baseline -> keeps 1L (still does not bump)
        assertEquals(
            1L,
            CloudSyncManager.computeSettingsTimestamp(
                prevHash = "hash-default",
                prevTs = 1L,
                currentHash = "hash-default",
                nowMs = t1005 + 10_000L
            )
        )

        // After pulling Device A's settings (ts = 10:00) and saving post-apply hash -> keeps 10:00
        assertEquals(
            t1000,
            CloudSyncManager.computeSettingsTimestamp(
                prevHash = "hash-from-device-a",
                prevTs = t1000,
                currentHash = "hash-from-device-a",
                nowMs = t1005 + 60_000L
            )
        )

        // Device B actively modifies local settings at 10:10 (prevHash != null && hash changed) -> bumps to 10:10
        assertEquals(
            t1010,
            CloudSyncManager.computeSettingsTimestamp(
                prevHash = "hash-from-device-a",
                prevTs = t1000,
                currentHash = "hash-modified-by-b",
                nowMs = t1010
            )
        )
    }
}
