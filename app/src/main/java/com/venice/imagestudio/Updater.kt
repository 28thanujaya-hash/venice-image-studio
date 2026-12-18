package com.venice.imagestudio

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Checks the "latest" GitHub release of this repo and installs a newer APK. */
object Updater {
    private const val RELEASE_API =
        "https://api.github.com/repos/28thanujaya-hash/venice-image-studio/releases/tags/latest"

    data class Release(val build: Int, val apkUrl: String)

    /** Returns the newest release, or null if it couldn't be read. */
    suspend fun fetchLatest(): Release = withContext(Dispatchers.IO) {
        val conn = URL(RELEASE_API).openConnection() as HttpURLConnection
        try {
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.connectTimeout = 20_000
            conn.readTimeout = 30_000
            if (conn.responseCode != 200) throw VeniceException("GitHub answered HTTP ${conn.responseCode}")
            val json = JSONObject(conn.inputStream.bufferedReader().readText())
            // Release name is "Build <number>"
            val build = Regex("\\d+").find(json.optString("name"))?.value?.toIntOrNull() ?: 0
            val assets = json.optJSONArray("assets")
            var url = ""
            if (assets != null) for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk")) url = a.optString("browser_download_url")
            }
            if (url.isBlank()) throw VeniceException("No APK in the latest release")
            Release(build, url)
        } finally {
            conn.disconnect()
        }
    }

    val currentBuild: Int get() = BuildConfig.VERSION_CODE

    suspend fun download(context: Context, url: String): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val file = File(dir, "update.apk")
        var current = url
        // Follow redirects manually (GitHub sends the file from another host).
        repeat(5) {
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 20_000
            conn.readTimeout = 120_000
            val code = conn.responseCode
            if (code in 300..399) {
                current = conn.getHeaderField("Location") ?: throw VeniceException("Bad redirect")
                conn.disconnect()
                return@repeat
            }
            if (code != 200) throw VeniceException("Download failed: HTTP $code")
            conn.inputStream.use { input -> file.outputStream().use { input.copyTo(it) } }
            conn.disconnect()
            return@withContext file
        }
        throw VeniceException("Too many redirects")
    }

    /** Opens Android's installer. Returns false if the user must first allow installs from this app. */
    fun install(context: Context, apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return false
        }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return true
    }
}
