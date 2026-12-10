package com.perekamlayar.app

import java.util.Locale

private val ID_LOCALE: Locale = Locale.forLanguageTag("id-ID")

fun formatDuration(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(ID_LOCALE, "%.2f GB", bytes / 1_073_741_824.0)
    bytes >= 1L shl 20 -> String.format(ID_LOCALE, "%.1f MB", bytes / 1_048_576.0)
    else -> String.format(ID_LOCALE, "%d KB", bytes / 1024)
}
