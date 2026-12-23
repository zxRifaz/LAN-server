package com.example.lanserver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import java.io.File

class LanServerService : Service() {

    private var server: SimpleHttpServer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopServer()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val port = intent.getIntExtra(EXTRA_PORT, 8080)
                startServer(port)
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun startServer(port: Int) {
        stopServer()
        createChannel()
        val ip = NetworkUtils.getLocalIpAddress() ?: "127.0.0.1"
        val url = "http://$ip:$port"
        startForeground(NOTIFICATION_ID, buildNotification("Running at $url"))

        val rootDir = getSharedFolder(this)
        isRunning = true
        currentPort = port
        currentUrl = url
        onStateChanged?.invoke(true, url)
        appendLog("Server started at $url")

        server = SimpleHttpServer(port, rootDir) { message ->
            appendLog(message)
        }.also { it.start() }
    }

    private fun stopServer() {
        server?.stop()
        server = null
        if (isRunning) {
            isRunning = false
            onStateChanged?.invoke(false, "http://--:$currentPort")
        }
    }

    override fun onDestroy() {
        stopServer()
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "LAN Server",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LAN Server Active")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_START = "com.example.lanserver.START"
        const val ACTION_STOP = "com.example.lanserver.STOP"
        const val EXTRA_PORT = "port"

        private const val CHANNEL_ID = "lan_server_channel"
        private const val NOTIFICATION_ID = 1001

        @Volatile var isRunning: Boolean = false
        @Volatile var currentPort: Int = 8080
        @Volatile var currentUrl: String = "http://--:8080"

        var onStateChanged: ((Boolean, String) -> Unit)? = null
        var onLogUpdated: ((String) -> Unit)? = null

        private val logs = ArrayDeque<String>()

        fun getSharedFolder(context: Context): File {
            val base = context.getExternalFilesDir(null) ?: context.filesDir
            return File(base, "shared").apply { if (!exists()) mkdirs() }
        }

        fun getLogsText(): String = synchronized(logs) {
            if (logs.isEmpty()) "Ready. Tap Start Server to begin." else logs.joinToString("\n")
        }

        private fun appendLog(line: String) {
            val text = synchronized(logs) {
                logs.addFirst(line)
                while (logs.size > 40) logs.removeLast()
                logs.joinToString("\n")
            }
            onLogUpdated?.invoke(text)
        }
    }
}
