package com.fucca.xapkinstaller

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

class InstallResultReceiver : BroadcastReceiver() {

    companion object {
        @Volatile
        private var listener: ((InstallEvent) -> Unit)? = null

        @Volatile
        private var pendingEvent: InstallEvent? = null

        fun setListener(callback: ((InstallEvent) -> Unit)?) {
            listener = callback
            if (callback != null) {
                val event = pendingEvent
                if (event != null) {
                    pendingEvent = null
                    callback(event)
                }
            }
        }

        fun clearPendingEvent() {
            pendingEvent = null
        }

        private fun dispatch(event: InstallEvent) {
            val currentListener = listener
            if (currentListener != null) {
                currentListener(event)
            } else {
                // Only buffer terminal events or latest pending action so it can be delivered on resume
                pendingEvent = event
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(
            PackageInstaller.EXTRA_STATUS,
            PackageInstaller.STATUS_FAILURE
        )
        val rawMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }

                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(confirmIntent)
                }
                dispatch(InstallEvent.PendingUserAction(rawMessage))
            }

            PackageInstaller.STATUS_SUCCESS -> {
                dispatch(InstallEvent.Success)
            }

            else -> {
                val friendlyMessage = mapErrorMessage(status, rawMessage)
                dispatch(InstallEvent.Error(status, friendlyMessage))
            }
        }
    }

    private fun mapErrorMessage(status: Int, rawMessage: String?): String {
        val base = when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                "Người dùng đã hủy cài đặt."
            PackageInstaller.STATUS_FAILURE_BLOCKED ->
                "Quá trình cài đặt bị chặn bởi hệ thống hoặc bảo mật thiết bị."
            PackageInstaller.STATUS_FAILURE_CONFLICT ->
                "Xung đột chữ ký hoặc gói đã tồn tại với phiên bản khác. Hãy gỡ bản cũ trước."
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                "Gói ứng dụng không tương thích với thiết bị này (kiến trúc CPU hoặc phiên bản Android)."
            PackageInstaller.STATUS_FAILURE_INVALID ->
                "Tệp APK bên trong không hợp lệ hoặc bị hỏng."
            PackageInstaller.STATUS_FAILURE_STORAGE ->
                "Không đủ dung lượng bộ nhớ để cài đặt."
            else ->
                "Cài đặt thất bại (mã lỗi: $status)."
        }

        return if (!rawMessage.isNullOrBlank()) "$base\nChi tiết: $rawMessage" else base
    }
}
