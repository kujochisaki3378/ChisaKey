package com.padkeyext.data.sync

import com.padkeyext.data.prefs.LearnedWordRecord
import com.padkeyext.data.prefs.SymbolUsageRecord
import com.padkeyext.data.prefs.UserBigramRecord
import com.padkeyext.data.symbol.CustomSymbolRecord
import com.padkeyext.data.symbol.CustomVGroupItem
import com.padkeyext.data.symbol.CustomVGroupRecord

/**
 * Physical form factor of a synced device.
 * Used to strictly isolate soft/hardware keyboard layouts between phones and tablets.
 */
enum class SyncDeviceFormFactor(val id: String) {
    PHONE("phone"),
    TABLET("tablet");

    companion object {
        fun fromId(raw: String?): SyncDeviceFormFactor? {
            return when (raw?.trim()?.lowercase()) {
                PHONE.id -> PHONE
                TABLET.id -> TABLET
                else -> null
            }
        }
    }
}

/**
 * Granular module switches for cloud sync.
 * Clipboard history and learned touch-offset heatmaps (`keyTouchOffsetJson`) are NEVER synced.
 */
data class SyncScopeSelection(
    val includeCustomWords: Boolean = true,
    val includeSymbolsAndKaomoji: Boolean = true,
    val includeLearningHabits: Boolean = true,
    val includeGeneralSettings: Boolean = false,
    val includeSameFormFactorLayout: Boolean = false
) {
    val hasAnySharedScope: Boolean
        get() = includeCustomWords ||
            includeSymbolsAndKaomoji ||
            includeLearningHabits ||
            includeGeneralSettings
}

/**
 * Metadata of a remote file listed by a [SyncTransport].
 */
data class SyncRemoteFile(
    val path: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val etag: String? = null
)

/**
 * Transport abstraction for BYOS cloud backends (WebDAV, SAF sync folder, S3, GitHub Gist, etc.).
 * All paths are relative to the sync root directory using forward slashes (`/`).
 */
interface SyncTransport {
    suspend fun testConnection(): Result<Unit>
    suspend fun ensureDirectory(relativeDir: String): Result<Unit>
    suspend fun listFiles(relativeDir: String): Result<List<SyncRemoteFile>>

    /**
     * Reads the file at [relativePath]. Must return `Result.success(null)` when the file does not exist (404).
     */
    suspend fun getFile(relativePath: String): Result<ByteArray?>

    suspend fun putFile(relativePath: String, bytes: ByteArray): Result<Unit>
}

/**
 * Canonical relative paths within a ChisaKey sync root.
 * Each device only writes its own `shared/dev-<safeDeviceId>.cksy` snapshot while reading
 * all peer snapshots for deterministic merge, eliminating cloud conflict copies.
 */
object SyncPaths {
    const val MANIFEST_PATH = "manifest.json"
    const val SHARED_DIR = "shared"
    const val LAYOUT_DIR = "layout"
    const val SHARED_FILE_PREFIX = "dev-"
    const val SNAPSHOT_EXTENSION = ".cksy"

    fun sanitizeDeviceId(rawDeviceId: String): String {
        val cleaned = buildString {
            for (ch in rawDeviceId.trim().lowercase()) {
                when {
                    ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '_' -> append(ch)
                    ch == ' ' || ch == '.' -> append('-')
                }
            }
        }.trim('-', '_').take(48)
        return cleaned.ifEmpty { "device" }
    }

    fun normalizeRelativePath(rawPath: String): String =
        rawPath.replace('\\', '/').trim().trimStart('/')

    fun sharedSnapshotPath(deviceId: String): String =
        "$SHARED_DIR/$SHARED_FILE_PREFIX${sanitizeDeviceId(deviceId)}$SNAPSHOT_EXTENSION"

    fun layoutSnapshotPath(formFactor: SyncDeviceFormFactor): String =
        "$LAYOUT_DIR/${formFactor.id}$SNAPSHOT_EXTENSION"

    fun isSharedSnapshotPath(rawPath: String): Boolean {
        val norm = normalizeRelativePath(rawPath)
        val fileName = norm.substringAfterLast('/')
        if (!fileName.startsWith(SHARED_FILE_PREFIX) || !fileName.endsWith(SNAPSHOT_EXTENSION)) {
            return false
        }
        val parent = norm.substringBeforeLast('/', missingDelimiterValue = "")
        return parent.isEmpty() || parent == SHARED_DIR
    }

    fun extractSafeDeviceIdFromSharedPath(rawPath: String): String? {
        if (!isSharedSnapshotPath(rawPath)) return null
        val fileName = normalizeRelativePath(rawPath).substringAfterLast('/')
        return fileName
            .removePrefix(SHARED_FILE_PREFIX)
            .removeSuffix(SNAPSHOT_EXTENSION)
            .takeIf { it.isNotEmpty() }
    }
}

/**
 * Deterministic canonical keys for CRDT-lite merging and tombstone matching.
 */
object SyncKeys {
    const val PREFIX_KAOMOJI = "kaomoji:"
    const val PREFIX_EMOJI = "emoji:"
    const val PREFIX_SYMBOL = "symbol:"
    const val PREFIX_VGROUP = "vgroup:"

    fun normalizeWordCode(code: String): String = code.trim().lowercase()

    fun wordKey(code: String, word: String): String =
        "${normalizeWordCode(code)}|${word.trim()}"

    fun normalizeSymbolContent(symbol: String): String =
        if ('\n' in symbol) symbol.trimEnd() else symbol.trim()

    fun kaomojiKey(symbol: String): String = "$PREFIX_KAOMOJI${normalizeSymbolContent(symbol)}"
    fun emojiKey(symbol: String): String = "$PREFIX_EMOJI${symbol.trim()}"
    fun symbolKey(symbol: String): String = "$PREFIX_SYMBOL${symbol.trim()}"
    fun vGroupKey(prefix: String): String = "$PREFIX_VGROUP${prefix.trim().lowercase()}"

    fun bigramKey(prevWord: String, nextWord: String): String = "${prevWord.trim()}|${nextWord.trim()}"
}

data class SyncManifestDevice(
    val deviceId: String,
    val deviceName: String,
    val formFactor: SyncDeviceFormFactor,
    val lastSyncedAt: Long
)

data class SyncManifest(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val updatedAt: Long = 0L,
    val devices: List<SyncManifestDevice> = emptyList()
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

data class SyncCustomWord(
    val code: String,
    val word: String,
    val weight: Int = 80_000,
    val updatedAt: Long = 0L
) {
    fun key(): String = SyncKeys.wordKey(code, word)
}

data class SyncCustomSymbol(
    val symbol: String,
    val name: String,
    val triggers: List<String>,
    val subGroup: String = "",
    val updatedAt: Long = 0L
) {
    fun toCustomSymbolRecord(): CustomSymbolRecord = CustomSymbolRecord(
        symbol = symbol,
        name = name,
        triggers = triggers,
        subGroup = subGroup
    )

    companion object {
        fun fromRecord(record: CustomSymbolRecord, updatedAt: Long = 0L): SyncCustomSymbol =
            SyncCustomSymbol(
                symbol = record.symbol,
                name = record.name,
                triggers = record.triggers,
                subGroup = record.subGroup,
                updatedAt = updatedAt
            )
    }
}

data class SyncCustomVGroup(
    val prefix: String,
    val title: String,
    val items: List<CustomVGroupItem> = emptyList(),
    val allowDirectSuggest: Boolean = true,
    val updatedAt: Long = 0L
) {
    fun toCustomVGroupRecord(): CustomVGroupRecord = CustomVGroupRecord(
        prefix = prefix,
        title = title,
        items = items,
        allowDirectSuggest = allowDirectSuggest
    )

    companion object {
        fun fromRecord(record: CustomVGroupRecord, updatedAt: Long = 0L): SyncCustomVGroup =
            SyncCustomVGroup(
                prefix = record.prefix,
                title = record.title,
                items = record.items,
                allowDirectSuggest = record.allowDirectSuggest,
                updatedAt = updatedAt
            )
    }
}

/**
 * Optional LWW state entry for built-in hidden symbols (keyed by [SyncKeys.kaomojiKey],
 * [SyncKeys.emojiKey], or [SyncKeys.symbolKey]).
 */
data class SyncHiddenState(
    val hidden: Boolean,
    val updatedAt: Long
)

data class SyncSharedSnapshot(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val deviceId: String,
    val deviceName: String,
    val formFactor: SyncDeviceFormFactor,
    val updatedAt: Long,
    val customWords: List<SyncCustomWord> = emptyList(),
    val learnedWords: List<LearnedWordRecord> = emptyList(),
    val userBigrams: List<UserBigramRecord> = emptyList(),
    val symbolUsage: List<SymbolUsageRecord> = emptyList(),
    val customNextWordRules: Map<String, List<String>> = emptyMap(),
    val customPersonNames: List<String> = emptyList(),
    val customKaomojis: List<SyncCustomSymbol> = emptyList(),
    val hiddenKaomojis: Set<String> = emptySet(),
    val customEmojis: List<SyncCustomSymbol> = emptyList(),
    val hiddenEmojis: Set<String> = emptySet(),
    val customSymbols: List<SyncCustomSymbol> = emptyList(),
    val hiddenSymbols: Set<String> = emptySet(),
    val customVGroups: List<SyncCustomVGroup> = emptyList(),
    val hiddenSymbolLww: Map<String, SyncHiddenState> = emptyMap(),
    val generalSettings: Map<String, Any?> = emptyMap(),
    val generalSettingsUpdatedAt: Long = 0L,
    val deletedWords: Map<String, Long> = emptyMap(),
    val deletedSymbols: Map<String, Long> = emptyMap()
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

data class SyncLayoutSnapshot(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val deviceId: String,
    val deviceName: String,
    val formFactor: SyncDeviceFormFactor,
    val updatedAt: Long,
    val layoutSettings: Map<String, Any?> = emptyMap()
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

/**
 * Full local syncable state provided by the host layer and returned after deterministic merge.
 */
data class SyncLocalState(
    val customWords: List<SyncCustomWord> = emptyList(),
    val learnedWords: List<LearnedWordRecord> = emptyList(),
    val userBigrams: List<UserBigramRecord> = emptyList(),
    val symbolUsage: List<SymbolUsageRecord> = emptyList(),
    val customNextWordRules: Map<String, List<String>> = emptyMap(),
    val customPersonNames: List<String> = emptyList(),
    val customKaomojis: List<SyncCustomSymbol> = emptyList(),
    val hiddenKaomojis: Set<String> = emptySet(),
    val customEmojis: List<SyncCustomSymbol> = emptyList(),
    val hiddenEmojis: Set<String> = emptySet(),
    val customSymbols: List<SyncCustomSymbol> = emptyList(),
    val hiddenSymbols: Set<String> = emptySet(),
    val customVGroups: List<SyncCustomVGroup> = emptyList(),
    val hiddenSymbolLww: Map<String, SyncHiddenState> = emptyMap(),
    val generalSettings: Map<String, Any?> = emptyMap(),
    val generalSettingsUpdatedAt: Long = 0L,
    val layoutSettings: Map<String, Any?> = emptyMap(),
    val layoutSettingsUpdatedAt: Long = 0L,
    val deletedWords: Map<String, Long> = emptyMap(),
    val deletedSymbols: Map<String, Long> = emptyMap()
)

data class SyncConfig(
    val deviceId: String,
    val deviceName: String,
    val formFactor: SyncDeviceFormFactor,
    val scope: SyncScopeSelection = SyncScopeSelection(),
    val passphrase: String? = null,
    val tombstoneTtlMs: Long = DEFAULT_TOMBSTONE_TTL_MS
) {
    companion object {
        const val DEFAULT_TOMBSTONE_TTL_MS: Long = 90L * 24L * 60L * 60L * 1000L
    }
}

enum class SyncErrorCode {
    NONE,
    AUTH_OR_PASSPHRASE_REQUIRED,
    WRONG_PASSPHRASE,
    CORRUPT_PAYLOAD,
    UNSUPPORTED_VERSION,
    TRANSPORT_ERROR,
    INVALID_CONFIG
}

class SyncCodecException(
    val code: SyncErrorCode,
    override val message: String,
    cause: Throwable? = null
) : Exception(message, cause)

data class SyncRunResult(
    val success: Boolean,
    val discoveredDevices: Int = 0,
    val remoteSnapshotsMerged: Int = 0,
    val wordsAdded: Int = 0,
    val wordsUpdated: Int = 0,
    val wordsDeleted: Int = 0,
    val learnedWordsMerged: Int = 0,
    val bigramsMerged: Int = 0,
    val symbolsAdded: Int = 0,
    val symbolsUpdated: Int = 0,
    val symbolsDeleted: Int = 0,
    val generalSettingsApplied: Boolean = false,
    val layoutApplied: Boolean = false,
    val layoutUploaded: Boolean = false,
    val skippedCorruptFiles: List<String> = emptyList(),
    val durationMs: Long = 0L,
    val syncedAtMs: Long = 0L,
    val errorMessage: String? = null,
    val errorCode: SyncErrorCode = SyncErrorCode.NONE
)

/**
 * Privacy & isolation sanitizer for synced settings maps.
 * Guarantees clipboard payloads, touch-offset heatmaps, credentials, and ephemeral coordinates
 * are strictly stripped on both export and import.
 */
object SyncSettingsSanitizer {

    private val FORBIDDEN_EXACT_KEYS = setOf(
        "keytouchoffsetjson",
        "key_touch_offset_json",
        "clipboard",
        "clipboarditems",
        "clipboard_items",
        "cliphistory",
        "clip_history",
        "clips",
        "overlayposx",
        "overlayposy",
        "idlepillposx",
        "idlepillposy",
        "lasthotwordsynctime",
        "onboardingplaygroundcompleted"
    )

    private val FORBIDDEN_KEY_SUBSTRINGS = listOf(
        "touchoffset",
        "touch_offset",
        "clipboard_item",
        "clipboarditem",
        "passphrase",
        "password",
        "passwd",
        "secret",
        "token",
        "credential",
        "apikey",
        "api_key",
        "authorization",
        "authheader",
        "webdav",
        "syncurl",
        "syncuser"
    )

    private val LAYOUT_ONLY_KEYS = setOf(
        "landscapeSoftProfile",
        "portraitSoftProfile",
        "softFloatingWidthLevel",
        "softFloatingOpacityPercent",
        "softPortraitOneHandedMode",
        "softToolbarOrder",
        "softToolbarHidden",
        "softToolbarAlign",
        "enableShiftRightSwipeSelect",
        "enableSplitSpaceSelect",
        "splitSpaceSelectOnRight",
        "symbolTrackpadSameSideAsTabs",
        "symbolShowTrackpadOnPhone",
        "phoneClipboardPreviewExpanded",
        "softBottomChinRightAction",
        "softCapsLockMode",
        "cnShiftSingleTapCapsLock",
        "softLetterLongPressMode",
        "softLongPressDelayMs",
        "overlayWidthDp",
        "overlayHeightDp",
        "candidatePositionMode",
        "idlePillCompact",
        "idlePillDockedRight",
        "hwCandidateBarScalePercent",
        "hwSoftKeyboardPolicy",
        "forceSoftKeyboardIgnoreHw"
    )

    fun isForbiddenKey(key: String): Boolean {
        val lower = key.trim().lowercase()
        if (lower.isEmpty()) return true
        if (lower in FORBIDDEN_EXACT_KEYS) return true
        return FORBIDDEN_KEY_SUBSTRINGS.any { lower.contains(it) }
    }

    fun sanitizeGeneralSettings(raw: Map<String, Any?>): Map<String, Any?> {
        if (raw.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, Any?>()
        for ((k, v) in raw) {
            if (isForbiddenKey(k) || k in LAYOUT_ONLY_KEYS) continue
            out[k] = sanitizeValue(v)
        }
        return out
    }

    fun sanitizeLayoutSettings(raw: Map<String, Any?>): Map<String, Any?> {
        if (raw.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, Any?>()
        for ((k, v) in raw) {
            if (isForbiddenKey(k)) continue
            out[k] = sanitizeValue(v)
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun sanitizeValue(value: Any?): Any? = when (value) {
        null -> null
        is Map<*, *> -> {
            val child = LinkedHashMap<String, Any?>()
            for ((ck, cv) in value) {
                val keyStr = ck?.toString() ?: continue
                if (isForbiddenKey(keyStr)) continue
                child[keyStr] = sanitizeValue(cv)
            }
            child
        }
        is List<*> -> value.map { sanitizeValue(it) }
        else -> value
    }
}
