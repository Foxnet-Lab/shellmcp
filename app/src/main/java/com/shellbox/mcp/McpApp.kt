package com.shellbox.mcp

import android.app.Application
import android.content.pm.PackageManager
import android.util.Log
import rikka.shizuku.Shizuku

class McpApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Shizuku.addBinderReceivedListenerSticky {
            AppLog.i(TAG, "Shizuku binder received")
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                try { Shizuku.requestPermission(0) } catch (_: Exception) {}
            }
        }
    }

    companion object {
        private const val TAG = "ShellMCP"
    }
}
