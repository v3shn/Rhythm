package com.v3shn.rhythm

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

internal fun parseServerTime(stamp: String?): Long {
    if (stamp.isNullOrBlank()) return 0
    val value = stamp.replace(Regex("\\.\\d+"), "").replace("Z", "+0000")
        .replace(Regex("([+-]\\d\\d):(\\d\\d)$"), "$1$2")
    val zone = if (value.length > 19) "Z" else ""
    return runCatching {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss$zone", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.parse(value)?.time ?: 0L
    }.getOrDefault(0)
}

internal fun clock(ms: Int) = String.format(Locale.US, "%d:%02d", ms / 60000, ms / 1000 % 60)
