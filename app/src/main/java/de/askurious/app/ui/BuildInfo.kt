package de.askurious.app.ui

import de.askurious.app.BuildConfig
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Version and build time of this APK, and for a debug build the server it talks to by default: so that one sees
 * which version runs on a phone.
 */
fun buildInfo(format: (String, String) -> String): String {
    val built = Instant.ofEpochMilli(BuildConfig.BUILD_TIME).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
    val line = format(BuildConfig.VERSION_NAME, built)
    return if (BuildConfig.DEBUG) "$line · debug · ${BuildConfig.BASE_URL.substringAfter("://")}" else line
}
