package com.fucca.xapkinstaller

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.fucca.xapkinstaller.databinding.ActivityMainBinding
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var currentXapk: XapkInfo? = null
    private var isBusy = false

    private val pickFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            handleSelectedUri(uri)
        }
    }

    private val unknownSourcesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updatePermissionBanner()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupListeners()
        updatePermissionBanner()
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        updatePermissionBanner()
        InstallResultReceiver.setListener { event ->
            runOnUiThread { onInstallEvent(event) }
        }
    }

    override fun onPause() {
        super.onPause()
        InstallResultReceiver.setListener(null)
    }

    private fun setupListeners() {
        binding.btnPickFile.setOnClickListener { openFilePicker() }
        binding.btnChangeFile.setOnClickListener { openFilePicker() }
        binding.btnGrantPermission.setOnClickListener { openUnknownSourcesSettings() }

        binding.btnInstall.setOnClickListener {
            val info = currentXapk ?: return@setOnClickListener
            if (isBusy) return@setOnClickListener

            if (!canInstallPackages()) {
                showStatus(
                    "Vui lòng cấp quyền cài đặt ứng dụng không rõ nguồn gốc trước.",
                    StatusType.WARNING
                )
                openUnknownSourcesSettings()
                return@setOnClickListener
            }

            startInstall(info)
        }

        binding.btnClearCache.setOnClickListener {
            if (isBusy) return@setOnClickListener
            XapkParser.clearCache(this)
            currentXapk = null
            binding.cardPackageInfo.visibility = View.GONE
            binding.cardEmpty.visibility = View.VISIBLE
            binding.cardProgress.visibility = View.GONE
            showStatus("Đã xóa bộ nhớ đệm tạm thời.", StatusType.INFO)
        }
    }

    private fun openFilePicker() {
        if (isBusy) return
        pickFileLauncher.launch(arrayOf("*/*"))
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            val uri = intent.data ?: return
            handleSelectedUri(uri)
        }
    }

    private fun handleSelectedUri(uri: Uri) {
        isBusy = true
        setButtonsEnabled(false)
        binding.cardStatus.visibility = View.GONE
        binding.cardProgress.visibility = View.VISIBLE
        binding.progressBar.isIndeterminate = false
        binding.progressBar.progress = 0
        binding.tvProgressText.text = "Đang đọc tệp..."

        lifecycleScope.launch {
            try {
                val info = XapkParser.copyAndParse(this@MainActivity, uri) { copied, total ->
                    runOnUiThread {
                        if (total > 0) {
                            val pct = ((copied * 100) / total).toInt().coerceIn(0, 100)
                            binding.progressBar.isIndeterminate = false
                            binding.progressBar.progress = pct
                            binding.tvProgressText.text = "Đang nạp tệp: ${XapkParser.formatSize(copied)} / ${XapkParser.formatSize(total)}"
                        } else {
                            binding.progressBar.isIndeterminate = true
                            binding.tvProgressText.text = "Đang nạp tệp: ${XapkParser.formatSize(copied)}"
                        }
                    }
                }

                currentXapk = info
                displayPackageInfo(info)
                binding.cardProgress.visibility = View.GONE

                if (info.obbEntries.isNotEmpty()) {
                    showStatus(
                        "Gói có kèm ${info.obbEntries.size} tệp OBB. Trên Android 11+, bạn có thể cần chép OBB thủ công vào Android/obb/${info.packageName}.",
                        StatusType.WARNING
                    )
                }
            } catch (e: Exception) {
                binding.cardProgress.visibility = View.GONE
                showStatus("Không thể đọc gói: ${e.message ?: "Lỗi không xác định"}", StatusType.ERROR)
            } finally {
                isBusy = false
                setButtonsEnabled(true)
            }
        }
    }

    private fun displayPackageInfo(info: XapkInfo) {
        binding.cardEmpty.visibility = View.GONE
        binding.cardPackageInfo.visibility = View.VISIBLE

        binding.tvAppName.text = info.appName
        binding.tvPackageName.text = info.packageName

        if (info.icon != null) {
            binding.ivAppIcon.setImageBitmap(info.icon)
            binding.ivAppIcon.setPadding(0, 0, 0, 0)
        } else {
            binding.ivAppIcon.setImageResource(R.drawable.ic_app_logo)
            binding.ivAppIcon.setPadding(8, 8, 8, 8)
        }

        val details = buildString {
            append("• Tệp: ${info.displayFileName}\n")
            append("• Phiên bản: ${info.versionName} (${info.versionCode})\n")
            append("• Dung lượng: ${XapkParser.formatSize(info.totalSizeBytes)}\n")
            append("• Số tệp APK: ${info.splitApks.size} tệp\n")
            append("• Số tệp OBB: ${info.obbEntries.size} tệp")
            if (!info.hasManifestJson) {
                append("\n• Ghi chú: Không có manifest.json (chế độ quét Split APK tự động)")
            }
        }
        binding.tvMetaDetails.text = details

        val splitText = buildString {
            info.splitApks.take(12).forEach { split ->
                append("${split.zipEntryName.substringAfterLast('/')}  (${XapkParser.formatSize(split.sizeBytes)})\n")
            }
            if (info.splitApks.size > 12) {
                append("... và ${info.splitApks.size - 12} tệp khác")
            }
        }.trimEnd()
        binding.tvSplitList.text = splitText
    }

    private fun startInstall(info: XapkInfo) {
        isBusy = true
        setButtonsEnabled(false)
        binding.cardStatus.visibility = View.GONE
        binding.cardProgress.visibility = View.VISIBLE
        binding.progressBar.isIndeterminate = false
        binding.progressBar.progress = 2
        binding.tvProgressText.text = "Đang khởi tạo phiên cài đặt..."

        lifecycleScope.launch {
            try {
                val obbWarning = XapkInstaller.installXapk(this@MainActivity, info) { text, pct ->
                    runOnUiThread {
                        binding.tvProgressText.text = text
                        binding.progressBar.progress = pct
                    }
                }

                if (obbWarning != null) {
                    showStatus(obbWarning, StatusType.WARNING)
                }
            } catch (e: Exception) {
                isBusy = false
                setButtonsEnabled(true)
                binding.cardProgress.visibility = View.GONE
                showStatus("Lỗi cài đặt: ${e.message ?: "Không xác định"}", StatusType.ERROR)
            }
        }
    }

    private fun onInstallEvent(event: InstallEvent) {
        when (event) {
            is InstallEvent.PendingUserAction -> {
                binding.tvProgressText.text = "Vui lòng bấm \"Cài đặt\" trên hộp thoại của Android..."
                binding.progressBar.isIndeterminate = true
            }

            is InstallEvent.Success -> {
                isBusy = false
                setButtonsEnabled(true)
                binding.cardProgress.visibility = View.GONE
                showStatus("Cài đặt hoàn tất! Ứng dụng đã sẵn sàng trên thiết bị.", StatusType.SUCCESS)
            }

            is InstallEvent.Error -> {
                isBusy = false
                setButtonsEnabled(true)
                binding.cardProgress.visibility = View.GONE
                showStatus(event.message, StatusType.ERROR)
            }
        }
    }

    private fun setButtonsEnabled(enabled: Boolean) {
        binding.btnPickFile.isEnabled = enabled
        binding.btnChangeFile.isEnabled = enabled
        binding.btnInstall.isEnabled = enabled
        binding.btnClearCache.isEnabled = enabled
    }

    private fun canInstallPackages(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    private fun updatePermissionBanner() {
        binding.cardPermission.visibility = if (canInstallPackages()) View.GONE else View.VISIBLE
    }

    private fun openUnknownSourcesSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:$packageName")
            }
            unknownSourcesLauncher.launch(intent)
        }
    }

    private enum class StatusType { INFO, SUCCESS, WARNING, ERROR }

    private fun showStatus(message: String, type: StatusType) {
        binding.cardStatus.visibility = View.VISIBLE
        binding.tvStatusMessage.text = message

        val (bgRes, textRes) = when (type) {
            StatusType.SUCCESS -> R.color.success_bg to R.color.success_text
            StatusType.WARNING -> R.color.warning_bg to R.color.warning_text
            StatusType.ERROR -> R.color.error_bg to R.color.error_text
            StatusType.INFO -> R.color.primary_container to R.color.on_primary_container
        }

        binding.cardStatus.setCardBackgroundColor(ContextCompat.getColor(this, bgRes))
        binding.tvStatusMessage.setTextColor(ContextCompat.getColor(this, textRes))
    }
}
