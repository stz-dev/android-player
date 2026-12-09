package dev.stz.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * New versions come from the GitHub releases of the app. A release whose notes carry
 * [REQUIRED_MARK] must be installed before the app can be used; others may be put off.
 */
class Updater(private val context: Context) {
    data class Release(
        val versionCode: Int,
        val title: String,
        val notes: String,
        val apkUrl: String,
        val required: Boolean,
    )

    sealed interface Download {
        data object Idle : Download
        data class Running(val fraction: Float) : Download
        data object Failed : Download
    }

    private val _available = MutableStateFlow<Release?>(null)
    /** A release newer than this app, once the check found one. */
    val available: StateFlow<Release?> = _available.asStateFlow()

    private val _download = MutableStateFlow<Download>(Download.Idle)
    val download: StateFlow<Download> = _download.asStateFlow()

    private var checked = false

    private val installed: Long
        get() = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    /** Asks GitHub once per start of the app; quietly does nothing when offline. */
    suspend fun check() {
        if (checked) return
        checked = true
        val release = withContext(Dispatchers.IO) { runCatching { latest() }.getOrNull() } ?: return
        if (release.versionCode > installed) _available.value = release
    }

    /** Asked from settings: true when a newer version was found, false when this is the newest, null offline. */
    suspend fun checkNow(): Boolean? {
        checked = true
        val release = withContext(Dispatchers.IO) { runCatching { latest() }.getOrNull() } ?: return null
        if (release.versionCode <= installed) return false
        _available.value = release
        return true
    }

    /** The installed version as people see it, such as 1.0.28. */
    val versionName: String
        get() = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    fun dismiss() {
        if (_available.value?.required == false) _available.value = null
    }

    private fun latest(): Release? {
        val connection = URL(LATEST).openConnection() as HttpURLConnection
        connection.connectTimeout = 8_000
        connection.readTimeout = 8_000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "Lucen")
        try {
            if (connection.responseCode != 200) return null
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            // Tags are "build-25": the number is the version code.
            val code = json.optString("tag_name").substringAfterLast('-').toIntOrNull() ?: return null
            val assets = json.optJSONArray("assets") ?: return null
            val apk = (0 until assets.length())
                .map { assets.getJSONObject(it) }
                .firstOrNull { it.optString("name").endsWith(".apk") }
                ?.optString("browser_download_url")
                ?: return null
            val body = json.optString("body")
            return Release(
                versionCode = code,
                title = json.optString("name").ifBlank { "Lucen 1.0.$code" },
                notes = readable(body),
                apkUrl = apk,
                required = REQUIRED_MARK in body,
            )
        } finally {
            connection.disconnect()
        }
    }

    /** The release notes without the hidden mark and the markdown signs. */
    private fun readable(body: String): String = body
        .replace(REQUIRED_MARK, "")
        .replace("**", "")
        .replace("`", "")
        .lines()
        .joinToString("\n") { it.trimEnd() }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()

    /** Whether Android lets Lucen open the installer; the listener allows it once in settings. */
    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission() {
        context.startActivity(
            Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** Downloads the APK with progress, then hands it to Android's installer. */
    suspend fun downloadAndInstall(release: Release) {
        if (_download.value is Download.Running) return
        _download.value = Download.Running(0f)
        val file = withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(context.cacheDir, "updates").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val target = File(dir, "lucen-${release.versionCode}.apk")
                val connection = URL(release.apkUrl).openConnection() as HttpURLConnection
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                connection.instanceFollowRedirects = true
                try {
                    val total = connection.contentLengthLong
                    connection.inputStream.use { input ->
                        target.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var done = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                done += read
                                if (total > 0) _download.value = Download.Running(done.toFloat() / total)
                            }
                        }
                    }
                } finally {
                    connection.disconnect()
                }
                target
            }.getOrNull()
        }
        if (file == null) {
            _download.value = Download.Failed
            return
        }
        _download.value = Download.Idle
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    companion object {
        private const val LATEST = "https://api.github.com/repos/stz-dev/android-player/releases/latest"

        /** Put into a release's notes to make that update required. Hidden on GitHub's page. */
        const val REQUIRED_MARK = "<!-- lucen:required -->"
    }
}
