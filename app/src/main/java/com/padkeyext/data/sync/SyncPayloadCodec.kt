package com.padkeyext.data.sync

import com.padkeyext.data.prefs.LearnedWordRecord
import com.padkeyext.data.prefs.SimpleJson
import com.padkeyext.data.prefs.SymbolUsageRecord
import com.padkeyext.data.prefs.UserBigramRecord
import com.padkeyext.data.symbol.CustomVGroupItem
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-Kotlin snapshot codec with GZIP compression and optional E2EE (`CKSY` binary envelope).
 *
 * Binary layout:
 * - Unencrypted (`flags = 0`): `[4B "CKSY"][1B version=1][1B flags=0][GZIP UTF-8 JSON]`
 * - Encrypted   (`flags = 1`): `[4B "CKSY"][1B version=1][1B flags=1][16B salt][12B IV][AES-256-GCM(GZIP UTF-8 JSON)]`
 *
 * Uses [SimpleJson] + a lightweight pure-Kotlin JSON writer (zero `org.json` dependency)
 * so all encoding, encryption, and parsing execute identically on Android and JVM unit tests.
 */
object SyncPayloadCodec {

    private val MAGIC = byteArrayOf('C'.code.toByte(), 'K'.code.toByte(), 'S'.code.toByte(), 'Y'.code.toByte())
    const val ENVELOPE_VERSION: Byte = 1
    const val FLAG_PLAINTEXT_GZIP: Byte = 0
    const val FLAG_ENCRYPTED_AES_GCM: Byte = 1

    private const val HEADER_SIZE = 6 // 4B magic + 1B version + 1B flags
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
    private const val KEY_BITS = 256
    private const val PBKDF2_ITERATIONS = 100_000
    private const val MAX_DECOMPRESSED_BYTES = 16 * 1024 * 1024

    private val secureRandom = SecureRandom()

    fun isEncryptedEnvelope(bytes: ByteArray): Boolean {
        if (bytes.size < HEADER_SIZE) return false
        for (i in 0 until 4) {
            if (bytes[i] != MAGIC[i]) return false
        }
        return bytes[5] == FLAG_ENCRYPTED_AES_GCM
    }

    fun wrapEnvelope(utf8Json: String, passphrase: String? = null): ByteArray {
        val gzipped = gzip(utf8Json.toByteArray(Charsets.UTF_8))
        val effectivePass = passphrase?.takeIf { it.isNotBlank() }
        return if (effectivePass == null) {
            val out = ByteArray(HEADER_SIZE + gzipped.size)
            System.arraycopy(MAGIC, 0, out, 0, 4)
            out[4] = ENVELOPE_VERSION
            out[5] = FLAG_PLAINTEXT_GZIP
            System.arraycopy(gzipped, 0, out, HEADER_SIZE, gzipped.size)
            out
        } else {
            val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
            val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
            val header = byteArrayOf(MAGIC[0], MAGIC[1], MAGIC[2], MAGIC[3], ENVELOPE_VERSION, FLAG_ENCRYPTED_AES_GCM)
            val key = deriveAesKey(effectivePass, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(header)
            val ciphertext = cipher.doFinal(gzipped)

            val out = ByteArray(HEADER_SIZE + SALT_BYTES + IV_BYTES + ciphertext.size)
            System.arraycopy(header, 0, out, 0, HEADER_SIZE)
            System.arraycopy(salt, 0, out, HEADER_SIZE, SALT_BYTES)
            System.arraycopy(iv, 0, out, HEADER_SIZE + SALT_BYTES, IV_BYTES)
            System.arraycopy(ciphertext, 0, out, HEADER_SIZE + SALT_BYTES + IV_BYTES, ciphertext.size)
            out
        }
    }

    fun unwrapEnvelope(bytes: ByteArray, passphrase: String? = null): String {
        if (bytes.size < HEADER_SIZE) {
            throw SyncCodecException(SyncErrorCode.CORRUPT_PAYLOAD, "同步快照文件过短或已损坏")
        }
        for (i in 0 until 4) {
            if (bytes[i] != MAGIC[i]) {
                throw SyncCodecException(SyncErrorCode.CORRUPT_PAYLOAD, "同步快照格式无效（非 CKSY 文件头）")
            }
        }
        val version = bytes[4]
        if (version != ENVELOPE_VERSION) {
            throw SyncCodecException(
                SyncErrorCode.UNSUPPORTED_VERSION,
                "不支持的同步快照版本 v${version.toInt() and 0xFF}，请升级 ChisaKey"
            )
        }
        val flags = bytes[5]
        val gzipped: ByteArray = when (flags) {
            FLAG_PLAINTEXT_GZIP -> {
                bytes.copyOfRange(HEADER_SIZE, bytes.size)
            }
            FLAG_ENCRYPTED_AES_GCM -> {
                val effectivePass = passphrase?.takeIf { it.isNotBlank() }
                    ?: throw SyncCodecException(
                        SyncErrorCode.AUTH_OR_PASSPHRASE_REQUIRED,
                        "云端数据已加密，请输入正确的同步口令"
                    )
                val minLen = HEADER_SIZE + SALT_BYTES + IV_BYTES + GCM_TAG_BYTES
                if (bytes.size < minLen) {
                    throw SyncCodecException(SyncErrorCode.CORRUPT_PAYLOAD, "加密同步快照数据不完整或已损坏")
                }
                val header = bytes.copyOfRange(0, HEADER_SIZE)
                val salt = bytes.copyOfRange(HEADER_SIZE, HEADER_SIZE + SALT_BYTES)
                val iv = bytes.copyOfRange(HEADER_SIZE + SALT_BYTES, HEADER_SIZE + SALT_BYTES + IV_BYTES)
                val ciphertext = bytes.copyOfRange(HEADER_SIZE + SALT_BYTES + IV_BYTES, bytes.size)
                try {
                    val key = deriveAesKey(effectivePass, salt)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                    cipher.updateAAD(header)
                    cipher.doFinal(ciphertext)
                } catch (e: AEADBadTagException) {
                    throw SyncCodecException(
                        SyncErrorCode.WRONG_PASSPHRASE,
                        "云端数据已加密，请输入正确的同步口令",
                        e
                    )
                } catch (e: GeneralSecurityException) {
                    throw SyncCodecException(
                        SyncErrorCode.WRONG_PASSPHRASE,
                        "云端数据已加密，请输入正确的同步口令",
                        e
                    )
                }
            }
            else -> throw SyncCodecException(
                SyncErrorCode.CORRUPT_PAYLOAD,
                "未知的同步快照标志位：${flags.toInt() and 0xFF}"
            )
        }
        val plainBytes = try {
            gunzip(gzipped)
        } catch (e: Exception) {
            throw SyncCodecException(SyncErrorCode.CORRUPT_PAYLOAD, "同步快照解压失败，文件可能已损坏", e)
        }
        return plainBytes.toString(Charsets.UTF_8)
    }

    // ---- Manifest JSON ----

    fun encodeManifest(manifest: SyncManifest): ByteArray {
        val map = linkedMapOf<String, Any?>(
            "app" to "ChisaKey",
            "schemaVersion" to manifest.schemaVersion,
            "updatedAt" to manifest.updatedAt,
            "devices" to manifest.devices.map { d ->
                linkedMapOf<String, Any?>(
                    "deviceId" to d.deviceId,
                    "deviceName" to d.deviceName,
                    "formFactor" to d.formFactor.id,
                    "lastSyncedAt" to d.lastSyncedAt
                )
            }
        )
        return toJsonString(map).toByteArray(Charsets.UTF_8)
    }

    fun decodeManifest(bytes: ByteArray): SyncManifest {
        val raw = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").trim()
        val obj = SimpleJson.parseObject(raw)
            ?: throw SyncCodecException(SyncErrorCode.CORRUPT_PAYLOAD, "设备清单 manifest.json 解析失败")
        val version = (obj["schemaVersion"] as? Number)?.toInt() ?: SyncManifest.CURRENT_SCHEMA_VERSION
        val updatedAt = ((obj["updatedAt"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
        val devices = buildList {
            val arr = obj["devices"] as? List<*> ?: return@buildList
            val seen = HashSet<String>()
            for (el in arr) {
                @Suppress("UNCHECKED_CAST")
                val m = el as? Map<String, Any?> ?: continue
                val id = (m["deviceId"] as? String).orEmpty().trim()
                val formFactor = SyncDeviceFormFactor.fromId(m["formFactor"] as? String) ?: continue
                if (id.isEmpty() || !seen.add(id)) continue
                val name = (m["deviceName"] as? String).orEmpty().trim().ifEmpty { id }
                val lastSyncedAt = ((m["lastSyncedAt"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
                add(SyncManifestDevice(id, name, formFactor, lastSyncedAt))
            }
        }
        return SyncManifest(schemaVersion = version, updatedAt = updatedAt, devices = devices)
    }

    // ---- Shared Snapshot ----

    fun encodeSharedSnapshot(snapshot: SyncSharedSnapshot, passphrase: String? = null): ByteArray {
        val sanitizedSettings = SyncSettingsSanitizer.sanitizeGeneralSettings(snapshot.generalSettings)
        val map = linkedMapOf<String, Any?>(
            "app" to "ChisaKey",
            "kind" to "shared",
            "schemaVersion" to snapshot.schemaVersion,
            "deviceId" to snapshot.deviceId,
            "deviceName" to snapshot.deviceName,
            "formFactor" to snapshot.formFactor.id,
            "updatedAt" to snapshot.updatedAt,
            "customWords" to snapshot.customWords.map { w ->
                linkedMapOf<String, Any?>(
                    "code" to SyncKeys.normalizeWordCode(w.code),
                    "word" to w.word.trim(),
                    "weight" to w.weight,
                    "updatedAt" to w.updatedAt
                )
            },
            "learnedWords" to snapshot.learnedWords.map { w ->
                linkedMapOf<String, Any?>(
                    "code" to SyncKeys.normalizeWordCode(w.code),
                    "word" to w.word.trim(),
                    "weight" to w.weight,
                    "useCount" to w.useCount,
                    "lastUsedAt" to w.lastUsedAt
                )
            },
            "userBigrams" to snapshot.userBigrams.map { b ->
                linkedMapOf<String, Any?>(
                    "prev" to b.prevWord,
                    "next" to b.nextWord,
                    "useCount" to b.useCount,
                    "lastUsedAt" to b.lastUsedAt
                )
            },
            "symbolUsage" to snapshot.symbolUsage.map { u ->
                linkedMapOf<String, Any?>(
                    "symbol" to u.symbol,
                    "useCount" to u.useCount,
                    "lastUsedAt" to u.lastUsedAt
                )
            },
            "customNextWordRules" to snapshot.customNextWordRules,
            "customPersonNames" to snapshot.customPersonNames,
            "customKaomojis" to serializeCustomSymbols(snapshot.customKaomojis),
            "hiddenKaomojis" to snapshot.hiddenKaomojis.sorted(),
            "customEmojis" to serializeCustomSymbols(snapshot.customEmojis),
            "hiddenEmojis" to snapshot.hiddenEmojis.sorted(),
            "customSymbols" to serializeCustomSymbols(snapshot.customSymbols),
            "hiddenSymbols" to snapshot.hiddenSymbols.sorted(),
            "customVGroups" to serializeCustomVGroups(snapshot.customVGroups),
            "hiddenSymbolLww" to snapshot.hiddenSymbolLww.entries.associate { (k, v) ->
                k to linkedMapOf<String, Any?>(
                    "hidden" to v.hidden,
                    "updatedAt" to v.updatedAt
                )
            },
            "generalSettings" to sanitizedSettings,
            "generalSettingsUpdatedAt" to snapshot.generalSettingsUpdatedAt,
            "deletedWords" to snapshot.deletedWords,
            "deletedSymbols" to snapshot.deletedSymbols
        )
        return wrapEnvelope(toJsonString(map), passphrase)
    }

    @Suppress("UNCHECKED_CAST")
    fun decodeSharedSnapshot(bytes: ByteArray, passphrase: String? = null): SyncSharedSnapshot {
        val raw = unwrapEnvelope(bytes, passphrase).removePrefix("\uFEFF").trim()
        val obj = SimpleJson.parseObject(raw)
            ?: throw SyncCodecException(SyncErrorCode.CORRUPT_PAYLOAD, "共享快照 JSON 解析失败")
        val kind = (obj["kind"] as? String).orEmpty()
        if (kind.isNotEmpty() && kind != "shared") {
            throw SyncCodecException(SyncErrorCode.CORRUPT_PAYLOAD, "快照类型不匹配（期望 shared，实际 $kind）")
        }
        val deviceId = (obj["deviceId"] as? String).orEmpty().trim()
        val formFactor = SyncDeviceFormFactor.fromId(obj["formFactor"] as? String)
        if (deviceId.isEmpty() || formFactor == null) {
            throw SyncCodecException(SyncErrorCode.CORRUPT_PAYLOAD, "共享快照缺少必要设备元数据")
        }
        val schemaVersion = (obj["schemaVersion"] as? Number)?.toInt() ?: SyncSharedSnapshot.CURRENT_SCHEMA_VERSION
        val deviceName = (obj["deviceName"] as? String).orEmpty().trim().ifEmpty { deviceId }
        val updatedAt = ((obj["updatedAt"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)

        val customWords = parseCustomWords(obj["customWords"] as? List<*>, updatedAt)
        val learnedWords = parseLearnedWords(obj["learnedWords"] as? List<*>)
        val userBigrams = parseUserBigrams(obj["userBigrams"] as? List<*>)
        val symbolUsage = parseSymbolUsage(obj["symbolUsage"] as? List<*>)
        val nextWordRules = parseNextWordRules(obj["customNextWordRules"] as? Map<String, Any?>)
        val personNames = parseStringList(obj["customPersonNames"] as? List<*>, maxLen = 48, limit = 120)

        val customKaomojis = parseCustomSymbols(obj["customKaomojis"] as? List<*>, updatedAt)
        val hiddenKaomojis = parseStringSet(obj["hiddenKaomojis"] as? List<*>)
        val customEmojis = parseCustomSymbols(obj["customEmojis"] as? List<*>, updatedAt)
        val hiddenEmojis = parseStringSet(obj["hiddenEmojis"] as? List<*>)
        val customSymbols = parseCustomSymbols(obj["customSymbols"] as? List<*>, updatedAt)
        val hiddenSymbols = parseStringSet(obj["hiddenSymbols"] as? List<*>)
        val customVGroups = parseCustomVGroups(obj["customVGroups"] as? List<*>, updatedAt)
        val hiddenSymbolLww = parseHiddenSymbolLww(obj["hiddenSymbolLww"] as? Map<String, Any?>)

        val rawSettings = (obj["generalSettings"] as? Map<String, Any?>).orEmpty()
        val generalSettings = SyncSettingsSanitizer.sanitizeGeneralSettings(rawSettings)
        val generalSettingsUpdatedAt = ((obj["generalSettingsUpdatedAt"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)

        val deletedWords = parseLongMap(obj["deletedWords"] as? Map<String, Any?>)
        val deletedSymbols = parseLongMap(obj["deletedSymbols"] as? Map<String, Any?>)

        return SyncSharedSnapshot(
            schemaVersion = schemaVersion,
            deviceId = deviceId,
            deviceName = deviceName,
            formFactor = formFactor,
            updatedAt = updatedAt,
            customWords = customWords,
            learnedWords = learnedWords,
            userBigrams = userBigrams,
            symbolUsage = symbolUsage,
            customNextWordRules = nextWordRules,
            customPersonNames = personNames,
            customKaomojis = customKaomojis,
            hiddenKaomojis = hiddenKaomojis,
            customEmojis = customEmojis,
            hiddenEmojis = hiddenEmojis,
            customSymbols = customSymbols,
            hiddenSymbols = hiddenSymbols,
            customVGroups = customVGroups,
            hiddenSymbolLww = hiddenSymbolLww,
            generalSettings = generalSettings,
            generalSettingsUpdatedAt = generalSettingsUpdatedAt,
            deletedWords = deletedWords,
            deletedSymbols = deletedSymbols
        )
    }

    // ---- Layout Snapshot ----

    fun encodeLayoutSnapshot(snapshot: SyncLayoutSnapshot, passphrase: String? = null): ByteArray {
        val sanitizedLayout = SyncSettingsSanitizer.sanitizeLayoutSettings(snapshot.layoutSettings)
        val map = linkedMapOf<String, Any?>(
            "app" to "ChisaKey",
            "kind" to "layout",
            "schemaVersion" to snapshot.schemaVersion,
            "deviceId" to snapshot.deviceId,
            "deviceName" to snapshot.deviceName,
            "formFactor" to snapshot.formFactor.id,
            "updatedAt" to snapshot.updatedAt,
            "layoutSettings" to sanitizedLayout
        )
        return wrapEnvelope(toJsonString(map), passphrase)
    }

    @Suppress("UNCHECKED_CAST")
    fun decodeLayoutSnapshot(bytes: ByteArray, passphrase: String? = null): SyncLayoutSnapshot {
        val raw = unwrapEnvelope(bytes, passphrase).removePrefix("\uFEFF").trim()
        val obj = SimpleJson.parseObject(raw)
            ?: throw SyncCodecException(SyncErrorCode.CORRUPT_PAYLOAD, "布局快照 JSON 解析失败")
        val kind = (obj["kind"] as? String).orEmpty()
        if (kind.isNotEmpty() && kind != "layout") {
            throw SyncCodecException(SyncErrorCode.CORRUPT_PAYLOAD, "快照类型不匹配（期望 layout，实际 $kind）")
        }
        val deviceId = (obj["deviceId"] as? String).orEmpty().trim()
        val formFactor = SyncDeviceFormFactor.fromId(obj["formFactor"] as? String)
        if (deviceId.isEmpty() || formFactor == null) {
            throw SyncCodecException(SyncErrorCode.CORRUPT_PAYLOAD, "布局快照缺少必要设备形态信息")
        }
        val schemaVersion = (obj["schemaVersion"] as? Number)?.toInt() ?: SyncLayoutSnapshot.CURRENT_SCHEMA_VERSION
        val deviceName = (obj["deviceName"] as? String).orEmpty().trim().ifEmpty { deviceId }
        val updatedAt = ((obj["updatedAt"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
        val rawLayout = (obj["layoutSettings"] as? Map<String, Any?>).orEmpty()
        val layoutSettings = SyncSettingsSanitizer.sanitizeLayoutSettings(rawLayout)
        return SyncLayoutSnapshot(
            schemaVersion = schemaVersion,
            deviceId = deviceId,
            deviceName = deviceName,
            formFactor = formFactor,
            updatedAt = updatedAt,
            layoutSettings = layoutSettings
        )
    }

    // ---- Local Rollback Snapshot (Unencrypted GZIP CKSY Envelope) ----

    fun encodeLocalState(state: SyncLocalState): ByteArray {
        val sanitizedGeneral = SyncSettingsSanitizer.sanitizeGeneralSettings(state.generalSettings)
        val sanitizedLayout = SyncSettingsSanitizer.sanitizeLayoutSettings(state.layoutSettings)
        val map = linkedMapOf<String, Any?>(
            "app" to "ChisaKey",
            "kind" to "rollback",
            "schemaVersion" to SyncSharedSnapshot.CURRENT_SCHEMA_VERSION,
            "customWords" to state.customWords.map { w ->
                linkedMapOf<String, Any?>(
                    "code" to SyncKeys.normalizeWordCode(w.code),
                    "word" to w.word.trim(),
                    "weight" to w.weight,
                    "updatedAt" to w.updatedAt
                )
            },
            "learnedWords" to state.learnedWords.map { w ->
                linkedMapOf<String, Any?>(
                    "code" to SyncKeys.normalizeWordCode(w.code),
                    "word" to w.word.trim(),
                    "weight" to w.weight,
                    "useCount" to w.useCount,
                    "lastUsedAt" to w.lastUsedAt
                )
            },
            "userBigrams" to state.userBigrams.map { b ->
                linkedMapOf<String, Any?>(
                    "prev" to b.prevWord,
                    "next" to b.nextWord,
                    "useCount" to b.useCount,
                    "lastUsedAt" to b.lastUsedAt
                )
            },
            "symbolUsage" to state.symbolUsage.map { u ->
                linkedMapOf<String, Any?>(
                    "symbol" to u.symbol,
                    "useCount" to u.useCount,
                    "lastUsedAt" to u.lastUsedAt
                )
            },
            "customNextWordRules" to state.customNextWordRules,
            "customPersonNames" to state.customPersonNames,
            "customKaomojis" to serializeCustomSymbols(state.customKaomojis),
            "hiddenKaomojis" to state.hiddenKaomojis.sorted(),
            "customEmojis" to serializeCustomSymbols(state.customEmojis),
            "hiddenEmojis" to state.hiddenEmojis.sorted(),
            "customSymbols" to serializeCustomSymbols(state.customSymbols),
            "hiddenSymbols" to state.hiddenSymbols.sorted(),
            "customVGroups" to serializeCustomVGroups(state.customVGroups),
            "hiddenSymbolLww" to state.hiddenSymbolLww.entries.associate { (k, v) ->
                k to linkedMapOf<String, Any?>("hidden" to v.hidden, "updatedAt" to v.updatedAt)
            },
            "generalSettings" to sanitizedGeneral,
            "generalSettingsUpdatedAt" to state.generalSettingsUpdatedAt,
            "layoutSettings" to sanitizedLayout,
            "layoutSettingsUpdatedAt" to state.layoutSettingsUpdatedAt,
            "deletedWords" to state.deletedWords,
            "deletedSymbols" to state.deletedSymbols
        )
        return wrapEnvelope(toJsonString(map), passphrase = null)
    }

    @Suppress("UNCHECKED_CAST")
    fun decodeLocalState(bytes: ByteArray): SyncLocalState {
        val raw = unwrapEnvelope(bytes, passphrase = null).removePrefix("\uFEFF").trim()
        val obj = SimpleJson.parseObject(raw)
            ?: throw SyncCodecException(SyncErrorCode.CORRUPT_PAYLOAD, "本地回滚快照 JSON 解析失败")
        val kind = (obj["kind"] as? String).orEmpty()
        if (kind.isNotEmpty() && kind != "rollback") {
            throw SyncCodecException(SyncErrorCode.CORRUPT_PAYLOAD, "快照类型不匹配（期望 rollback，实际 $kind）")
        }
        return SyncLocalState(
            customWords = parseCustomWords(obj["customWords"] as? List<*>, 0L),
            learnedWords = parseLearnedWords(obj["learnedWords"] as? List<*>),
            userBigrams = parseUserBigrams(obj["userBigrams"] as? List<*>),
            symbolUsage = parseSymbolUsage(obj["symbolUsage"] as? List<*>),
            customNextWordRules = parseNextWordRules(obj["customNextWordRules"] as? Map<String, Any?>),
            customPersonNames = parseStringList(obj["customPersonNames"] as? List<*>, maxLen = 48, limit = 120),
            customKaomojis = parseCustomSymbols(obj["customKaomojis"] as? List<*>, 0L),
            hiddenKaomojis = parseStringSet(obj["hiddenKaomojis"] as? List<*>),
            customEmojis = parseCustomSymbols(obj["customEmojis"] as? List<*>, 0L),
            hiddenEmojis = parseStringSet(obj["hiddenEmojis"] as? List<*>),
            customSymbols = parseCustomSymbols(obj["customSymbols"] as? List<*>, 0L),
            hiddenSymbols = parseStringSet(obj["hiddenSymbols"] as? List<*>),
            customVGroups = parseCustomVGroups(obj["customVGroups"] as? List<*>, 0L),
            hiddenSymbolLww = parseHiddenSymbolLww(obj["hiddenSymbolLww"] as? Map<String, Any?>),
            generalSettings = SyncSettingsSanitizer.sanitizeGeneralSettings(
                (obj["generalSettings"] as? Map<String, Any?>).orEmpty()
            ),
            generalSettingsUpdatedAt = ((obj["generalSettingsUpdatedAt"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L),
            layoutSettings = SyncSettingsSanitizer.sanitizeLayoutSettings(
                (obj["layoutSettings"] as? Map<String, Any?>).orEmpty()
            ),
            layoutSettingsUpdatedAt = ((obj["layoutSettingsUpdatedAt"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L),
            deletedWords = parseLongMap(obj["deletedWords"] as? Map<String, Any?>),
            deletedSymbols = parseLongMap(obj["deletedSymbols"] as? Map<String, Any?>)
        )
    }

    // ---- Pure-Kotlin JSON Writer ----

    fun toJsonString(value: Any?): String {
        val sb = StringBuilder(256)
        writeJsonValue(sb, value)
        return sb.toString()
    }

    private fun writeJsonValue(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Double -> if (value.isNaN() || value.isInfinite()) sb.append("null") else sb.append(value)
            is Float -> if (value.isNaN() || value.isInfinite()) sb.append("null") else sb.append(value)
            is Number -> sb.append(value)
            is CharSequence -> {
                sb.append('"')
                sb.append(SimpleJson.escapeString(value.toString()))
                sb.append('"')
            }
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (k == null) continue
                    if (!first) sb.append(',')
                    first = false
                    sb.append('"').append(SimpleJson.escapeString(k.toString())).append("\":")
                    writeJsonValue(sb, v)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (el in value) {
                    if (!first) sb.append(',')
                    first = false
                    writeJsonValue(sb, el)
                }
                sb.append(']')
            }
            is Array<*> -> {
                sb.append('[')
                value.forEachIndexed { idx, el ->
                    if (idx > 0) sb.append(',')
                    writeJsonValue(sb, el)
                }
                sb.append(']')
            }
            else -> {
                sb.append('"')
                sb.append(SimpleJson.escapeString(value.toString()))
                sb.append('"')
            }
        }
    }

    // ---- Parsing Helpers ----

    private fun serializeCustomSymbols(list: List<SyncCustomSymbol>): List<Map<String, Any?>> =
        list.map { item ->
            linkedMapOf<String, Any?>(
                "symbol" to item.symbol,
                "name" to item.name,
                "triggers" to item.triggers,
                "subGroup" to item.subGroup,
                "updatedAt" to item.updatedAt
            )
        }

    private fun serializeCustomVGroups(list: List<SyncCustomVGroup>): List<Map<String, Any?>> =
        list.map { g ->
            linkedMapOf<String, Any?>(
                "prefix" to g.prefix.trim().lowercase(),
                "title" to g.title,
                "allowDirectSuggest" to g.allowDirectSuggest,
                "updatedAt" to g.updatedAt,
                "items" to g.items.map { item ->
                    val trigs = item.effectiveTriggers()
                    linkedMapOf<String, Any?>(
                        "content" to item.content,
                        "label" to item.label,
                        "key" to trigs.firstOrNull().orEmpty(),
                        "triggers" to trigs,
                        "subGroup" to item.subGroup
                    )
                }
            )
        }

    @Suppress("UNCHECKED_CAST")
    private fun parseCustomWords(arr: List<*>?, fallbackUpdatedAt: Long): List<SyncCustomWord> {
        if (arr == null) return emptyList()
        val out = ArrayList<SyncCustomWord>(arr.size)
        for (el in arr) {
            val m = el as? Map<String, Any?> ?: continue
            val code = SyncKeys.normalizeWordCode((m["code"] as? String).orEmpty())
            val word = (m["word"] as? String).orEmpty().trim()
            if (code.isEmpty() || word.isEmpty()) continue
            val weight = ((m["weight"] as? Number)?.toInt() ?: 80_000).coerceIn(1, 500_000)
            val updatedAt = ((m["updatedAt"] as? Number)?.toLong() ?: fallbackUpdatedAt).coerceAtLeast(0L)
            out.add(SyncCustomWord(code, word, weight, updatedAt))
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseLearnedWords(arr: List<*>?): List<LearnedWordRecord> {
        if (arr == null) return emptyList()
        val out = ArrayList<LearnedWordRecord>(arr.size)
        for (el in arr) {
            val m = el as? Map<String, Any?> ?: continue
            val code = SyncKeys.normalizeWordCode((m["code"] as? String).orEmpty())
            val word = (m["word"] as? String).orEmpty().trim()
            if (code.isEmpty() || word.isEmpty()) continue
            val weight = ((m["weight"] as? Number)?.toInt() ?: 50_000).coerceIn(1, 500_000)
            val useCount = ((m["useCount"] as? Number)?.toInt() ?: 1).coerceAtLeast(0)
            val lastUsedAt = ((m["lastUsedAt"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
            out.add(LearnedWordRecord(code, word, weight, useCount, lastUsedAt))
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseUserBigrams(arr: List<*>?): List<UserBigramRecord> {
        if (arr == null) return emptyList()
        val out = ArrayList<UserBigramRecord>(arr.size)
        for (el in arr) {
            val m = el as? Map<String, Any?> ?: continue
            val prev = ((m["prev"] as? String) ?: (m["prevWord"] as? String)).orEmpty().trim()
            val next = ((m["next"] as? String) ?: (m["nextWord"] as? String)).orEmpty().trim()
            if (prev.isEmpty() || next.isEmpty()) continue
            val useCount = ((m["useCount"] as? Number)?.toInt() ?: 1).coerceAtLeast(1)
            val lastUsedAt = ((m["lastUsedAt"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
            out.add(UserBigramRecord(prev, next, useCount, lastUsedAt))
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseSymbolUsage(arr: List<*>?): List<SymbolUsageRecord> {
        if (arr == null) return emptyList()
        val out = ArrayList<SymbolUsageRecord>(arr.size)
        for (el in arr) {
            val m = el as? Map<String, Any?> ?: continue
            val sym = (m["symbol"] as? String).orEmpty().trim()
            if (sym.isEmpty()) continue
            val useCount = ((m["useCount"] as? Number)?.toInt() ?: 1).coerceAtLeast(1)
            val lastUsedAt = ((m["lastUsedAt"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
            out.add(SymbolUsageRecord(sym, useCount, lastUsedAt))
        }
        return out
    }

    private fun parseNextWordRules(raw: Map<String, Any?>?): Map<String, List<String>> {
        if (raw == null) return emptyMap()
        val out = LinkedHashMap<String, List<String>>()
        for ((k, v) in raw) {
            val cleanK = k.trim().take(16)
            val vals = (v as? List<*>)
                ?.mapNotNull { (it as? String)?.trim()?.take(24)?.takeIf { s -> s.isNotEmpty() } }
                ?.distinct()
                ?.take(12)
                .orEmpty()
            if (cleanK.isNotEmpty() && vals.isNotEmpty()) {
                out[cleanK] = vals
            }
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseCustomSymbols(arr: List<*>?, fallbackUpdatedAt: Long): List<SyncCustomSymbol> {
        if (arr == null) return emptyList()
        val out = ArrayList<SyncCustomSymbol>(arr.size)
        for (el in arr) {
            val m = el as? Map<String, Any?> ?: continue
            val rawSymbol = (m["symbol"] as? String).orEmpty()
            val symbol = SyncKeys.normalizeSymbolContent(rawSymbol)
            val triggers = (m["triggers"] as? List<*>)
                ?.mapNotNull { (it as? String)?.trim()?.lowercase()?.takeIf { s -> s.isNotEmpty() } }
                ?.distinct()
                .orEmpty()
            if (symbol.isEmpty() || triggers.isEmpty()) continue
            val name = (m["name"] as? String).orEmpty().trim().ifEmpty { symbol.lineSequence().firstOrNull().orEmpty() }
            val subGroup = (m["subGroup"] as? String).orEmpty().trim()
            val updatedAt = ((m["updatedAt"] as? Number)?.toLong() ?: fallbackUpdatedAt).coerceAtLeast(0L)
            out.add(SyncCustomSymbol(symbol, name, triggers, subGroup, updatedAt))
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseCustomVGroups(arr: List<*>?, fallbackUpdatedAt: Long): List<SyncCustomVGroup> {
        if (arr == null) return emptyList()
        val out = ArrayList<SyncCustomVGroup>(arr.size)
        for (el in arr) {
            val m = el as? Map<String, Any?> ?: continue
            val prefix = (m["prefix"] as? String).orEmpty().trim().lowercase()
                .filter { it in 'a'..'z' || it in '0'..'9' }
            if (prefix.isEmpty()) continue
            val title = (m["title"] as? String).orEmpty().trim().ifEmpty { "v$prefix 分组" }
            val allowDirectSuggest = (m["allowDirectSuggest"] as? Boolean) ?: true
            val updatedAt = ((m["updatedAt"] as? Number)?.toLong() ?: fallbackUpdatedAt).coerceAtLeast(0L)
            val items = buildList {
                val itemsArr = m["items"] as? List<*> ?: return@buildList
                for (itemEl in itemsArr) {
                    val im = itemEl as? Map<String, Any?> ?: continue
                    val rawContent = (im["content"] as? String).orEmpty()
                    val content = SyncKeys.normalizeSymbolContent(rawContent)
                    if (content.isEmpty()) continue
                    val key = (im["key"] as? String).orEmpty().trim().lowercase()
                    val trigs = buildList {
                        if (key.isNotEmpty()) add(key)
                        (im["triggers"] as? List<*>)?.forEach { t ->
                            val clean = (t as? String).orEmpty().trim().lowercase()
                            if (clean.isNotEmpty()) add(clean)
                        }
                    }.distinct()
                    add(
                        CustomVGroupItem(
                            content = content,
                            label = (im["label"] as? String).orEmpty().trim(),
                            key = trigs.firstOrNull().orEmpty(),
                            triggers = trigs,
                            subGroup = (im["subGroup"] as? String).orEmpty().trim()
                        )
                    )
                }
            }
            out.add(SyncCustomVGroup(prefix, title, items, allowDirectSuggest, updatedAt))
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseHiddenSymbolLww(raw: Map<String, Any?>?): Map<String, SyncHiddenState> {
        if (raw == null) return emptyMap()
        val out = LinkedHashMap<String, SyncHiddenState>()
        for ((k, v) in raw) {
            val cleanKey = k.trim()
            val m = v as? Map<String, Any?> ?: continue
            val hidden = m["hidden"] as? Boolean ?: continue
            val updatedAt = ((m["updatedAt"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
            if (cleanKey.isNotEmpty()) {
                out[cleanKey] = SyncHiddenState(hidden, updatedAt)
            }
        }
        return out
    }

    private fun parseStringList(arr: List<*>?, maxLen: Int, limit: Int): List<String> {
        if (arr == null) return emptyList()
        return arr.mapNotNull { (it as? String)?.trim()?.take(maxLen)?.takeIf { s -> s.isNotEmpty() } }
            .distinct()
            .take(limit)
    }

    private fun parseStringSet(arr: List<*>?): Set<String> {
        if (arr == null) return emptySet()
        return buildSet {
            for (el in arr) {
                val raw = (el as? String).orEmpty()
                val clean = SyncKeys.normalizeSymbolContent(raw)
                if (clean.isNotEmpty()) add(clean)
            }
        }
    }

    private fun parseLongMap(raw: Map<String, Any?>?): Map<String, Long> {
        if (raw == null) return emptyMap()
        val out = LinkedHashMap<String, Long>()
        for ((k, v) in raw) {
            val cleanKey = k.trim()
            val ts = (v as? Number)?.toLong() ?: continue
            if (cleanKey.isNotEmpty() && ts > 0L) {
                out[cleanKey] = ts
            }
        }
        return out
    }

    // ---- Crypto & Compression Helpers ----

    private fun deriveAesKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_BITS)
        try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val secretBytes = factory.generateSecret(spec).encoded
            return SecretKeySpec(secretBytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun gzip(plain: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream(maxOf(256, plain.size / 2))
        GZIPOutputStream(baos).use { it.write(plain) }
        return baos.toByteArray()
    }

    private fun gunzip(compressed: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        GZIPInputStream(ByteArrayInputStream(compressed)).use { gis ->
            while (true) {
                val read = gis.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_DECOMPRESSED_BYTES) {
                    throw SyncCodecException(SyncErrorCode.CORRUPT_PAYLOAD, "同步快照解压体积超过安全上限")
                }
                baos.write(buffer, 0, read)
            }
        }
        return baos.toByteArray()
    }
}
