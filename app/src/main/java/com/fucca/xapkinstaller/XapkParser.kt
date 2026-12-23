package com.fucca.xapkinstaller

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

object XapkParser {

    private const val CACHE_DIR_NAME = "xapk_cache"
    private const val BUFFER_SIZE = 64 * 1024

    fun getCacheDir(context: Context): File {
        val dir = File(context.cacheDir, CACHE_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun clearCache(context: Context) {
        val dir = File(context.cacheDir, CACHE_DIR_NAME)
        if (dir.exists()) {
            dir.listFiles()?.forEach { it.deleteRecursively() }
        }
    }

    fun getDisplayName(context: Context, uri: Uri): String {
        var name: String? = null
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            name = cursor.getString(idx)
                        }
                    }
                }
        }
        return name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "package.xapk"
    }

    suspend fun copyAndParse(
        context: Context,
        uri: Uri,
        onCopyProgress: (bytesCopied: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): XapkInfo = withContext(Dispatchers.IO) {
        clearCache(context)

        val displayName = getDisplayName(context, uri)
        val totalSize = queryFileSize(context, uri)
        val targetFile = File(getCacheDir(context), "selected_package.zip")

        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Không thể mở tệp đã chọn.")

        input.use { inStream ->
            FileOutputStream(targetFile).use { outStream ->
                val buffer = ByteArray(BUFFER_SIZE)
                var copied = 0L
                var read: Int
                var lastReport = 0L
                while (inStream.read(buffer).also { read = it } != -1) {
                    outStream.write(buffer, 0, read)
                    copied += read
                    if (copied - lastReport >= 512 * 1024 || copied == totalSize) {
                        onCopyProgress(copied, totalSize)
                        lastReport = copied
                    }
                }
                onCopyProgress(copied, if (totalSize > 0) totalSize else copied)
            }
        }

        parseArchive(targetFile, displayName)
    }

    private fun queryFileSize(context: Context, uri: Uri): Long {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (idx >= 0 && !cursor.isNull(idx)) {
                            return cursor.getLong(idx)
                        }
                    }
                }
        }
        return -1L
    }

    private fun parseArchive(archiveFile: File, displayFileName: String): XapkInfo {
        ZipFile(archiveFile).use { zip ->
            val manifestEntry = zip.getEntry("manifest.json")
            val hasManifest = manifestEntry != null

            var appName = displayFileName.substringBeforeLast('.')
            var packageName = "Không rõ (sẽ lấy từ APK)"
            var versionName = "-"
            var versionCode = "-"
            var declaredTotalSize = archiveFile.length()
            val declaredSplits = mutableListOf<SplitApkEntry>()
            val obbEntries = mutableListOf<ObbEntry>()
            var icon: Bitmap? = null

            if (manifestEntry != null) {
                val jsonText = zip.getInputStream(manifestEntry).bufferedReader().use { it.readText() }
                val json = JSONObject(jsonText)

                appName = json.optString("name", appName).ifBlank { appName }
                packageName = json.optString("package_name", packageName).ifBlank { packageName }
                versionName = json.optString("version_name", "-").ifBlank { "-" }
                versionCode = json.optString("version_code", "-").ifBlank { "-" }
                val sizeVal = json.optLong("total_size", -1L)
                if (sizeVal > 0L) declaredTotalSize = sizeVal

                val splitsArray = json.optJSONArray("split_apks")
                if (splitsArray != null) {
                    for (i in 0 until splitsArray.length()) {
                        val obj = splitsArray.optJSONObject(i) ?: continue
                        val fileName = obj.optString("file")
                        if (fileName.isNotBlank()) {
                            val id = obj.optString("id", fileName.substringBeforeLast('.'))
                            val entry = zip.getEntry(fileName)
                            if (entry != null) {
                                declaredSplits.add(
                                    SplitApkEntry(
                                        zipEntryName = fileName,
                                        id = id,
                                        sizeBytes = entry.size.coerceAtLeast(0L)
                                    )
                                )
                            }
                        }
                    }
                }

                val expansionsArray = json.optJSONArray("expansions")
                if (expansionsArray != null) {
                    for (i in 0 until expansionsArray.length()) {
                        val obj = expansionsArray.optJSONObject(i) ?: continue
                        val fileName = obj.optString("file")
                        val installLocation = obj.optString("install_path")
                        if (fileName.isNotBlank() && installLocation.isNotBlank()) {
                            val entry = zip.getEntry(fileName)
                            if (entry != null) {
                                obbEntries.add(
                                    ObbEntry(
                                        zipEntryName = fileName,
                                        installLocation = installLocation,
                                        sizeBytes = entry.size.coerceAtLeast(0L)
                                    )
                                )
                            }
                        }
                    }
                }
            }

            // Fallback: scan all .apk entries inside the archive if manifest.json didn't list them
            val finalSplits = if (declaredSplits.isNotEmpty()) {
                declaredSplits
            } else {
                val scanned = mutableListOf<SplitApkEntry>()
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)) {
                        scanned.add(
                            SplitApkEntry(
                                zipEntryName = entry.name,
                                id = entry.name.substringAfterLast('/').substringBeforeLast('.'),
                                sizeBytes = entry.size.coerceAtLeast(0L)
                            )
                        )
                    }
                }
                scanned
            }

            // Fallback scan for OBB files if not listed in manifest.json
            if (obbEntries.isEmpty()) {
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (!entry.isDirectory && entry.name.endsWith(".obb", ignoreCase = true)) {
                        obbEntries.add(
                            ObbEntry(
                                zipEntryName = entry.name,
                                installLocation = entry.name,
                                sizeBytes = entry.size.coerceAtLeast(0L)
                            )
                        )
                    }
                }
            }

            if (finalSplits.isEmpty()) {
                throw IllegalArgumentException("Không tìm thấy tệp APK nào bên trong gói này.")
            }

            // Extract icon.png if available
            val iconEntry = zip.getEntry("icon.png") ?: zip.getEntry("icon.jpg")
            if (iconEntry != null) {
                icon = runCatching {
                    zip.getInputStream(iconEntry).use { BitmapFactory.decodeStream(it) }
                }.getOrNull()
            }

            return XapkInfo(
                archiveFile = archiveFile,
                displayFileName = displayFileName,
                appName = appName,
                packageName = packageName,
                versionName = versionName,
                versionCode = versionCode,
                totalSizeBytes = declaredTotalSize,
                icon = icon,
                splitApks = finalSplits,
                obbEntries = obbEntries,
                hasManifestJson = hasManifest
            )
        }
    }

    fun formatSize(bytes: Long): String {
        if (bytes < 0) return "Không rõ"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format("%.2f GB", bytes / gb)
            bytes >= mb -> String.format("%.2f MB", bytes / mb)
            bytes >= kb -> String.format("%.1f KB", bytes / kb)
            else -> "$bytes B"
        }
    }
}
