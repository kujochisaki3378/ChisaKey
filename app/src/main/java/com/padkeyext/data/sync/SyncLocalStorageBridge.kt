package com.padkeyext.data.sync

import android.content.Context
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
import com.padkeyext.data.prefs.PadKeySettings
import com.padkeyext.data.prefs.SimpleJson
import com.padkeyext.data.prefs.SymbolUsageRecord
import com.padkeyext.data.prefs.UserBigramRecord
import com.padkeyext.data.symbol.CustomLexiconStore
import org.json.JSONObject

/**
 * Internal Android storage bridge between Room / [CustomLexiconStore] / [AppPrefs]
 * and [SyncLocalState], shared by cloud sync merges and local rollback restores.
 */
internal object SyncLocalStorageBridge {

    suspend fun readLocalState(
        appCtx: Context,
        database: AppDatabase,
        fallbackTs: Long,
        generalUpdatedAt: Long,
        layoutUpdatedAt: Long,
        deletedWords: Map<String, Long>,
        deletedSymbols: Map<String, Long>,
        generalMap: Map<String, Any?>,
        layoutMap: Map<String, Any?>
    ): SyncLocalState {
        AppPrefs.init(appCtx)
        CustomLexiconStore.init(appCtx)

        val allWords = database.userWordDao().getAllWords()
        val customWords = allWords.filter { it.isCustom }.map { e ->
            SyncCustomWord(e.code, e.word, e.weight, e.lastUsedAt.takeIf { it > 0L } ?: fallbackTs)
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

        val customKaomojis = CustomLexiconStore.customKaomojis.value.map { SyncCustomSymbol.fromRecord(it, fallbackTs) }
        val customEmojis = CustomLexiconStore.customEmojis.value.map { SyncCustomSymbol.fromRecord(it, fallbackTs) }
        val customSymbols = CustomLexiconStore.customSymbols.value.map { SyncCustomSymbol.fromRecord(it, fallbackTs) }
        val customVGroups = CustomLexiconStore.customVGroups.value.map { SyncCustomVGroup.fromRecord(it, fallbackTs) }

        val settings = AppPrefs.settings.value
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

    suspend fun writeWordsAndSymbols(
        appCtx: Context,
        database: AppDatabase,
        state: SyncLocalState,
        scope: SyncScopeSelection,
        exactRollbackReplace: Boolean
    ) {
        AppPrefs.init(appCtx)
        CustomLexiconStore.init(appCtx)
        val wordDao = database.userWordDao()

        if (scope.includeCustomWords) {
            val existingCustom = wordDao.getAllWords().filter { it.isCustom }
            val existingByKey = existingCustom.associateBy { SyncKeys.wordKey(it.code, it.word) }
            val targetKeys = state.customWords.map { it.key() }.toHashSet()
            for ((k, old) in existingByKey) {
                if (k !in targetKeys) {
                    wordDao.deleteById(old.id)
                }
            }
            if (state.customWords.isNotEmpty()) {
                val upserts = state.customWords.map { w ->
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
            val targetKeys = state.learnedWords.map { SyncKeys.wordKey(it.code, it.word) }.toHashSet()
            for ((k, old) in existingByKey) {
                if (k !in targetKeys) {
                    wordDao.deleteById(old.id)
                }
            }
            for (lw in state.learnedWords) {
                val existing = wordDao.findExact(lw.code, lw.word)
                if (existing != null && existing.isCustom) continue
                wordDao.upsert(
                    UserWordEntity(
                        id = existing?.id ?: 0L,
                        code = lw.code,
                        word = lw.word,
                        weight = lw.weight,
                        useCount = lw.useCount,
                        lastUsedAt = lw.lastUsedAt,
                        isCustom = false
                    )
                )
            }

            val bigramDao = database.userBigramDao()
            if (exactRollbackReplace) {
                bigramDao.clearAll()
            }
            for (b in state.userBigrams) {
                val existing = if (exactRollbackReplace) null else bigramDao.findExact(b.prevWord, b.nextWord)
                bigramDao.upsert(UserBigramEntity(existing?.id ?: 0L, b.prevWord, b.nextWord, b.useCount, b.lastUsedAt))
            }
            if (state.userBigrams.isNotEmpty()) bigramDao.trimToLimit()

            val symDao = database.symbolUsageDao()
            for (u in state.symbolUsage) {
                symDao.upsert(SymbolUsageEntity(u.symbol, u.useCount, u.lastUsedAt))
            }

            if (exactRollbackReplace) {
                val curRules = AppPrefs.settings.value.customNextWordRules.keys.toList()
                for (k in curRules) {
                    if (k !in state.customNextWordRules) AppPrefs.removeCustomNextWordRule(k)
                }
                val curNames = AppPrefs.settings.value.customPersonNames.toList()
                val targetNames = state.customPersonNames.toSet()
                for (n in curNames) {
                    if (n !in targetNames) AppPrefs.removeCustomPersonName(n)
                }
            }
            state.customNextWordRules.forEach { (trigger, cands) -> AppPrefs.upsertCustomNextWordRule(trigger, cands) }
            state.customPersonNames.forEach { AppPrefs.addCustomPersonName(it) }
        }

        if (scope.includeSymbolsAndKaomoji) {
            CustomLexiconStore.restoreAll(
                customKaomojis = state.customKaomojis.map { it.toCustomSymbolRecord() },
                hiddenKaomojis = state.hiddenKaomojis,
                customSymbols = state.customSymbols.map { it.toCustomSymbolRecord() },
                hiddenSymbols = state.hiddenSymbols,
                customEmojis = state.customEmojis.map { it.toCustomSymbolRecord() },
                hiddenEmojis = state.hiddenEmojis
            )
            val targetPrefixes = state.customVGroups.map { it.prefix }.toHashSet()
            for (oldGroup in CustomLexiconStore.customVGroups.value) {
                if (oldGroup.prefix !in targetPrefixes) {
                    CustomLexiconStore.deleteVGroup(oldGroup.prefix)
                }
            }
            if (state.customVGroups.isNotEmpty()) {
                CustomLexiconStore.restoreCustomVGroups(state.customVGroups.map { it.toCustomVGroupRecord() })
            }
        }
    }

    fun exportSanitizedGeneralSettings(settings: PadKeySettings): Map<String, Any?> {
        val sel = BackupExportSelection(
            includeAppearance = true, includeSoftLayout = false, includeShortcuts = true,
            includeInputPrefs = true, includeHardwarePrefs = false, includeCustomWords = false,
            includeKaomojiAndSymbols = true, includeLearningHabits = false
        )
        return SyncSettingsSanitizer.sanitizeGeneralSettings(
            SimpleJson.parseObject(AppPrefs.exportSettingsJson(settings, sel).toString()).orEmpty()
        )
    }

    fun exportSanitizedLayoutSettings(settings: PadKeySettings): Map<String, Any?> {
        val sel = BackupExportSelection(
            includeAppearance = false, includeSoftLayout = true, includeShortcuts = false,
            includeInputPrefs = false, includeHardwarePrefs = true, includeCustomWords = false,
            includeKaomojiAndSymbols = false, includeLearningHabits = false
        )
        return SyncSettingsSanitizer.sanitizeLayoutSettings(
            SimpleJson.parseObject(AppPrefs.exportSettingsJson(settings, sel).toString()).orEmpty()
        )
    }

    fun applySanitizedSettingsMap(settingsMap: Map<String, Any?>) {
        val prevTouchOffsets = AppPrefs.settings.value.keyTouchOffsetJson
        val jsonObj = JSONObject(SyncPayloadCodec.toJsonString(settingsMap))
        AppPrefs.importSettingsJson(jsonObj)
        // Double guardrail: keyTouchOffsetJson is strictly device-specific and never overwritten by cloud sync.
        if (AppPrefs.settings.value.keyTouchOffsetJson != prevTouchOffsets) {
            AppPrefs.setKeyTouchOffsetJsonSilent(prevTouchOffsets)
        }
    }

    suspend fun refreshLexiconCaches(database: AppDatabase) {
        val refreshedWords = database.userWordDao().getAllWords()
        PinyinEngine.updateUserWords(refreshedWords)
        EnglishEngine.updateUserWords(refreshedWords)
        PinyinBigramIndex.loadUserBigrams(database.userBigramDao().getRecentBigrams())
        PinyinLexiconEpoch.bump()
    }
}
