package com.example.lanserver

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.lanserver.databinding.ActivityMainBinding
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val pickFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) copyUriToSharedFolder(uri)
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Server still works either way */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val sharedDir = LanServerService.getSharedFolder(this)
        binding.tvFolderPath.text = "Shared folder: ${sharedDir.absolutePath}"
        binding.tvLogs.text = LanServerService.getLogsText()

        requestNotificationPermissionIfNeeded()
        updateUi(LanServerService.isRunning, LanServerService.currentUrl)

        binding.btnToggleServer.setOnClickListener {
            if (LanServerService.isRunning) {
                val stopIntent = Intent(this, LanServerService::class.java).apply {
                    action = LanServerService.ACTION_STOP
                }
                startService(stopIntent)
            } else {
                val port = binding.etPort.text?.toString()?.toIntOrNull()
                if (port == null || port !in 1024..65535) {
                    Toast.makeText(this, "Enter a port between 1024 and 65535", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val startIntent = Intent(this, LanServerService::class.java).apply {
                    action = LanServerService.ACTION_START
                    putExtra(LanServerService.EXTRA_PORT, port)
                }
                ContextCompat.startForegroundService(this, startIntent)
            }
        }

        binding.btnCopyUrl.setOnClickListener {
            val url = binding.tvUrl.text.toString()
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("LAN Server URL", url))
            Toast.makeText(this, "Copied: $url", Toast.LENGTH_SHORT).show()
        }

        binding.btnAddFile.setOnClickListener {
            pickFileLauncher.launch(arrayOf("*/*"))
        }
    }

    override fun onResume() {
        super.onResume()
        LanServerService.onStateChanged = { running, url ->
            runOnUiThread { updateUi(running, url) }
        }
        LanServerService.onLogUpdated = { text ->
            runOnUiThread { binding.tvLogs.text = text }
        }
        updateUi(LanServerService.isRunning, LanServerService.currentUrl)
        binding.tvLogs.text = LanServerService.getLogsText()
    }

    override fun onPause() {
        LanServerService.onStateChanged = null
        LanServerService.onLogUpdated = null
        super.onPause()
    }

    private fun updateUi(running: Boolean, url: String) {
        if (running) {
            binding.tvStatus.text = "Status: Running"
            binding.tvUrl.text = url
            binding.btnToggleServer.text = "Stop Server"
            binding.etPort.isEnabled = false
        } else {
            val ip = NetworkUtils.getLocalIpAddress() ?: "--"
            val port = binding.etPort.text?.toString()?.toIntOrNull() ?: 8080
            binding.tvStatus.text = "Status: Stopped"
            binding.tvUrl.text = "http://$ip:$port"
            binding.btnToggleServer.text = "Start Server"
            binding.etPort.isEnabled = true
        }
    }

    private fun copyUriToSharedFolder(uri: Uri) {
        try {
            val fileName = queryFileName(uri) ?: "file_${System.currentTimeMillis()}"
            val target = File(LanServerService.getSharedFolder(this), fileName)
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(target).use { output ->
                    input.copyTo(output)
                }
            }
            Toast.makeText(this, "Added $fileName", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Failed to copy file: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun queryFileName(uri: Uri): String? {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
        return null
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
