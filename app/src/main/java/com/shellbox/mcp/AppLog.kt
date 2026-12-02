package com.shellbox.mcp

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AppLog {

    data class Entry(val time: String, val tag: String, val message: String)

    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()
    private val format = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun i(tag: String, message: String) {
        Log.i(tag, message)
        add("I", tag, message)
    }

    fun e(tag: String, message: String) {
        Log.e(tag, message)
        add("E", tag, message)
    }

    fun w(tag: String, message: String) {
        Log.w(tag, message)
        add("W", tag, message)
    }

    fun text(): String = entries.value.joinToString("\n") { "${it.time} ${it.tag}: ${it.message}" }

    fun clear() {
        _entries.value = emptyList()
    }

    private fun add(level: String, tag: String, message: String) {
        val entry = Entry(format.format(Date()), "$tag/$level", message)
        _entries.value = (_entries.value + entry).takeLast(200)
    }
}
