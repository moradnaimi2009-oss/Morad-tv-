package com.lite.streamvault.ads

import kotlinx.coroutines.flow.MutableStateFlow

// TEMP DIAGNOSTICS: remove after testing.
object AdDiag {
    val lines = MutableStateFlow(listOf<String>())

    fun set(key: String, value: String) {
        val current = lines.value.toMutableList()
        val idx = current.indexOfFirst { it.startsWith("$key:") }
        val entry = "$key: $value"
        if (idx >= 0) current[idx] = entry else current.add(entry)
        lines.value = current
    }
}
