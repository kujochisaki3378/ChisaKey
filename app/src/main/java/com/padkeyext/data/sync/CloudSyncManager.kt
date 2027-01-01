package com.padkeyext.data.sync

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.padkeyext.core.Clock
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.english.EnglishEngine
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.SimpleJson
import com.padkeyext.data.symbol.CustomLexiconStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/**
 * Android runtime bridge & state holder for WebDAV cloud sync.
 *
 * Isolation guarantees:
 * - Uses its own private SharedPreferences (`chisakey_sync_meta`) that is NEVER exported by
 *   `AppPrefs` / `ChisaBackupManager` and NEVER logged into `CrashGuard`.
 * - Secrets (WebDAV password & optional E2EE passphrase) are stored exclusively in
 *   [SyncCredentialStore] (`chisakey_sync_secrets`, AndroidKeyStore AES-256-GCM).
 * - Never depends on `ime` or `ui` packages.
 */
class CloudSyncManager(
    private val appPrefs: AppPrefs = com.padkeyext.AppContainer.current.appPrefs,
    private val customLexiconStore: CustomLexiconStore = com.padkeyext.AppContainer.current.customLexiconStore,
    private val pinyinEngineProvider: () -> PinyinEngine = { com.padkeyext.AppContainer.current.pinyinEngine },
    private val pinyinBigramIndex: PinyinBigramIndex = com.padkeyext.AppContainer.current.pinyinBigramIndex,
    private val englishEngine: EnglishEngine = com.padkeyext.AppContainer.current.englishEngine,
    private val clock: Clock = Clock.SYSTEM,
    private val transportFactory: (WebDavConfig) -> SyncTransport = { WebDavSyncTransport(it) },
    private val customMetaPrefs: SharedPreferences? = null,
    private val customRollbackDir: File? = null
) {

    private val storageBridge: SyncLocalStorageBridge by lazy {
        SyncLocalStorageBridge(
            appPrefs = appPrefs,
            customLexiconStore = customLexiconStore,
            pinyinEngineProvider = pinyinEngineProvider,
            pinyinBigramIndex = pinyinBigramIndex,
            englishEngine = englishEngine
        )
    }

    private val syncMutex = Mutex()
    private val tombstoneLock = Any()
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var lastAutoSyncAttemptAtMs: Long = 0L

    private val _uiState = MutableStateFlow(CloudSyncUiState())
    val uiState: StateFlow<CloudSyncUiState> = _uiState.asStateFlow()

    fun init(context: Context): CloudSyncUiState {
        val appCtx = context.applicationContext
        val meta = metaPrefs(appCtx)
        val creds = SyncCredentialStore.create(appCtx)
        val snapshots = SyncRollbackStore.listSnapshots(rollbackDir(appCtx))
        val state = readUiStateFromPrefs(
            appCtx, meta, creds,
            status = _uiState.value.status,
            rollbackSnapshots = snapshots
        )
        _uiState.value = state
        return state
    }

    fun readSavedWebDavPassword(context: Context): String =
        SyncCredentialStore.create(context.applicationContext).getWebDavPassword()

    fun readSavedPassphrase(context: Context): String =
        SyncCredentialStore.create(context.applicationContext).getSyncPassphrase()

    fun updateConfiguration(
        context: Context,
        enabled: Boolean? = null,
        preset: WebDavPreset? = null,
        baseUrl: String? = null,
        remoteDir: String? = null,
        username: String? = null,
        password: String? = null,
        passphrase: String? = null,
        deviceName: String? = null,
        scope: SyncScopeSelection? = null,
        autoSyncEnabled: Boolean? = null,
        autoSyncWifiOnly: Boolean? = null
    ): CloudSyncUiState {
        val appCtx = context.applicationContext
        val meta = metaPrefs(appCtx)
        val creds = SyncCredentialStore.create(appCtx)
        ensureDeviceIdentity(meta)

        val editor = meta.edit()
        enabled?.let { editor.putBoolean(KEY_ENABLED, it) }
        preset?.let { editor.putString(KEY_PRESET, it.id) }
        baseUrl?.let { editor.putString(KEY_BASE_URL, it.trim()) }
        remoteDir?.let { editor.putString(KEY_REMOTE_DIR, it.trim().ifEmpty { CloudSyncUiState.DEFAULT_REMOTE_DIR }) }
        username?.let { editor.putString(KEY_USERNAME, it.trim()) }
        deviceName?.let {
            val clean = it.trim().take(40)
            if (clean.isNotEmpty()) editor.putString(KEY_DEVICE_NAME, clean)
        }
        scope?.let { s ->
            editor.putBoolean(KEY_SCOPE_WORDS, s.includeCustomWords)
            editor.putBoolean(KEY_SCOPE_SYMBOLS, s.includeSymbolsAndKaomoji)
            editor.putBoolean(KEY_SCOPE_LEARNING, s.includeLearningHabits)
            editor.putBoolean(KEY_SCOPE_GENERAL, s.includeGeneralSettings)
            editor.putBoolean(KEY_SCOPE_LAYOUT, s.includeSameFormFactorLayout)
        }
        autoSyncEnabled?.let { editor.putBoolean(KEY_AUTO_SYNC, it) }
        autoSyncWifiOnly?.let { editor.putBoolean(KEY_AUTO_WIFI_ONLY, it) }
        editor.apply()

        if (password != null) creds.setWebDavPassword(password)
        if (passphrase != null) creds.setSyncPassphrase(passphrase)

        val next = readUiStateFromPrefs(appCtx, meta, creds, status = _uiState.value.status)
        _uiState.value = next
        return next
    }

    /**
     * Records a deletion tombstone for a custom or learned word so peer devices do not resurrect it.
     */
    fun recordDeletedWord(
        context: Context,
        code: String,
        word: String,
        nowMs: Long = clock.nowMs()
    ) {
        val cleanCode = SyncKeys.normalizeWordCode(code)
        val cleanWord = word.trim()
        if (cleanCode.isEmpty() || cleanWord.isEmpty()) return
        val key = SyncKeys.wordKey(cleanCode, cleanWord)
        val meta = metaPrefs(context.applicationContext)
        synchronized(tombstoneLock) {
            val existing = decodeTombstonesJson(meta.getString(KEY_DELETED_WORDS, null))
            val updated = recordTombstoneAndPrune(existing, key, nowMs)
            meta.edit().putString(KEY_DELETED_WORDS, encodeTombstonesJson(updated)).apply()
        }
    }

    /**
     * Records a deletion tombstone for a custom kaomoji, emoji, symbol, or V-group.
     */
    fun recordDeletedSymbol(
        context: Context,
        category: SyncSymbolCategory,
        symbolOrPrefix: String,
        nowMs: Long = clock.nowMs()
    ) {
        val key = when (category) {
            SyncSymbolCategory.KAOMOJI -> {
                val s = SyncKeys.normalizeSymbolContent(symbolOrPrefix)
                if (s.isEmpty()) return else SyncKeys.kaomojiKey(s)
            }
            SyncSymbolCategory.EMOJI -> {
                val s = symbolOrPrefix.trim()
                if (s.isEmpty()) return else SyncKeys.emojiKey(s)
            }
            SyncSymbolCategory.SYMBOL -> {
                val s = symbolOrPrefix.trim()
                if (s.isEmpty()) return else SyncKeys.symbolKey(s)
            }
            SyncSymbolCategory.VGROUP -> {
                val p = symbolOrPrefix.trim().lowercase().filter { it in 'a'..'z' || it in '0'..'9' }
                if (p.isEmpty()) return else SyncKeys.vGroupKey(p)
            }
        }
        val meta = metaPrefs(context.applicationContext)
        synchronized(tombstoneLock) {
            val existing = decodeTombstonesJson(meta.getString(KEY_DELETED_SYMBOLS, null))
            val updated = recordTombstoneAndPrune(existing, key, nowMs)
            meta.edit().putString(KEY_DELETED_SYMBOLS, encodeTombstonesJson(updated)).apply()
        }
    }

    suspend fun testConnection(
        context: Context,
        baseUrl: String? = null,
        remoteDir: String? = null,
        username: String? = null,
        password: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val meta = metaPrefs(appCtx)
        val creds = SyncCredentialStore.create(appCtx)
        val cur = readUiStateFromPrefs(appCtx, meta, creds, status = CloudSyncStatus.TESTING)
        _uiState.value = cur

        val effUrl = (baseUrl ?: cur.baseUrl).trim()
        val effDir = (remoteDir ?: cur.remoteDir).trim().ifEmpty { CloudSyncUiState.DEFAULT_REMOTE_DIR }
        val effUser = (username ?: cur.username).trim()
        val effPass = password ?: creds.getWebDavPassword()

        val result = if (effUrl.isEmpty()) {
            Result.failure(IllegalArgumentException("请先填写 WebDAV 服务器地址"))
        } else if (effUser.isEmpty() || effPass.isEmpty()) {
            Result.failure(IllegalArgumentException("请填写 WebDAV 账号与密码"))
        } else {
            val transport = transportFactory(
                WebDavConfig(baseUrl = effUrl, remoteDir = effDir, username = effUser, password = effPass)
            )
            transport.testConnection()
        }

        val summary = result.fold(
            onSuccess = { "WebDAV 连接测试成功" },
            onFailure = { err -> err.message ?: "连接失败，请检查配置" }
        )
        _uiState.value = readUiStateFromPrefs(appCtx, meta, creds, status = CloudSyncStatus.IDLE)
            .copy(lastResultSuccess = result.isSuccess, lastResultSummary = summary)
        result
    }

    suspend fun syncNow(
        context: Context,
        database: AppDatabase
    ): SyncRunResult = withContext(Dispatchers.IO) {
        if (!syncMutex.tryLock()) {
            return@withContext SyncRunResult(
                success = false,
                errorMessage = "云同步正在进行中，请稍候",
                errorCode = SyncErrorCode.TRANSPORT_ERROR
            )
        }
        val appCtx = context.applicationContext
        val meta = metaPrefs(appCtx)
        val creds = SyncCredentialStore.create(appCtx)
        try {
            val cur = readUiStateFromPrefs(appCtx, meta, creds, status = CloudSyncStatus.SYNCING)
            _uiState.value = cur
            val nowMs = clock.nowMs()
            lastAutoSyncAttemptAtMs = nowMs

            val password = creds.getWebDavPassword()
            val passphrase = creds.getSyncPassphrase().takeIf { it.isNotBlank() }
            if (cur.baseUrl.isBlank() || cur.username.isBlank() || password.isBlank()) {
                val fail = SyncRunResult(
                    success = false,
                    syncedAtMs = nowMs,
                    errorMessage = "请先填写完整的 WebDAV 地址、账号和密码",
                    errorCode = SyncErrorCode.INVALID_CONFIG
                )
                persistSyncOutcome(appCtx, meta, creds, fail, null)
                return@withContext fail
            }

            val transport = transportFactory(
                WebDavConfig(
                    baseUrl = cur.baseUrl,
                    remoteDir = cur.remoteDir,
                    username = cur.username,
                    password = password
                )
            )
            val syncConfig = SyncConfig(
                deviceId = cur.deviceId,
                deviceName = cur.deviceName,
                formFactor = cur.formFactor,
                scope = cur.scope,
                passphrase = passphrase
            )

            var baselineGeneralUpdatedAt = 0L
            var baselineLayoutUpdatedAt = 0L
            var latestMergeOutcome: SyncMergeOutcome? = null

            val result = SyncCoordinator.syncOnce(
                transport = transport,
                localStateProvider = {
                    val built = buildLocalSyncState(appCtx, database, meta, nowMs)
                    baselineGeneralUpdatedAt = built.generalSettingsUpdatedAt
                    baselineLayoutUpdatedAt = built.layoutSettingsUpdatedAt
                    built
                },
                localStateApplier = { merged ->
                    applyMergedSyncState(
                        appCtx = appCtx,
                        database = database,
                        meta = meta,
                        merged = merged,
                        outcome = latestMergeOutcome,
                        scope = cur.scope,
                        prevGeneralUpdatedAt = baselineGeneralUpdatedAt,
                        prevLayoutUpdatedAt = baselineLayoutUpdatedAt
                    )
                },
                config = syncConfig,
                nowMs = nowMs,
                onBeforeApply = { localBeforeSync, mergeOutcome ->
                    latestMergeOutcome = mergeOutcome
                    if (SyncRollbackStore.hasSubstantialChanges(mergeOutcome)) {
                        SyncRollbackStore.saveSnapshot(
                            dir = rollbackDir(appCtx),
                            localState = localBeforeSync,
                            reason = SyncRollbackStore.REASON_BEFORE_SYNC,
                            changeSummary = SyncRollbackStore.formatChangeSummary(mergeOutcome),
                            nowMs = nowMs
                        )
                    }
                }
            )

            val updatedDevices = if (result.success) {
                transport.getFile(SyncPaths.MANIFEST_PATH)
                    .getOrNull()
                    ?.let { bytes -> runCatching { SyncPayloadCodec.decodeManifest(bytes).devices }.getOrNull() }
            } else {
                null
            }
            persistSyncOutcome(appCtx, meta, creds, result, updatedDevices)
            result
        } finally {
            if (_uiState.value.status == CloudSyncStatus.SYNCING) {
                _uiState.value = readUiStateFromPrefs(
                    appCtx, meta, creds,
                    status = CloudSyncStatus.IDLE,
                    rollbackSnapshots = SyncRollbackStore.listSnapshots(rollbackDir(appCtx))
                )
            }
            syncMutex.unlock()
        }
    }

    /**
     * One-click local rollback to a previously saved snapshot.
     * Guards concurrency with [syncMutex], backs up current local state before restoring,
     * refreshes timestamps & clears tombstones for restored entries so the next cloud sync
     * does not immediately overwrite the rollback, and refreshes in-memory lexicon caches.
     */
    suspend fun rollbackToSnapshot(
        context: Context,
        database: AppDatabase,
        snapshotId: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!syncMutex.tryLock()) {
            return@withContext Result.failure(IllegalStateException("云同步或回滚正在进行中，请稍候"))
        }
        val appCtx = context.applicationContext
        val meta = metaPrefs(appCtx)
        val creds = SyncCredentialStore.create(appCtx)
        val dir = rollbackDir(appCtx)
        try {
            _uiState.value = readUiStateFromPrefs(appCtx, meta, creds, status = CloudSyncStatus.SYNCING)
            val nowMs = clock.nowMs()
            val target = SyncRollbackStore.loadSnapshot(dir, snapshotId)
                ?: return@withContext Result.failure(IllegalStateException("未找到该本地快照或快照文件已损坏"))

            val currentLocal = buildLocalSyncState(appCtx, database, meta, nowMs)
            SyncRollbackStore.saveSnapshot(
                dir = dir,
                localState = currentLocal,
                reason = SyncRollbackStore.REASON_BEFORE_ROLLBACK,
                changeSummary = "恢复历史版本前自动保留当前状态",
                nowMs = nowMs
            )

            val restored = SyncRollbackStore.prepareStateForRollback(
                target = target,
                currentState = currentLocal,
                nowMs = nowMs
            )
            val fullScope = SyncScopeSelection(true, true, true, true, true)
            storageBridge.writeWordsAndSymbols(appCtx, database, restored, fullScope, exactRollbackReplace = true)
            if (restored.generalSettings.isNotEmpty()) {
                applyAndPersistSettingsHash(
                    meta, KEY_GENERAL_HASH, KEY_GENERAL_UPDATED_AT,
                    restored.generalSettings, restored.generalSettingsUpdatedAt,
                    storageBridge::exportSanitizedGeneralSettings
                )
            }
            if (restored.layoutSettings.isNotEmpty()) {
                applyAndPersistSettingsHash(
                    meta, KEY_LAYOUT_HASH, KEY_LAYOUT_UPDATED_AT,
                    restored.layoutSettings, restored.layoutSettingsUpdatedAt,
                    storageBridge::exportSanitizedLayoutSettings
                )
            }
            persistTombstones(meta, restored.deletedWords, restored.deletedSymbols)
            storageBridge.refreshLexiconCaches(database)

            val summary = "已恢复本地快照（恢复前已自动备份当前状态，可点击「立即同步」同步至其他设备）"
            meta.edit().putBoolean(KEY_LAST_RESULT_OK, true).putString(KEY_LAST_RESULT_SUMMARY, summary).apply()
            _uiState.value = readUiStateFromPrefs(appCtx, meta, creds, CloudSyncStatus.IDLE, SyncRollbackStore.listSnapshots(dir))
            Result.success(Unit)
        } catch (e: Exception) {
            val msg = "恢复本地快照失败：${e.message ?: e.javaClass.simpleName}"
            meta.edit().putBoolean(KEY_LAST_RESULT_OK, false).putString(KEY_LAST_RESULT_SUMMARY, msg).apply()
            _uiState.value = readUiStateFromPrefs(appCtx, meta, creds, CloudSyncStatus.IDLE, SyncRollbackStore.listSnapshots(dir))
            Result.failure(e)
        } finally {
            if (_uiState.value.status == CloudSyncStatus.SYNCING) {
                _uiState.value = readUiStateFromPrefs(appCtx, meta, creds, CloudSyncStatus.IDLE, SyncRollbackStore.listSnapshots(dir))
            }
            syncMutex.unlock()
        }
    }

    suspend fun deleteRollbackSnapshot(
        context: Context,
        snapshotId: String
    ): Boolean = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val appCtx = context.applicationContext
            val dir = rollbackDir(appCtx)
            val deleted = SyncRollbackStore.deleteSnapshot(dir, snapshotId)
            val meta = metaPrefs(appCtx)
            val creds = SyncCredentialStore.create(appCtx)
            _uiState.value = readUiStateFromPrefs(
                appCtx, meta, creds,
                status = _uiState.value.status,
                rollbackSnapshots = SyncRollbackStore.listSnapshots(dir)
            )
            deleted
        }
    }

    /**
     * Low-overhead background check invoked from [MainActivity] launch and IME `onFinishInputView`.
     * Never blocks the caller thread or typing hot path.
     */
    fun triggerAutoSyncIfDue(
        context: Context,
        database: AppDatabase,
        nowMs: Long = clock.nowMs()
    ): Boolean {
        val appCtx = context.applicationContext
        val meta = metaPrefs(appCtx)
        val enabled = meta.getBoolean(KEY_ENABLED, false)
        val autoSync = meta.getBoolean(KEY_AUTO_SYNC, false)
        val wifiOnly = meta.getBoolean(KEY_AUTO_WIFI_ONLY, true)
        val baseUrl = meta.getString(KEY_BASE_URL, "").orEmpty()
        val username = meta.getString(KEY_USERNAME, "").orEmpty()
        val lastSynced = meta.getLong(KEY_LAST_SYNCED_AT, 0L)
        val hasCreds = baseUrl.isNotBlank() && username.isNotBlank() &&
            SyncCredentialStore.create(appCtx).hasWebDavPassword()
        val wifiOk = if (wifiOnly) isWifiValidated(appCtx) else true

        val shouldRun = shouldTriggerAutoSync(
            enabled = enabled,
            autoSyncEnabled = autoSync,
            autoSyncWifiOnly = wifiOnly,
            isWifiValidated = wifiOk,
            hasRequiredCredentials = hasCreds,
            lastSyncedAtMs = lastSynced,
            lastAttemptAtMs = lastAutoSyncAttemptAtMs,
            nowMs = nowMs
        )
        if (!shouldRun) return false
        lastAutoSyncAttemptAtMs = nowMs
        backgroundScope.launch {
            runCatching { syncNow(appCtx, database) }
        }
        return true
    }

    // ---- Android Local State Bridge ----

    private suspend fun buildLocalSyncState(
        appCtx: Context,
        database: AppDatabase,
        meta: SharedPreferences,
        nowMs: Long
    ): SyncLocalState {
        appPrefs.init(appCtx)
        val fallbackTs = meta.getLong(KEY_LAST_SYNCED_AT, 0L).takeIf { it > 0L } ?: 1L
        val settings = appPrefs.settings.value
        val generalMap = storageBridge.exportSanitizedGeneralSettings(settings)
        val layoutMap = storageBridge.exportSanitizedLayoutSettings(settings)
        val generalUpdatedAt = resolveSettingsTimestamp(meta, KEY_GENERAL_HASH, KEY_GENERAL_UPDATED_AT, generalMap, nowMs)
        val layoutUpdatedAt = resolveSettingsTimestamp(meta, KEY_LAYOUT_HASH, KEY_LAYOUT_UPDATED_AT, layoutMap, nowMs)
        val (deletedWords, deletedSymbols) = synchronized(tombstoneLock) {
            SyncMergeEngine.pruneExpiredTombstones(decodeTombstonesJson(meta.getString(KEY_DELETED_WORDS, null)), nowMs) to
                SyncMergeEngine.pruneExpiredTombstones(decodeTombstonesJson(meta.getString(KEY_DELETED_SYMBOLS, null)), nowMs)
        }
        return storageBridge.readLocalState(
            appCtx = appCtx,
            database = database,
            fallbackTs = fallbackTs,
            generalUpdatedAt = generalUpdatedAt,
            layoutUpdatedAt = layoutUpdatedAt,
            deletedWords = deletedWords,
            deletedSymbols = deletedSymbols,
            generalMap = generalMap,
            layoutMap = layoutMap
        )
    }

    private suspend fun applyMergedSyncState(
        appCtx: Context,
        database: AppDatabase,
        meta: SharedPreferences,
        merged: SyncLocalState,
        outcome: SyncMergeOutcome?,
        scope: SyncScopeSelection,
        prevGeneralUpdatedAt: Long,
        prevLayoutUpdatedAt: Long
    ) {
        storageBridge.writeWordsAndSymbols(
            appCtx = appCtx,
            database = database,
            state = merged,
            scope = scope,
            exactRollbackReplace = false
        )

        if (scope.includeGeneralSettings && merged.generalSettings.isNotEmpty()) {
            val remoteApplied = outcome?.generalSettingsApplied ?: (merged.generalSettingsUpdatedAt > prevGeneralUpdatedAt)
            if (remoteApplied) {
                applyAndPersistSettingsHash(
                    meta, KEY_GENERAL_HASH, KEY_GENERAL_UPDATED_AT,
                    merged.generalSettings, merged.generalSettingsUpdatedAt,
                    storageBridge::exportSanitizedGeneralSettings
                )
            } else if (merged.generalSettingsUpdatedAt > prevGeneralUpdatedAt) {
                meta.edit().putLong(KEY_GENERAL_UPDATED_AT, merged.generalSettingsUpdatedAt).apply()
            }
        }

        if (scope.includeSameFormFactorLayout && merged.layoutSettings.isNotEmpty()) {
            val remoteApplied = outcome?.layoutApplied ?: (merged.layoutSettingsUpdatedAt > prevLayoutUpdatedAt)
            if (remoteApplied) {
                applyAndPersistSettingsHash(
                    meta, KEY_LAYOUT_HASH, KEY_LAYOUT_UPDATED_AT,
                    merged.layoutSettings, merged.layoutSettingsUpdatedAt,
                    storageBridge::exportSanitizedLayoutSettings
                )
            } else if (merged.layoutSettingsUpdatedAt > prevLayoutUpdatedAt) {
                meta.edit().putLong(KEY_LAYOUT_UPDATED_AT, merged.layoutSettingsUpdatedAt).apply()
            }
        }

        persistTombstones(meta, merged.deletedWords, merged.deletedSymbols)
        storageBridge.refreshLexiconCaches(database)
    }

    private fun applyAndPersistSettingsHash(
        meta: SharedPreferences,
        hashKey: String,
        tsKey: String,
        settingsMap: Map<String, Any?>,
        updatedAt: Long,
        exportAfterApply: (com.padkeyext.data.prefs.PadKeySettings) -> Map<String, Any?>
    ) {
        storageBridge.applySanitizedSettingsMap(settingsMap)
        // Re-export applied settings before hashing so minor-version new defaults won't look like local edits.
        val postApplied = exportAfterApply(appPrefs.settings.value)
        meta.edit()
            .putString(hashKey, sha256Hex(SyncPayloadCodec.toJsonString(postApplied)))
            .putLong(tsKey, updatedAt)
            .apply()
    }

    private fun persistTombstones(
        meta: SharedPreferences,
        deletedWords: Map<String, Long>,
        deletedSymbols: Map<String, Long>
    ) {
        synchronized(tombstoneLock) {
            meta.edit()
                .putString(KEY_DELETED_WORDS, encodeTombstonesJson(deletedWords))
                .putString(KEY_DELETED_SYMBOLS, encodeTombstonesJson(deletedSymbols))
                .apply()
        }
    }

    private fun resolveSettingsTimestamp(
        meta: SharedPreferences,
        hashKey: String,
        tsKey: String,
        map: Map<String, Any?>,
        nowMs: Long
    ): Long {
        if (map.isEmpty()) return meta.getLong(tsKey, 0L)
        val currentHash = sha256Hex(SyncPayloadCodec.toJsonString(map))
        val prevHash = meta.getString(hashKey, null)
        val prevTs = meta.getLong(tsKey, 0L)
        val resolved = computeSettingsTimestamp(prevHash, prevTs, currentHash, nowMs)
        if (prevHash != currentHash || prevTs != resolved) {
            meta.edit().putString(hashKey, currentHash).putLong(tsKey, resolved).apply()
        }
        return resolved
    }

    private fun persistSyncOutcome(
        appCtx: Context,
        meta: SharedPreferences,
        creds: SyncCredentialStore,
        result: SyncRunResult,
        knownDevices: List<SyncManifestDevice>?
    ) {
        val summary = formatRunSummary(result)
        val editor = meta.edit()
            .putBoolean(KEY_LAST_RESULT_OK, result.success)
            .putString(KEY_LAST_RESULT_SUMMARY, summary)
        if (result.success && result.syncedAtMs > 0L) {
            editor.putLong(KEY_LAST_SYNCED_AT, result.syncedAtMs)
        }
        if (knownDevices != null) {
            editor.putString(KEY_KNOWN_DEVICES, encodeKnownDevicesJson(knownDevices))
        }
        editor.apply()
        _uiState.value = readUiStateFromPrefs(
            appCtx, meta, creds,
            status = CloudSyncStatus.IDLE,
            rollbackSnapshots = SyncRollbackStore.listSnapshots(rollbackDir(appCtx))
        )
    }

    private fun readUiStateFromPrefs(
        appCtx: Context,
        meta: SharedPreferences,
        creds: SyncCredentialStore,
        status: CloudSyncStatus,
        rollbackSnapshots: List<SyncRollbackEntry> = _uiState.value.rollbackSnapshots
    ): CloudSyncUiState {
        val (deviceId, deviceName) = ensureDeviceIdentity(meta)
        val formFactor = detectFormFactor(appCtx.resources.configuration.smallestScreenWidthDp)
        val preset = WebDavPreset.fromId(meta.getString(KEY_PRESET, WebDavPreset.JIANGUOYUN.id))
        val baseUrl = meta.getString(KEY_BASE_URL, preset.defaultBaseUrl).orEmpty()
        val remoteDir = meta.getString(KEY_REMOTE_DIR, CloudSyncUiState.DEFAULT_REMOTE_DIR)
            .orEmpty().ifBlank { CloudSyncUiState.DEFAULT_REMOTE_DIR }
        val scope = SyncScopeSelection(
            includeCustomWords = meta.getBoolean(KEY_SCOPE_WORDS, true),
            includeSymbolsAndKaomoji = meta.getBoolean(KEY_SCOPE_SYMBOLS, true),
            includeLearningHabits = meta.getBoolean(KEY_SCOPE_LEARNING, true),
            includeGeneralSettings = meta.getBoolean(KEY_SCOPE_GENERAL, false),
            includeSameFormFactorLayout = meta.getBoolean(KEY_SCOPE_LAYOUT, false)
        )
        val hasLastResult = meta.contains(KEY_LAST_RESULT_OK)
        return CloudSyncUiState(
            initialized = true,
            enabled = meta.getBoolean(KEY_ENABLED, false),
            preset = preset,
            baseUrl = baseUrl,
            remoteDir = remoteDir,
            username = meta.getString(KEY_USERNAME, "").orEmpty(),
            hasSavedPassword = creds.hasWebDavPassword(),
            hasSavedPassphrase = creds.hasSyncPassphrase(),
            deviceId = deviceId,
            deviceName = deviceName,
            formFactor = formFactor,
            scope = scope,
            autoSyncEnabled = meta.getBoolean(KEY_AUTO_SYNC, false),
            autoSyncWifiOnly = meta.getBoolean(KEY_AUTO_WIFI_ONLY, true),
            status = status,
            lastSyncedAtMs = meta.getLong(KEY_LAST_SYNCED_AT, 0L),
            lastResultSuccess = if (hasLastResult) meta.getBoolean(KEY_LAST_RESULT_OK, false) else null,
            lastResultSummary = meta.getString(KEY_LAST_RESULT_SUMMARY, "").orEmpty(),
            knownDevices = decodeKnownDevicesJson(meta.getString(KEY_KNOWN_DEVICES, null)),
            rollbackSnapshots = rollbackSnapshots
        )
    }

    private fun ensureDeviceIdentity(meta: SharedPreferences): Pair<String, String> {
        var id = meta.getString(KEY_DEVICE_ID, "").orEmpty().trim()
        var name = meta.getString(KEY_DEVICE_NAME, "").orEmpty().trim()
        val editor = meta.edit()
        var changed = false
        if (id.isEmpty()) {
            id = UUID.randomUUID().toString().replace("-", "").take(12)
            editor.putString(KEY_DEVICE_ID, id)
            changed = true
        }
        if (name.isEmpty()) {
            name = Build.MODEL?.trim().orEmpty().ifEmpty { "Android 设备" }
            editor.putString(KEY_DEVICE_NAME, name)
            changed = true
        }
        if (changed) editor.apply()
        return id to name
    }

    private fun metaPrefs(context: Context): SharedPreferences =
        customMetaPrefs ?: context.applicationContext.getSharedPreferences(PREFS_META_NAME, Context.MODE_PRIVATE)

    private fun rollbackDir(context: Context): File =
        customRollbackDir ?: File(context.applicationContext.filesDir, SyncRollbackStore.ROLLBACK_DIR_NAME)

    private fun isWifiValidated(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun sha256Hex(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) sb.append(String.format("%02x", b.toInt() and 0xFF))
        return sb.toString()
    }

    // ---- Pure-Kotlin Testable Helpers (JVM Unit Tests) ----

    internal fun computeSettingsTimestamp(
        prevHash: String?,
        prevTs: Long,
        currentHash: String,
        nowMs: Long
    ): Long = when {
        prevHash == null && prevTs == 0L -> 1L
        prevHash == null -> prevTs
        prevHash == currentHash -> if (prevTs > 0L) prevTs else 1L
        else -> nowMs
    }

    internal fun detectFormFactor(smallestScreenWidthDp: Int): SyncDeviceFormFactor =
        if (smallestScreenWidthDp >= TABLET_MIN_SW_DP) SyncDeviceFormFactor.TABLET else SyncDeviceFormFactor.PHONE

    internal fun shouldTriggerAutoSync(
        enabled: Boolean,
        autoSyncEnabled: Boolean,
        autoSyncWifiOnly: Boolean,
        isWifiValidated: Boolean,
        hasRequiredCredentials: Boolean,
        lastSyncedAtMs: Long,
        lastAttemptAtMs: Long,
        nowMs: Long,
        intervalMs: Long = AUTO_SYNC_INTERVAL_MS,
        failureBackoffMs: Long = AUTO_SYNC_FAILURE_BACKOFF_MS
    ): Boolean {
        if (!enabled || !autoSyncEnabled || !hasRequiredCredentials) return false
        if (autoSyncWifiOnly && !isWifiValidated) return false
        if (lastSyncedAtMs > 0L && (nowMs - lastSyncedAtMs) < intervalMs) return false
        if (lastAttemptAtMs > 0L && (nowMs - lastAttemptAtMs) < failureBackoffMs) return false
        return true
    }

    internal fun recordTombstoneAndPrune(
        existing: Map<String, Long>,
        key: String,
        nowMs: Long,
        ttlMs: Long = SyncConfig.DEFAULT_TOMBSTONE_TTL_MS
    ): Map<String, Long> {
        val cleanKey = key.trim()
        val combined = LinkedHashMap<String, Long>(existing.size + 1)
        combined.putAll(existing)
        if (cleanKey.isNotEmpty() && nowMs > 0L) {
            val prev = combined[cleanKey] ?: 0L
            combined[cleanKey] = maxOf(prev, nowMs)
        }
        return SyncMergeEngine.pruneExpiredTombstones(combined, nowMs, ttlMs)
    }

    internal fun encodeTombstonesJson(tombstones: Map<String, Long>): String =
        SyncPayloadCodec.toJsonString(tombstones)

    internal fun decodeTombstonesJson(raw: String?): Map<String, Long> {
        if (raw.isNullOrBlank()) return emptyMap()
        val obj = SimpleJson.parseObject(raw) ?: return emptyMap()
        val out = LinkedHashMap<String, Long>(obj.size)
        for ((k, v) in obj) {
            val clean = k.trim()
            val ts = (v as? Number)?.toLong() ?: continue
            if (clean.isNotEmpty() && ts > 0L) {
                out[clean] = ts
            }
        }
        return out
    }

    internal fun encodeKnownDevicesJson(devices: List<SyncManifestDevice>): String {
        val list = devices.map { d ->
            linkedMapOf<String, Any?>(
                "deviceId" to d.deviceId,
                "deviceName" to d.deviceName,
                "formFactor" to d.formFactor.id,
                "lastSyncedAt" to d.lastSyncedAt
            )
        }
        return SyncPayloadCodec.toJsonString(list)
    }

    @Suppress("UNCHECKED_CAST")
    internal fun decodeKnownDevicesJson(raw: String?): List<SyncManifestDevice> {
        if (raw.isNullOrBlank()) return emptyList()
        val arr = SimpleJson.parseArray(raw) ?: return emptyList()
        val out = ArrayList<SyncManifestDevice>(arr.size)
        for (el in arr) {
            val m = el as? Map<String, Any?> ?: continue
            val id = (m["deviceId"] as? String).orEmpty().trim()
            val ff = SyncDeviceFormFactor.fromId(m["formFactor"] as? String) ?: continue
            if (id.isEmpty()) continue
            val name = (m["deviceName"] as? String).orEmpty().trim().ifEmpty { id }
            val ts = ((m["lastSyncedAt"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
            out.add(SyncManifestDevice(id, name, ff, ts))
        }
        return out
    }

    internal fun formatRunSummary(result: SyncRunResult): String {
        if (!result.success) {
            return result.errorMessage ?: "同步失败，请稍后重试"
        }
        val parts = ArrayList<String>()
        if (result.wordsAdded > 0) parts.add("新增词 ${result.wordsAdded}")
        if (result.wordsUpdated > 0) parts.add("更新词 ${result.wordsUpdated}")
        if (result.wordsDeleted > 0) parts.add("删除词 ${result.wordsDeleted}")
        if (result.learnedWordsMerged > 0) parts.add("学习词 ${result.learnedWordsMerged}")
        if (result.symbolsAdded + result.symbolsUpdated > 0) {
            parts.add("符号 ${result.symbolsAdded + result.symbolsUpdated}")
        }
        if (result.symbolsDeleted > 0) parts.add("移除符号 ${result.symbolsDeleted}")
        if (result.generalSettingsApplied) parts.add("已应用通用设置")
        if (result.layoutApplied) parts.add("已应用同形态布局")
        val delta = if (parts.isEmpty()) "双端数据已最新" else parts.joinToString(" · ")
        val warn = if (result.skippedCorruptFiles.isNotEmpty()) {
            "（跳过 ${result.skippedCorruptFiles.size} 个异常文件）"
        } else ""
        return "同步成功（发现 ${result.discoveredDevices} 台设备）：$delta$warn"
    }

    companion object {
        const val PREFS_META_NAME = "chisakey_sync_meta"
        const val AUTO_SYNC_INTERVAL_MS: Long = 6L * 60L * 60L * 1000L // 6 hours
        const val AUTO_SYNC_FAILURE_BACKOFF_MS: Long = 30L * 60L * 1000L // 30 minutes
        private const val TABLET_MIN_SW_DP = 600

        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_PRESET = "preset"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_REMOTE_DIR = "remote_dir"
        private const val KEY_USERNAME = "username"
        private const val KEY_SCOPE_WORDS = "scope_custom_words"
        private const val KEY_SCOPE_SYMBOLS = "scope_symbols"
        private const val KEY_SCOPE_LEARNING = "scope_learning"
        private const val KEY_SCOPE_GENERAL = "scope_general_settings"
        private const val KEY_SCOPE_LAYOUT = "scope_layout"
        private const val KEY_AUTO_SYNC = "auto_sync_enabled"
        private const val KEY_AUTO_WIFI_ONLY = "auto_sync_wifi_only"
        private const val KEY_LAST_SYNCED_AT = "last_synced_at_ms"
        private const val KEY_LAST_RESULT_OK = "last_result_ok"
        private const val KEY_LAST_RESULT_SUMMARY = "last_result_summary"
        private const val KEY_KNOWN_DEVICES = "known_devices_json"
        private const val KEY_DELETED_WORDS = "deleted_words_json"
        private const val KEY_DELETED_SYMBOLS = "deleted_symbols_json"
        private const val KEY_GENERAL_HASH = "general_settings_hash"
        private const val KEY_GENERAL_UPDATED_AT = "general_settings_updated_at"
        private const val KEY_LAYOUT_HASH = "layout_settings_hash"
        private const val KEY_LAYOUT_UPDATED_AT = "layout_settings_updated_at"
    }
}
