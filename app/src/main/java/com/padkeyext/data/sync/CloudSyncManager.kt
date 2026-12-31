package com.padkeyext.data.sync

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.db.UserBigramEntity
import com.padkeyext.data.db.UserWordEntity
import com.padkeyext.data.english.EnglishEngine
import com.padkeyext.data.pinyin.PinyinBigramIndex
import com.padkeyext.data.pinyin.PinyinEngine
import com.padkeyext.data.pinyin.PinyinLexiconEpoch
import com.padkeyext.data.prefs.AppPrefs
import com.padkeyext.data.prefs.BackupExportSelection
import com.padkeyext.data.prefs.LearnedWordRecord
import com.padkeyext.data.prefs.SimpleJson
import com.padkeyext.data.prefs.SymbolUsageRecord
import com.padkeyext.data.prefs.UserBigramRecord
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
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

enum class SyncSymbolCategory {
    KAOMOJI,
    EMOJI,
    SYMBOL,
    VGROUP
}

enum class CloudSyncStatus {
    IDLE,
    TESTING,
    SYNCING
}

data class CloudSyncUiState(
    val initialized: Boolean = false,
    val enabled: Boolean = false,
    val preset: WebDavPreset = WebDavPreset.JIANGUOYUN,
    val baseUrl: String = WebDavPreset.JIANGUOYUN.defaultBaseUrl,
    val remoteDir: String = DEFAULT_REMOTE_DIR,
    val username: String = "",
    val hasSavedPassword: Boolean = false,
    val hasSavedPassphrase: Boolean = false,
    val deviceId: String = "",
    val deviceName: String = "",
    val formFactor: SyncDeviceFormFactor = SyncDeviceFormFactor.PHONE,
    val scope: SyncScopeSelection = SyncScopeSelection(),
    val autoSyncEnabled: Boolean = false,
    val autoSyncWifiOnly: Boolean = true,
    val status: CloudSyncStatus = CloudSyncStatus.IDLE,
    val lastSyncedAtMs: Long = 0L,
    val lastResultSuccess: Boolean? = null,
    val lastResultSummary: String = "",
    val knownDevices: List<SyncManifestDevice> = emptyList()
) {
    companion object {
        const val DEFAULT_REMOTE_DIR = "ChisaKeySync"
    }
}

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
object CloudSyncManager {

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
        val state = readUiStateFromPrefs(appCtx, meta, creds, status = _uiState.value.status)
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
        nowMs: Long = System.currentTimeMillis()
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
        nowMs: Long = System.currentTimeMillis()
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
            val transport = WebDavSyncTransport(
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
            val nowMs = System.currentTimeMillis()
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

            val transport = WebDavSyncTransport(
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
                        scope = cur.scope,
                        prevGeneralUpdatedAt = baselineGeneralUpdatedAt,
                        prevLayoutUpdatedAt = baselineLayoutUpdatedAt
                    )
                },
                config = syncConfig,
                nowMs = nowMs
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
                _uiState.value = readUiStateFromPrefs(appCtx, meta, creds, status = CloudSyncStatus.IDLE)
            }
            syncMutex.unlock()
        }
    }

    /**
     * Low-overhead background check invoked from [MainActivity] launch and IME `onFinishInputView`.
     * Never blocks the caller thread or typing hot path.
     */
    fun triggerAutoSyncIfDue(
        context: Context,
        database: AppDatabase,
        nowMs: Long = System.currentTimeMillis()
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
        AppPrefs.init(appCtx)
        CustomLexiconStore.init(appCtx)

        val allWords = database.userWordDao().getAllWords()
        val fallbackWordTs = meta.getLong(KEY_LAST_SYNCED_AT, 0L).takeIf { it > 0L } ?: 1L
        val customWords = allWords.filter { it.isCustom }.map { e ->
            SyncCustomWord(e.code, e.word, e.weight, e.lastUsedAt.takeIf { it > 0L } ?: fallbackWordTs)
        }
        val learnedWords = allWords.filter { !it.isCustom }.map { e ->
            LearnedWordRecord(e.code, e.word, e.weight, e.useCount, e.lastUsedAt)
        }
        val userBigrams = database.userBigramDao().getRecentBigrams().map {
            UserBigramRecord(it.prevWord, it.nextWord, it.useCount, it.lastUsedAt)
        }
        val symbolUsage = database.symbolUsageDao().getAllUsage().map {
            SymbolUsageRecord(it.symbol, it.useCount, it.lastUsedAt)
        }

        val symFallbackTs = fallbackWordTs
        val customKaomojis = CustomLexiconStore.customKaomojis.value.map { SyncCustomSymbol.fromRecord(it, symFallbackTs) }
        val customEmojis = CustomLexiconStore.customEmojis.value.map { SyncCustomSymbol.fromRecord(it, symFallbackTs) }
        val customSymbols = CustomLexiconStore.customSymbols.value.map { SyncCustomSymbol.fromRecord(it, symFallbackTs) }
        val customVGroups = CustomLexiconStore.customVGroups.value.map { SyncCustomVGroup.fromRecord(it, symFallbackTs) }

        val settings = AppPrefs.settings.value
        val generalMap = exportSanitizedGeneralSettings(settings)
        val layoutMap = exportSanitizedLayoutSettings(settings)

        val generalUpdatedAt = resolveSettingsTimestamp(meta, KEY_GENERAL_HASH, KEY_GENERAL_UPDATED_AT, generalMap, nowMs)
        val layoutUpdatedAt = resolveSettingsTimestamp(meta, KEY_LAYOUT_HASH, KEY_LAYOUT_UPDATED_AT, layoutMap, nowMs)
        val (deletedWords, deletedSymbols) = synchronized(tombstoneLock) {
            SyncMergeEngine.pruneExpiredTombstones(decodeTombstonesJson(meta.getString(KEY_DELETED_WORDS, null)), nowMs) to
                SyncMergeEngine.pruneExpiredTombstones(decodeTombstonesJson(meta.getString(KEY_DELETED_SYMBOLS, null)), nowMs)
        }

        return SyncLocalState(
            customWords = customWords,
            learnedWords = learnedWords,
            userBigrams = userBigrams,
            symbolUsage = symbolUsage,
            customNextWordRules = settings.customNextWordRules,
            customPersonNames = settings.customPersonNames,
            customKaomojis = customKaomojis,
            hiddenKaomojis = CustomLexiconStore.hiddenKaomojis.value,
            customEmojis = customEmojis,
            hiddenEmojis = CustomLexiconStore.hiddenEmojis.value,
            customSymbols = customSymbols,
            hiddenSymbols = CustomLexiconStore.hiddenSymbols.value,
            customVGroups = customVGroups,
            generalSettings = generalMap,
            generalSettingsUpdatedAt = generalUpdatedAt,
            layoutSettings = layoutMap,
            layoutSettingsUpdatedAt = layoutUpdatedAt,
            deletedWords = deletedWords,
            deletedSymbols = deletedSymbols
        )
    }

    private suspend fun applyMergedSyncState(
        appCtx: Context,
        database: AppDatabase,
        meta: SharedPreferences,
        merged: SyncLocalState,
        scope: SyncScopeSelection,
        prevGeneralUpdatedAt: Long,
        prevLayoutUpdatedAt: Long
    ) {
        AppPrefs.init(appCtx)
        CustomLexiconStore.init(appCtx)
        val wordDao = database.userWordDao()

        if (scope.includeCustomWords) {
            val existingCustom = wordDao.getAllWords().filter { it.isCustom }
            val existingByKey = existingCustom.associateBy { SyncKeys.wordKey(it.code, it.word) }
            val mergedKeys = merged.customWords.map { it.key() }.toHashSet()
            for ((k, old) in existingByKey) {
                if (k !in mergedKeys) {
                    wordDao.deleteById(old.id)
                }
            }
            if (merged.customWords.isNotEmpty()) {
                val upserts = merged.customWords.map { w ->
                    val prev = existingByKey[w.key()]
                    UserWordEntity(
                        id = prev?.id ?: 0L,
                        code = w.code,
                        word = w.word,
                        weight = w.weight,
                        useCount = prev?.useCount ?: 0,
                        lastUsedAt = maxOf(prev?.lastUsedAt ?: 0L, w.updatedAt),
                        isCustom = true
                    )
                }
                wordDao.upsertAll(upserts)
            }
        }

        if (scope.includeLearningHabits) {
            val existingLearned = wordDao.getAllWords().filter { !it.isCustom }
            val existingByKey = existingLearned.associateBy { SyncKeys.wordKey(it.code, it.word) }
            val mergedKeys = merged.learnedWords.map { SyncKeys.wordKey(it.code, it.word) }.toHashSet()
            for ((k, old) in existingByKey) {
                if (k !in mergedKeys) {
                    wordDao.deleteById(old.id)
                }
            }
            for (lw in merged.learnedWords) {
                val existing = wordDao.findExact(lw.code, lw.word)
                if (existing != null && existing.isCustom) continue
                wordDao.upsert(UserWordEntity(existing?.id ?: 0L, lw.code, lw.word, lw.weight, lw.useCount, lw.lastUsedAt, isCustom = false))
            }
            val bigramDao = database.userBigramDao()
            for (b in merged.userBigrams) {
                val existing = bigramDao.findExact(b.prevWord, b.nextWord)
                bigramDao.upsert(UserBigramEntity(existing?.id ?: 0L, b.prevWord, b.nextWord, b.useCount, b.lastUsedAt))
            }
            if (merged.userBigrams.isNotEmpty()) bigramDao.trimToLimit()
            val symDao = database.symbolUsageDao()
            for (u in merged.symbolUsage) {
                symDao.upsert(SymbolUsageEntity(u.symbol, u.useCount, u.lastUsedAt))
            }
            merged.customNextWordRules.forEach { (trigger, cands) -> AppPrefs.upsertCustomNextWordRule(trigger, cands) }
            merged.customPersonNames.forEach { AppPrefs.addCustomPersonName(it) }
        }

        if (scope.includeSymbolsAndKaomoji) {
            CustomLexiconStore.restoreAll(
                customKaomojis = merged.customKaomojis.map { it.toCustomSymbolRecord() },
                hiddenKaomojis = merged.hiddenKaomojis,
                customSymbols = merged.customSymbols.map { it.toCustomSymbolRecord() },
                hiddenSymbols = merged.hiddenSymbols,
                customEmojis = merged.customEmojis.map { it.toCustomSymbolRecord() },
                hiddenEmojis = merged.hiddenEmojis
            )
            val targetPrefixes = merged.customVGroups.map { it.prefix }.toHashSet()
            for (oldGroup in CustomLexiconStore.customVGroups.value) {
                if (oldGroup.prefix !in targetPrefixes) {
                    CustomLexiconStore.deleteVGroup(oldGroup.prefix)
                }
            }
            if (merged.customVGroups.isNotEmpty()) {
                CustomLexiconStore.restoreCustomVGroups(merged.customVGroups.map { it.toCustomVGroupRecord() })
            }
        }

        if (scope.includeGeneralSettings && merged.generalSettingsUpdatedAt > prevGeneralUpdatedAt && merged.generalSettings.isNotEmpty()) {
            applySanitizedSettingsMap(merged.generalSettings)
            meta.edit()
                .putString(KEY_GENERAL_HASH, sha256Hex(SyncPayloadCodec.toJsonString(merged.generalSettings)))
                .putLong(KEY_GENERAL_UPDATED_AT, merged.generalSettingsUpdatedAt)
                .apply()
        }

        if (scope.includeSameFormFactorLayout && merged.layoutSettingsUpdatedAt > prevLayoutUpdatedAt && merged.layoutSettings.isNotEmpty()) {
            applySanitizedSettingsMap(merged.layoutSettings)
            meta.edit()
                .putString(KEY_LAYOUT_HASH, sha256Hex(SyncPayloadCodec.toJsonString(merged.layoutSettings)))
                .putLong(KEY_LAYOUT_UPDATED_AT, merged.layoutSettingsUpdatedAt)
                .apply()
        }

        synchronized(tombstoneLock) {
            meta.edit()
                .putString(KEY_DELETED_WORDS, encodeTombstonesJson(merged.deletedWords))
                .putString(KEY_DELETED_SYMBOLS, encodeTombstonesJson(merged.deletedSymbols))
                .apply()
        }

        // Immediately refresh in-memory lexicon & bigram caches so synced words work without restarting IME.
        val refreshedWords = wordDao.getAllWords()
        PinyinEngine.updateUserWords(refreshedWords)
        EnglishEngine.updateUserWords(refreshedWords)
        PinyinBigramIndex.loadUserBigrams(database.userBigramDao().getRecentBigrams())
        PinyinLexiconEpoch.bump()
    }

    private fun exportSanitizedGeneralSettings(settings: com.padkeyext.data.prefs.PadKeySettings): Map<String, Any?> {
        val sel = BackupExportSelection(
            includeAppearance = true, includeSoftLayout = false, includeShortcuts = true,
            includeInputPrefs = true, includeHardwarePrefs = false, includeCustomWords = false,
            includeKaomojiAndSymbols = true, includeLearningHabits = false
        )
        return SyncSettingsSanitizer.sanitizeGeneralSettings(SimpleJson.parseObject(AppPrefs.exportSettingsJson(settings, sel).toString()).orEmpty())
    }

    private fun exportSanitizedLayoutSettings(settings: com.padkeyext.data.prefs.PadKeySettings): Map<String, Any?> {
        val sel = BackupExportSelection(
            includeAppearance = false, includeSoftLayout = true, includeShortcuts = false,
            includeInputPrefs = false, includeHardwarePrefs = true, includeCustomWords = false,
            includeKaomojiAndSymbols = false, includeLearningHabits = false
        )
        return SyncSettingsSanitizer.sanitizeLayoutSettings(SimpleJson.parseObject(AppPrefs.exportSettingsJson(settings, sel).toString()).orEmpty())
    }

    private fun applySanitizedSettingsMap(settingsMap: Map<String, Any?>) {
        val prevTouchOffsets = AppPrefs.settings.value.keyTouchOffsetJson
        val jsonObj = JSONObject(SyncPayloadCodec.toJsonString(settingsMap))
        AppPrefs.importSettingsJson(jsonObj)
        // Double guardrail: keyTouchOffsetJson is strictly device-specific and never overwritten by cloud sync.
        if (AppPrefs.settings.value.keyTouchOffsetJson != prevTouchOffsets) {
            AppPrefs.setKeyTouchOffsetJsonSilent(prevTouchOffsets)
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
        return if (prevHash == currentHash && prevTs > 0L) {
            prevTs
        } else {
            meta.edit().putString(hashKey, currentHash).putLong(tsKey, nowMs).apply()
            nowMs
        }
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
        _uiState.value = readUiStateFromPrefs(appCtx, meta, creds, status = CloudSyncStatus.IDLE)
    }

    private fun readUiStateFromPrefs(
        appCtx: Context,
        meta: SharedPreferences,
        creds: SyncCredentialStore,
        status: CloudSyncStatus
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
            knownDevices = decodeKnownDevicesJson(meta.getString(KEY_KNOWN_DEVICES, null))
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
        context.applicationContext.getSharedPreferences(PREFS_META_NAME, Context.MODE_PRIVATE)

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
}
