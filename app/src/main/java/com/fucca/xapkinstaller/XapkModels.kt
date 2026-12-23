package com.fucca.xapkinstaller

import android.graphics.Bitmap
import java.io.File

data class SplitApkEntry(
    val zipEntryName: String,
    val id: String,
    val sizeBytes: Long
)

data class ObbEntry(
    val zipEntryName: String,
    val installLocation: String,
    val sizeBytes: Long
)

data class XapkInfo(
    val archiveFile: File,
    val displayFileName: String,
    val appName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: String,
    val totalSizeBytes: Long,
    val icon: Bitmap?,
    val splitApks: List<SplitApkEntry>,
    val obbEntries: List<ObbEntry>,
    val hasManifestJson: Boolean
)

sealed class InstallEvent {
    data class PendingUserAction(val statusMessage: String?) : InstallEvent()
    data object Success : InstallEvent()
    data class Error(val statusCode: Int, val message: String) : InstallEvent()
}
