package com.padkeyext.data.pinyin

data class ExternalLmPackSpec(
    val id: String,
    val title: String,
    val badge: String,
    val description: String,
    val fileName: String,
    val url: String,
    val approxBytes: Long,
    val minFreeSpaceBytes: Long,
    val expectedSha256: String = ""
)

data class ExternalGramState(
    val installed: Boolean = false,
    val enabled: Boolean = false,
    val installedPackId: String = "",
    val displayName: String = "",
    val fileSizeBytes: Long = 0L,
    val entryCount: Int = 0,
    val isBusy: Boolean = false,
    val busyPackId: String = "",
    val busyAction: String = "",
    val progressBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val partialPackId: String = "",
    val partialBytes: Long = 0L,
    val statusMessage: String = ""
)
