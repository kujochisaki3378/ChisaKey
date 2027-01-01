package com.padkeyext.data.sync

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
    val knownDevices: List<SyncManifestDevice> = emptyList(),
    val rollbackSnapshots: List<SyncRollbackEntry> = emptyList()
) {
    companion object {
        const val DEFAULT_REMOTE_DIR = "ChisaKeySync"
    }
}
