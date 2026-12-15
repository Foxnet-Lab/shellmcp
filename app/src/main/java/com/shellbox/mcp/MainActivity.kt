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
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.shellbox.mcp.shell.AdbShell
import com.shellbox.mcp.service.McpService
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private lateinit var urlView: TextView
    private lateinit var tokenView: TextView
    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView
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
        tokenView = TextView(this).apply {
            text = "Authorization: Bearer ${TokenStore.token(this@MainActivity)}"
            textSize = 13f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER_HORIZONTAL
            setTextColor(Color.rgb(240, 200, 120))
            setTextIsSelectable(true)
            setPadding(24, 4, 24, 12)
        }
        val genKeyButton = Button(this).apply {
            text = "GEN KEY"
            setOnClickListener { regenerateKey() }
        }
        startButton = Button(this).apply {
            setOnClickListener {
                AppLog.i("UI", if (McpService.isRunning) "STOP MCP tapped" else "START MCP tapped")
                if (McpService.isRunning) stopServer() else startServer()
            }
        }
        val copyButton = Button(this).apply {
            text = "COPY URL"
            setOnClickListener {
                AppLog.i("UI", "COPY URL tapped")
                copyUrl()
            }
        }
        val grantButton = Button(this).apply {
            text = "GRANT SHIZUKU"
            setOnClickListener {
                shizukuRequested = false
                requestShizuku()
            }
        }
        val logActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val copyLogs = Button(this@MainActivity).apply {
                text = "COPY LOGS"
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { copyLogs() }
            }
            val clearLogs = Button(this@MainActivity).apply {
                text = "CLEAR LOGS"
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    AppLog.clear()
                    AppLog.i("UI", "log cleared")
                    Toast.makeText(this@MainActivity, "Log cleared", Toast.LENGTH_SHORT).show()
                }
            }
            addView(copyLogs)
            addView(clearLogs)
        }
        logView = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.rgb(180, 200, 210))
            setTextIsSelectable(true)
            gravity = Gravity.TOP or Gravity.START
            setPadding(24, 16, 24, 24)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        logScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            setBackgroundColor(Color.TRANSPARENT)
            addView(logView)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(16, 14, 25))
            addView(status)
            addView(urlView)
            addView(tokenView)
            addView(genKeyButton)
            addView(copyButton)
            addView(startButton)
            addView(grantButton)
            addView(logActions)
            addView(logScroll)
        }
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AppLog.entries.collect { entries ->
                    logView.text = entries.joinToString("\n") {
                        "${it.time} ${it.tag} ${it.message}"
                    }
                    logScroll.post {
                        logScroll.fullScroll(View.FOCUS_DOWN)
                    }
                }
            }
        }

        refreshStatus()
        advanceFlow()
    }

    override fun onDestroy() {
        try { Shizuku.removeRequestPermissionResultListener(shizukuListener) } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun renderToken() {
        tokenView.text = "Authorization: Bearer ${TokenStore.token(this)}"
    }

    /** Rotate the bearer key and bounce the MCP service so the new key is live. */
    private fun regenerateKey() {
        AppLog.i("UI", "GEN KEY tapped - rotating bearer token")
        TokenStore.generate(this)
        if (McpService.isRunning) {
            stopService(Intent(this, McpService::class.java))
            McpService.isRunning = false
            AppLog.i("UI", "MCP stopped for key rotation")
        }
        renderToken()
        startServer()
        Toast.makeText(this, "New key generated; MCP restarted with it", Toast.LENGTH_LONG).show()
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
            AppLog.i("UI", "requesting notification permission")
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
        AppLog.i("UI", "requesting Shizuku permission")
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
        AppLog.i("UI", "stopService() requested")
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

    private fun copyLogs() {
        val text = AppLog.text()
        if (text.isBlank()) {
            Toast.makeText(this, "Log is empty", Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("ShellMCP log", text))
        AppLog.i("UI", "log copied (${AppLog.entries.value.size} lines)")
        Toast.makeText(this, "Log copied", Toast.LENGTH_SHORT).show()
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