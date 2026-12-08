package com.hardycheng.floatingsub

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.hardycheng.floatingsub.databinding.ActivityMainBinding
import java.io.ByteArrayOutputStream

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private val prefs by lazy { SubtitlePrefs(this) }

    private val openDocument = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data ?: return@registerForActivityResult
        persist(uri)
        storeIfReadable(uri)
    }

    private val requestNotifications = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        refreshStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.statusVersion.text = installedVersionName()
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        binding.buttonOverlay.setOnClickListener { openOverlaySettings() }
        binding.buttonListener.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        binding.buttonNotifications.setOnClickListener { askNotifications() }
        binding.buttonImport.setOnClickListener { launchImport() }
        binding.buttonStart.setOnClickListener { nextStep() }
        binding.buttonStop.setOnClickListener {
            stopService(Intent(this, OverlayService::class.java))
        }
        handleShare(intent)
    }

    private fun installedVersionName(): String {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
        }
        return info.versionName.orEmpty()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
    }

    private val overlayChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshStatus()
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(OverlayService.ACTION_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(overlayChanged, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(overlayChanged, filter)
        }
    }

    override fun onStop() {
        unregisterReceiver(overlayChanged)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        val hasFile = !prefs.uri.isNullOrBlank()
        val overlayOn = Settings.canDrawOverlays(this)
        val notificationsOn = notificationsGranted()
        val listenerOn = listenerEnabled()
        val step = when {
            !hasFile -> R.string.step_import
            !overlayOn -> R.string.step_overlay
            !notificationsOn -> R.string.step_notification
            else -> R.string.step_ready
        }
        binding.statusFile.text = getString(if (OverlayService.running) R.string.overlay_running else step)
        val readyToStart = hasFile && overlayOn && notificationsOn
        if (OverlayService.running && readyToStart) {
            binding.buttonStart.setBackgroundResource(R.drawable.btn_outline)
            binding.buttonStart.setTextColor(getColor(R.color.text_meta))
        } else if (readyToStart) {
            binding.buttonStart.setBackgroundResource(R.drawable.btn_primary)
            binding.buttonStart.setTextColor(getColor(R.color.page))
        }
        binding.buttonStart.text = getString(
            when {
                !hasFile -> R.string.import_srt
                !overlayOn -> R.string.open_overlay_settings
                !notificationsOn -> R.string.request_notifications
                else -> R.string.start_service
            }
        )
        binding.buttonImport.visibility = if (hasFile) android.view.View.VISIBLE else android.view.View.GONE
        binding.statusSync.text = getString(if (listenerOn) R.string.sync_on else R.string.sync_need_access)
    }

    private fun nextStep() {
        when {
            prefs.uri.isNullOrBlank() -> launchImport()
            !Settings.canDrawOverlays(this) -> openOverlaySettings()
            !notificationsGranted() -> askNotifications()
            else -> startOverlay()
        }
    }

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun launchImport() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("application/x-subrip", "text/plain", "application/octet-stream")
            )
            putExtra(
                DocumentsContract.EXTRA_INITIAL_URI,
                android.net.Uri.parse("content://com.android.externalstorage.documents/document/primary:Download")
            )
        }
        openDocument.launch(intent)
    }

    private fun startOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            toast(getString(R.string.error_need_overlay))
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted()) {
            toast(getString(R.string.error_need_notification))
            return
        }
        val uriText = prefs.uri
        if (uriText.isNullOrBlank()) {
            toast(getString(R.string.error_no_subtitle))
            return
        }
        try {
            SrtParser.parse(readBytes(Uri.parse(uriText)))
        } catch (error: Exception) {
            Log.e(TAG, error.message ?: "read failed")
            binding.statusError.text = messageFor(error)
            return
        }
        binding.statusError.text = ""
        ContextCompat.startForegroundService(this, Intent(this, OverlayService::class.java))
        binding.statusFile.text = getString(R.string.overlay_running)
    }

    private fun handleShare(source: Intent?) {
        val uri = when (source?.action) {
            Intent.ACTION_VIEW -> source.data
            Intent.ACTION_SEND -> streamUri(source)
            else -> null
        } ?: return
        persist(uri)
        storeIfReadable(uri)
    }

    private fun storeIfReadable(uri: Uri) {
        try {
            SrtParser.parse(readBytes(uri))
            prefs.uri = uri.toString()
            binding.statusError.text = ""
            refreshStatus()
        } catch (error: Exception) {
            Log.e(TAG, error.message ?: "import failed")
            binding.statusError.text = messageFor(error)
        }
    }

    private fun persist(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (error: SecurityException) {
            Log.e(TAG, error.message ?: "persist permission failed")
        }
    }

    private fun readBytes(uri: Uri): ByteArray {
        contentResolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
            val length = descriptor.length
            if (length > SrtParser.MAX_BYTES) {
                throw SrtTooLargeException("file too large")
            }
        }
        val input = contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("unreadable subtitle")
        return input.use { stream ->
            val output = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            var total = 0
            while (true) {
                val count = stream.read(chunk)
                if (count < 0) {
                    break
                }
                total += count
                if (total > SrtParser.MAX_BYTES) {
                    throw SrtTooLargeException("file too large")
                }
                output.write(chunk, 0, count)
            }
            output.toByteArray()
        }
    }

    private fun listenerEnabled(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?: return false
        val component = ComponentName(this, MediaSyncService::class.java).flattenToString()
        return flat.split(":").any { it.equals(component, ignoreCase = true) }
    }

    private fun notificationsGranted(): Boolean {
        if (Build.VERSION.SDK_INT < 33) {
            return true
        }
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun streamUri(source: Intent): Uri? {
        return if (Build.VERSION.SDK_INT >= 33) {
            source.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            source.getParcelableExtra(Intent.EXTRA_STREAM)
        }
    }

    private fun messageFor(error: Exception): String {
        return if (error is SrtTooLargeException) {
            getString(R.string.error_too_large)
        } else {
            getString(R.string.error_parse)
        }
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private val TAG = MainActivity::class.java.simpleName
    }
}
