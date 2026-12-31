package com.padkeyext.data.sync

/**
 * Top-level cloud sync orchestrator.
 *
 * Lifecycle per [syncOnce]:
 * 1. Pull peer snapshots from `shared/` (excluding self) and optionally same-form-factor `layout/<form>.cksy`.
 * 2. Decode & deterministically merge via [SyncMergeEngine] (aborting cleanly on wrong/missing passphrase).
 * 3. Apply merged state via [localStateApplier].
 * 4. Upload ONLY this device's `shared/dev-<safeDeviceId>.cksy`, optionally `layout/<form>.cksy`, and update `manifest.json`.
 */
object SyncCoordinator {

    suspend fun syncOnce(
        transport: SyncTransport,
        localStateProvider: suspend () -> SyncLocalState,
        localStateApplier: suspend (SyncLocalState) -> Unit,
        config: SyncConfig,
        nowMs: Long = System.currentTimeMillis(),
        onBeforeApply: (suspend (localBeforeSync: SyncLocalState, mergeOutcome: SyncMergeOutcome) -> Unit)? = null
    ): SyncRunResult {
        val startNanos = System.nanoTime()
        fun elapsedMs(): Long = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)

        if (config.deviceId.isBlank()) {
            return SyncRunResult(
                success = false,
                durationMs = elapsedMs(),
                syncedAtMs = nowMs,
                errorMessage = "设备标识不能为空",
                errorCode = SyncErrorCode.INVALID_CONFIG
            )
        }

        val localState = runCatching { localStateProvider() }.getOrElse { err ->
            return SyncRunResult(
                success = false,
                durationMs = elapsedMs(),
                syncedAtMs = nowMs,
                errorMessage = "读取本地同步状态失败：${err.message ?: err.javaClass.simpleName}",
                errorCode = SyncErrorCode.TRANSPORT_ERROR
            )
        }

        // Ensure remote directories exist before listing/uploading
        transport.ensureDirectory(SyncPaths.SHARED_DIR).onFailure { err ->
            return SyncRunResult(
                success = false,
                durationMs = elapsedMs(),
                syncedAtMs = nowMs,
                errorMessage = "无法初始化云端 shared 目录：${err.message ?: "网络异常"}",
                errorCode = SyncErrorCode.TRANSPORT_ERROR
            )
        }
        if (config.scope.includeSameFormFactorLayout) {
            transport.ensureDirectory(SyncPaths.LAYOUT_DIR).onFailure { err ->
                return SyncRunResult(
                    success = false,
                    durationMs = elapsedMs(),
                    syncedAtMs = nowMs,
                    errorMessage = "无法初始化云端 layout 目录：${err.message ?: "网络异常"}",
                    errorCode = SyncErrorCode.TRANSPORT_ERROR
                )
            }
        }

        val sharedFiles = transport.listFiles(SyncPaths.SHARED_DIR).getOrElse { err ->
            return SyncRunResult(
                success = false,
                durationMs = elapsedMs(),
                syncedAtMs = nowMs,
                errorMessage = "列举云端同步目录失败：${err.message ?: "网络异常"}",
                errorCode = SyncErrorCode.TRANSPORT_ERROR
            )
        }

        val ownSharedPath = SyncPaths.sharedSnapshotPath(config.deviceId)
        val skippedCorruptFiles = mutableListOf<String>()
        val remoteSnapshots = mutableListOf<SyncSharedSnapshot>()

        for (file in sharedFiles) {
            val normalizedPath = normalizeListedPath(SyncPaths.SHARED_DIR, file.path)
            if (!SyncPaths.isSharedSnapshotPath(normalizedPath)) continue
            if (normalizedPath == ownSharedPath) continue

            val rawBytesResult = transport.getFile(normalizedPath)
            if (rawBytesResult.isFailure) {
                skippedCorruptFiles.add(normalizedPath)
                continue
            }
            val rawBytes = rawBytesResult.getOrNull() ?: continue
            try {
                val decoded = SyncPayloadCodec.decodeSharedSnapshot(rawBytes, config.passphrase)
                if (SyncPaths.sanitizeDeviceId(decoded.deviceId) == SyncPaths.sanitizeDeviceId(config.deviceId)) {
                    continue
                }
                remoteSnapshots.add(decoded)
            } catch (e: SyncCodecException) {
                if (e.code == SyncErrorCode.AUTH_OR_PASSPHRASE_REQUIRED || e.code == SyncErrorCode.WRONG_PASSPHRASE) {
                    return SyncRunResult(
                        success = false,
                        durationMs = elapsedMs(),
                        syncedAtMs = nowMs,
                        errorMessage = e.message,
                        errorCode = e.code
                    )
                }
                skippedCorruptFiles.add(normalizedPath)
            }
        }

        // Pull same-form-factor layout snapshot only when enabled
        var remoteLayout: SyncLayoutSnapshot? = null
        var layoutReadFailed = false
        val ownLayoutPath = SyncPaths.layoutSnapshotPath(config.formFactor)
        if (config.scope.includeSameFormFactorLayout) {
            val layoutBytesResult = transport.getFile(ownLayoutPath)
            if (layoutBytesResult.isFailure) {
                layoutReadFailed = true
                skippedCorruptFiles.add(ownLayoutPath)
            } else {
                val layoutBytes = layoutBytesResult.getOrNull()
                if (layoutBytes != null) {
                    try {
                        val decodedLayout = SyncPayloadCodec.decodeLayoutSnapshot(layoutBytes, config.passphrase)
                        if (decodedLayout.formFactor == config.formFactor) {
                            remoteLayout = decodedLayout
                        } else {
                            layoutReadFailed = true
                            skippedCorruptFiles.add(ownLayoutPath)
                        }
                    } catch (e: SyncCodecException) {
                        if (e.code == SyncErrorCode.AUTH_OR_PASSPHRASE_REQUIRED || e.code == SyncErrorCode.WRONG_PASSPHRASE) {
                            return SyncRunResult(
                                success = false,
                                durationMs = elapsedMs(),
                                syncedAtMs = nowMs,
                                errorMessage = e.message,
                                errorCode = e.code
                            )
                        }
                        layoutReadFailed = true
                        skippedCorruptFiles.add(ownLayoutPath)
                    }
                }
            }
        }

        // Deterministic merge & apply to local storage
        val rawMergeOutcome = SyncMergeEngine.merge(
            local = localState,
            remotes = remoteSnapshots,
            remoteLayout = remoteLayout,
            config = config,
            nowMs = nowMs
        )
        // If this device is seeding initial settings to an empty cloud (no remote settings snapshot exists),
        // promote initial baseline timestamps (<= 1L) to nowMs so subsequent new devices (initial 1L) pull them.
        val hasRemoteGeneral = remoteSnapshots.any {
            it.generalSettings.isNotEmpty() && it.generalSettingsUpdatedAt > 0L
        }
        val hasRemoteLayout = remoteLayout != null &&
            remoteLayout.layoutSettings.isNotEmpty() &&
            remoteLayout.updatedAt > 0L
        val promotedGeneralTs = if (
            config.scope.includeGeneralSettings &&
            !hasRemoteGeneral &&
            rawMergeOutcome.mergedState.generalSettings.isNotEmpty() &&
            rawMergeOutcome.mergedState.generalSettingsUpdatedAt <= 1L
        ) {
            nowMs
        } else {
            rawMergeOutcome.mergedState.generalSettingsUpdatedAt
        }
        val promotedLayoutTs = if (
            config.scope.includeSameFormFactorLayout &&
            !layoutReadFailed &&
            !hasRemoteLayout &&
            rawMergeOutcome.mergedState.layoutSettings.isNotEmpty() &&
            rawMergeOutcome.mergedState.layoutSettingsUpdatedAt <= 1L
        ) {
            nowMs
        } else {
            rawMergeOutcome.mergedState.layoutSettingsUpdatedAt
        }
        val mergeOutcome = if (
            promotedGeneralTs != rawMergeOutcome.mergedState.generalSettingsUpdatedAt ||
            promotedLayoutTs != rawMergeOutcome.mergedState.layoutSettingsUpdatedAt
        ) {
            rawMergeOutcome.copy(
                mergedState = rawMergeOutcome.mergedState.copy(
                    generalSettingsUpdatedAt = promotedGeneralTs,
                    layoutSettingsUpdatedAt = promotedLayoutTs
                )
            )
        } else {
            rawMergeOutcome
        }
        runCatching { onBeforeApply?.invoke(localState, mergeOutcome) }.onFailure { err ->
            return SyncRunResult(
                success = false,
                remoteSnapshotsMerged = remoteSnapshots.size,
                skippedCorruptFiles = skippedCorruptFiles.toList(),
                durationMs = elapsedMs(),
                syncedAtMs = nowMs,
                errorMessage = "同步前本地快照留档失败：${err.message ?: err.javaClass.simpleName}",
                errorCode = SyncErrorCode.TRANSPORT_ERROR
            )
        }
        runCatching { localStateApplier(mergeOutcome.mergedState) }.onFailure { err ->
            return SyncRunResult(
                success = false,
                remoteSnapshotsMerged = remoteSnapshots.size,
                skippedCorruptFiles = skippedCorruptFiles.toList(),
                durationMs = elapsedMs(),
                syncedAtMs = nowMs,
                errorMessage = "应用合并结果到本地失败：${err.message ?: err.javaClass.simpleName}",
                errorCode = SyncErrorCode.TRANSPORT_ERROR
            )
        }

        // Upload ONLY this device's own shared snapshot
        val ownSnapshot = buildOutgoingSharedSnapshot(mergeOutcome.mergedState, config, nowMs)
        val encodedShared = SyncPayloadCodec.encodeSharedSnapshot(ownSnapshot, config.passphrase)
        transport.putFile(ownSharedPath, encodedShared).onFailure { err ->
            return SyncRunResult(
                success = false,
                remoteSnapshotsMerged = remoteSnapshots.size,
                wordsAdded = mergeOutcome.wordsAdded,
                wordsUpdated = mergeOutcome.wordsUpdated,
                wordsDeleted = mergeOutcome.wordsDeleted,
                learnedWordsMerged = mergeOutcome.learnedWordsMerged,
                bigramsMerged = mergeOutcome.bigramsMerged,
                symbolsAdded = mergeOutcome.symbolsAdded,
                symbolsUpdated = mergeOutcome.symbolsUpdated,
                symbolsDeleted = mergeOutcome.symbolsDeleted,
                generalSettingsApplied = mergeOutcome.generalSettingsApplied,
                layoutApplied = mergeOutcome.layoutApplied,
                skippedCorruptFiles = skippedCorruptFiles.toList(),
                durationMs = elapsedMs(),
                syncedAtMs = nowMs,
                errorMessage = "上传本机同步快照失败：${err.message ?: "网络异常"}",
                errorCode = SyncErrorCode.TRANSPORT_ERROR
            )
        }

        // Optionally upload same-form-factor layout snapshot when local has newer layout settings
        var layoutUploaded = false
        if (config.scope.includeSameFormFactorLayout && !layoutReadFailed) {
            val sanitizedLayout = SyncSettingsSanitizer.sanitizeLayoutSettings(mergeOutcome.mergedState.layoutSettings)
            val localLayoutTs = mergeOutcome.mergedState.layoutSettingsUpdatedAt
            val shouldUploadLayout = sanitizedLayout.isNotEmpty() &&
                (remoteLayout == null || localLayoutTs > remoteLayout.updatedAt)
            if (shouldUploadLayout) {
                val layoutSnapshot = SyncLayoutSnapshot(
                    deviceId = config.deviceId,
                    deviceName = config.deviceName,
                    formFactor = config.formFactor,
                    updatedAt = if (localLayoutTs > 0L) localLayoutTs else nowMs,
                    layoutSettings = sanitizedLayout
                )
                val encodedLayout = SyncPayloadCodec.encodeLayoutSnapshot(layoutSnapshot, config.passphrase)
                transport.putFile(ownLayoutPath, encodedLayout).onFailure { err ->
                    return SyncRunResult(
                        success = false,
                        remoteSnapshotsMerged = remoteSnapshots.size,
                        wordsAdded = mergeOutcome.wordsAdded,
                        wordsUpdated = mergeOutcome.wordsUpdated,
                        wordsDeleted = mergeOutcome.wordsDeleted,
                        learnedWordsMerged = mergeOutcome.learnedWordsMerged,
                        bigramsMerged = mergeOutcome.bigramsMerged,
                        symbolsAdded = mergeOutcome.symbolsAdded,
                        symbolsUpdated = mergeOutcome.symbolsUpdated,
                        symbolsDeleted = mergeOutcome.symbolsDeleted,
                        generalSettingsApplied = mergeOutcome.generalSettingsApplied,
                        layoutApplied = mergeOutcome.layoutApplied,
                        skippedCorruptFiles = skippedCorruptFiles.toList(),
                        durationMs = elapsedMs(),
                        syncedAtMs = nowMs,
                        errorMessage = "上传同形态布局快照失败：${err.message ?: "网络异常"}",
                        errorCode = SyncErrorCode.TRANSPORT_ERROR
                    )
                }
                layoutUploaded = true
            }
        }

        // Update lightweight manifest.json
        val updatedManifest = updateManifest(transport, remoteSnapshots, config, nowMs)
        val discoveredDevices = updatedManifest.devices.size

        return SyncRunResult(
            success = true,
            discoveredDevices = discoveredDevices,
            remoteSnapshotsMerged = remoteSnapshots.size,
            wordsAdded = mergeOutcome.wordsAdded,
            wordsUpdated = mergeOutcome.wordsUpdated,
            wordsDeleted = mergeOutcome.wordsDeleted,
            learnedWordsMerged = mergeOutcome.learnedWordsMerged,
            bigramsMerged = mergeOutcome.bigramsMerged,
            symbolsAdded = mergeOutcome.symbolsAdded,
            symbolsUpdated = mergeOutcome.symbolsUpdated,
            symbolsDeleted = mergeOutcome.symbolsDeleted,
            generalSettingsApplied = mergeOutcome.generalSettingsApplied,
            layoutApplied = mergeOutcome.layoutApplied,
            layoutUploaded = layoutUploaded,
            skippedCorruptFiles = skippedCorruptFiles.toList(),
            durationMs = elapsedMs(),
            syncedAtMs = nowMs,
            errorMessage = if (skippedCorruptFiles.isNotEmpty()) {
                "已跳过 ${skippedCorruptFiles.size} 个损坏或读取失败的远端文件"
            } else {
                null
            },
            errorCode = SyncErrorCode.NONE
        )
    }

    private fun normalizeListedPath(parentDir: String, rawPath: String): String {
        val norm = SyncPaths.normalizeRelativePath(rawPath)
        return if ('/' in norm) norm else "$parentDir/$norm"
    }

    private fun buildOutgoingSharedSnapshot(
        state: SyncLocalState,
        config: SyncConfig,
        nowMs: Long
    ): SyncSharedSnapshot {
        val scope = config.scope
        return SyncSharedSnapshot(
            deviceId = config.deviceId,
            deviceName = config.deviceName,
            formFactor = config.formFactor,
            updatedAt = nowMs,
            customWords = if (scope.includeCustomWords) state.customWords else emptyList(),
            learnedWords = if (scope.includeLearningHabits) state.learnedWords else emptyList(),
            userBigrams = if (scope.includeLearningHabits) state.userBigrams else emptyList(),
            symbolUsage = if (scope.includeLearningHabits) state.symbolUsage else emptyList(),
            customNextWordRules = if (scope.includeLearningHabits) state.customNextWordRules else emptyMap(),
            customPersonNames = if (scope.includeLearningHabits) state.customPersonNames else emptyList(),
            customKaomojis = if (scope.includeSymbolsAndKaomoji) state.customKaomojis else emptyList(),
            hiddenKaomojis = if (scope.includeSymbolsAndKaomoji) state.hiddenKaomojis else emptySet(),
            customEmojis = if (scope.includeSymbolsAndKaomoji) state.customEmojis else emptyList(),
            hiddenEmojis = if (scope.includeSymbolsAndKaomoji) state.hiddenEmojis else emptySet(),
            customSymbols = if (scope.includeSymbolsAndKaomoji) state.customSymbols else emptyList(),
            hiddenSymbols = if (scope.includeSymbolsAndKaomoji) state.hiddenSymbols else emptySet(),
            customVGroups = if (scope.includeSymbolsAndKaomoji) state.customVGroups else emptyList(),
            hiddenSymbolLww = if (scope.includeSymbolsAndKaomoji) state.hiddenSymbolLww else emptyMap(),
            generalSettings = if (scope.includeGeneralSettings) {
                SyncSettingsSanitizer.sanitizeGeneralSettings(state.generalSettings)
            } else {
                emptyMap()
            },
            generalSettingsUpdatedAt = if (scope.includeGeneralSettings) state.generalSettingsUpdatedAt else 0L,
            deletedWords = if (scope.includeCustomWords || scope.includeLearningHabits) state.deletedWords else emptyMap(),
            deletedSymbols = if (scope.includeSymbolsAndKaomoji) state.deletedSymbols else emptyMap()
        )
    }

    private suspend fun updateManifest(
        transport: SyncTransport,
        remoteSnapshots: List<SyncSharedSnapshot>,
        config: SyncConfig,
        nowMs: Long
    ): SyncManifest {
        val existingManifest = transport.getFile(SyncPaths.MANIFEST_PATH)
            .getOrNull()
            ?.let { bytes -> runCatching { SyncPayloadCodec.decodeManifest(bytes) }.getOrNull() }
            ?: SyncManifest()

        val deviceMap = LinkedHashMap<String, SyncManifestDevice>()
        for (d in existingManifest.devices) {
            deviceMap[d.deviceId] = d
        }
        for (snap in remoteSnapshots) {
            val prev = deviceMap[snap.deviceId]
            if (prev == null || snap.updatedAt >= prev.lastSyncedAt) {
                deviceMap[snap.deviceId] = SyncManifestDevice(
                    deviceId = snap.deviceId,
                    deviceName = snap.deviceName,
                    formFactor = snap.formFactor,
                    lastSyncedAt = snap.updatedAt
                )
            }
        }
        deviceMap[config.deviceId] = SyncManifestDevice(
            deviceId = config.deviceId,
            deviceName = config.deviceName,
            formFactor = config.formFactor,
            lastSyncedAt = nowMs
        )
        val updated = SyncManifest(
            schemaVersion = SyncManifest.CURRENT_SCHEMA_VERSION,
            updatedAt = nowMs,
            devices = deviceMap.values.sortedBy { it.deviceId }
        )
        transport.putFile(SyncPaths.MANIFEST_PATH, SyncPayloadCodec.encodeManifest(updated))
        return updated
    }
}
