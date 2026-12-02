package com.shellbox.mcp

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.shellbox.mcp.shell.AdbShell
import com.shellbox.mcp.service.McpService
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private lateinit var urlView: TextView
    private lateinit var startButton: Button
    private var notifRequested = false
    private var shizukuRequested = false

    private val notifLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { advanceFlow() }

    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        runOnUiThread {
            refreshStatus()
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                advanceFlow()
            } else {
                Toast.makeText(this, "Shizuku access was not granted", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        try { Shizuku.addRequestPermissionResultListener(shizukuListener) } catch (_: Exception) {}

        status = TextView(this).apply {
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_HORIZONTAL
            setTextColor(Color.rgb(120, 240, 220))
            setPadding(24, 56, 24, 16)
        }
        urlView = TextView(this).apply {
            text = MCP_URL
            textSize = 14f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER_HORIZONTAL
            setTextColor(Color.LTGRAY)
            setTextIsSelectable(true)
            setPadding(24, 8, 24, 16)
        }
        startButton = Button(this).apply {
            setOnClickListener {
                if (McpService.isRunning) stopServer() else startServer()
            }
        }
        val copyButton = Button(this).apply {
            text = "COPY URL"
            setOnClickListener { copyUrl() }
        }
        val grantButton = Button(this).apply {
            text = "GRANT SHIZUKU"
            setOnClickListener {
                shizukuRequested = false
                requestShizuku()
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(16, 14, 25))
            addView(status)
            addView(urlView)
            addView(copyButton)
            addView(startButton)
            addView(grantButton)
        }
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        refreshStatus()
        advanceFlow()
    }

    override fun onDestroy() {
        try { Shizuku.removeRequestPermissionResultListener(shizukuListener) } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun advanceFlow() {
        if (McpService.isRunning) {
            refreshStatus()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !notifRequested
        ) {
            notifRequested = true
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        if (!AdbShell.isReady()) {
            requestShizuku()
            return
        }
        startServer()
    }

    private fun requestShizuku() {
        if (shizukuRequested) return
        shizukuRequested = true
        try {
            Shizuku.requestPermission(0)
            Toast.makeText(this, "Grant Shizuku access to enable the elevated shell", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Shizuku error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun startServer() {
        if (McpService.isRunning) return
        if (!AdbShell.isReady()) {
            requestShizuku()
            return
        }
        val intent = Intent(this, McpService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Could not start service: ${e.message}", Toast.LENGTH_LONG).show()
            return
        }
        McpService.isRunning = true
        refreshStatus()
        status.postDelayed({ refreshStatus() }, 600)
    }

    private fun stopServer() {
        stopService(Intent(this, McpService::class.java))
        McpService.isRunning = false
        refreshStatus()
        Toast.makeText(this, "MCP server stopped", Toast.LENGTH_SHORT).show()
    }

    private fun copyUrl() {
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("MCP URL", MCP_URL))
        Toast.makeText(this, "MCP URL copied", Toast.LENGTH_SHORT).show()
    }

    private fun refreshStatus() {
        val running = McpService.isRunning
        val ready = AdbShell.isReady()
        status.text = when {
            running -> "MCP RUNNING"
            ready -> "READY - press START MCP"
            else -> "SHIZUKU NOT READY"
        }
        status.setTextColor(
            if (running) Color.rgb(80, 255, 140)
            else if (ready) Color.rgb(120, 240, 220)
            else Color.rgb(255, 170, 80)
        )
        urlView.setTextColor(if (running) Color.rgb(80, 255, 140) else Color.LTGRAY)
        startButton.text = if (running) "STOP MCP" else "START MCP"
        startButton.setBackgroundColor(
            if (running) Color.rgb(200, 60, 70) else Color.rgb(40, 140, 120)
        )
        startButton.isEnabled = ready || running
    }

    companion object {
        const val MCP_URL = "http://127.0.0.1:5556/mcp"
    }
}
