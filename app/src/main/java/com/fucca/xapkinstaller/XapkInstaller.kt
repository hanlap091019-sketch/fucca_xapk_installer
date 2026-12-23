package com.fucca.xapkinstaller

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

object XapkInstaller {

    private const val BUFFER_SIZE = 64 * 1024

    /**
     * Streams all split APKs inside the XAPK archive into a single PackageInstaller session
     * and commits it so Android shows the native install confirmation dialog.
     */
    suspend fun installXapk(
        context: Context,
        info: XapkInfo,
        onProgress: (stepText: String, percent: Int) -> Unit
    ): String? = withContext(Dispatchers.IO) {
        val packageInstaller = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (info.packageName.isNotBlank() && !info.packageName.startsWith("Không rõ")) {
            params.setAppPackageName(info.packageName)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }

        val sessionId = packageInstaller.createSession(params)
        val session = packageInstaller.openSession(sessionId)

        var obbWarning: String? = null

        try {
            // Optional best-effort OBB extraction (works on Android 10 and below if permitted)
            if (info.obbEntries.isNotEmpty()) {
                onProgress("Đang kiểm tra tệp OBB...", 5)
                obbWarning = tryExtractObb(info)
            }

            ZipFile(info.archiveFile).use { zip ->
                val totalApkBytes = info.splitApks.sumOf { it.sizeBytes }.coerceAtLeast(1L)
                var writtenBytes = 0L

                info.splitApks.forEachIndexed { index, split ->
                    val entry = zip.getEntry(split.zipEntryName)
                        ?: throw IllegalStateException("Không tìm thấy ${split.zipEntryName} trong gói.")

                    val safeSessionName = "split_${index}_${split.id.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.apk"
                    val expectedSize = if (entry.size > 0) entry.size else -1L

                    onProgress(
                        "Đang nạp APK (${index + 1}/${info.splitApks.size}): ${split.zipEntryName.substringAfterLast('/')}",
                        ((writtenBytes * 90) / totalApkBytes).toInt().coerceIn(5, 90)
                    )

                    zip.getInputStream(entry).use { inStream ->
                        session.openWrite(safeSessionName, 0, expectedSize).use { outStream ->
                            val buffer = ByteArray(BUFFER_SIZE)
                            var read: Int
                            while (inStream.read(buffer).also { read = it } != -1) {
                                outStream.write(buffer, 0, read)
                                writtenBytes += read
                                val pct = ((writtenBytes * 90) / totalApkBytes).toInt().coerceIn(5, 92)
                                onProgress(
                                    "Đang nạp APK (${index + 1}/${info.splitApks.size}): ${split.zipEntryName.substringAfterLast('/')}",
                                    pct
                                )
                            }
                            session.fsync(outStream)
                        }
                    }
                }
            }

            onProgress("Đang chờ xác nhận từ hệ thống Android...", 96)

            val intent = Intent(context, InstallResultReceiver::class.java).apply {
                action = "com.fucca.xapkinstaller.INSTALL_COMPLETE"
            }
            val pendingIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_MUTABLE
                } else {
                    0
                }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                sessionId,
                intent,
                pendingIntentFlags
            )

            InstallResultReceiver.clearPendingEvent()
            session.commit(pendingIntent.intentSender)
            obbWarning
        } catch (t: Throwable) {
            runCatching { session.abandon() }
            throw t
        } finally {
            runCatching { session.close() }
        }
    }

    private fun tryExtractObb(info: XapkInfo): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return "Gói có chứa ${info.obbEntries.size} tệp OBB. Trên Android 11+, quyền ghi trực tiếp vào Android/obb bị hạn chế bởi hệ thống. Bạn có thể cần chép OBB thủ công bằng trình quản lý tệp (ví dụ ZArchiver)."
        }

        return try {
            val externalRoot = Environment.getExternalStorageDirectory()
            ZipFile(info.archiveFile).use { zip ->
                for (obb in info.obbEntries) {
                    val entry = zip.getEntry(obb.zipEntryName) ?: continue
                    val targetFile = File(externalRoot, obb.installLocation.trimStart('/'))
                    targetFile.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { inStream ->
                        FileOutputStream(targetFile).use { outStream ->
                            inStream.copyTo(outStream, BUFFER_SIZE)
                        }
                    }
                }
            }
            null
        } catch (e: Exception) {
            "Không thể tự động giải nén OBB: ${e.message}. Bạn có thể cần cấp quyền bộ nhớ hoặc chép OBB thủ công."
        }
    }
}
