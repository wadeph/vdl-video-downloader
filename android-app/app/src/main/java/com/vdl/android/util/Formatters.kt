package com.vdl.android.util

import android.content.Context
import android.text.format.Formatter
import com.vdl.android.R
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatFileSize(context: Context, bytes: Long): String =
    Formatter.formatShortFileSize(context, bytes)

fun formatDate(timestamp: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))

fun formatVideoCount(context: Context, count: Int): String =
    context.getString(R.string.video_count, count)

/** 点赞数按平台习惯缩写：中文用万/亿，其他语言用 K/M/B。 */
fun formatLikeCount(context: Context, count: Long): String {
    if (count <= 0L) return "0"
    if (count < 1_000L) return count.toString()
    val chinese = context.resources.configuration.locales[0].language.startsWith("zh")
    val (divisor, suffix) = when {
        chinese && count >= 100_000_000L -> 100_000_000.0 to "亿"
        chinese -> 10_000.0 to "万"
        count >= 1_000_000_000L -> 1_000_000_000.0 to "B"
        count >= 1_000_000L -> 1_000_000.0 to "M"
        else -> 1_000.0 to "K"
    }
    val value = count / divisor
    val text = NumberFormat.getNumberInstance(Locale.getDefault()).apply {
        maximumFractionDigits = if (value >= 100.0) 0 else 1
        minimumFractionDigits = 0
    }.format(value)
    return text + suffix
}

fun formatEta(context: Context, seconds: Long): String = when {
    seconds < 0 -> context.getString(R.string.status_eta_unknown)
    seconds == 0L -> context.getString(R.string.status_eta_soon)
    seconds < 60 -> context.getString(R.string.status_eta_seconds, seconds.toInt())
    else -> context.getString(
        R.string.status_eta_minutes,
        seconds / 60,
        seconds % 60,
    )
}

fun formatDuration(seconds: Long): String {
    val total = seconds.coerceAtLeast(0)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val secs = total % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, secs)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, secs)
    }
}
