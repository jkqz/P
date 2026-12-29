package app.prismo.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import app.prismo.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/** A newer build published as a GitHub release. */
data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val notes: String,
)

/**
 * Checks the GitHub releases of [BuildConfig.UPDATE_REPO] for a newer APK,
 * downloads it and hands it to the system installer. Releases are tagged
 * `v0.2.<build number>`, and the build number is the app's versionCode.
 */
class Updater(private val context: Context) {

    /** Returns the latest release if it is newer than this build, otherwise null. */
    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        val json = get("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
        val release = JSONObject(json)
        val tag = release.getString("tag_name")
        val code = tag.substringAfterLast('.').toIntOrNull() ?: return@withContext null
        if (code <= BuildConfig.VERSION_CODE) return@withContext null
        val assets = release.getJSONArray("assets")
        val apk = (0 until assets.length())
            .map { assets.getJSONObject(it) }
            .firstOrNull { it.getString("name").endsWith(".apk") }
            ?: return@withContext null
        UpdateInfo(
            versionCode = code,
            versionName = tag.removePrefix("v"),
            apkUrl = apk.getString("browser_download_url"),
            notes = release.optString("body"),
        )
    }

    /** Downloads the APK, reporting the bytes so far and the full size (0 if the server gives none). */
    suspend fun download(info: UpdateInfo, onProgress: (Long, Long) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "prismo-${info.versionName}.apk")
        val connection = open(info.apkUrl)
        try {
            // Without this Android may ask for gzip, and then the size is unknown.
            connection.setRequestProperty("Accept-Encoding", "identity")
            val total = connection.contentLengthLong.coerceAtLeast(0)
            connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        file
    }

    /** Android asks once per app whether it may install other apps. */
    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** The settings screen where the user allows Prismo to install updates. */
    fun installPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Streams the APK into a PackageInstaller session, reporting progress from 0 to 1.
     * Android then answers through [InstallResultReceiver], first to ask for confirmation.
     */
    suspend fun install(apk: File, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("prismo.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { input ->
                    val buffer = ByteArray(256 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        onProgress(done.toFloat() / apk.length())
                    }
                }
                session.fsync(out)
            }
            val callback = PendingIntent.getBroadcast(
                context,
                sessionId,
                Intent(context, InstallResultReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(callback.intentSender)
        }
    }

    private fun get(url: String): String {
        val connection = open(url)
        try {
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            val code = connection.responseCode
            if (code != 200) error("Update check failed (HTTP $code)")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Prismo/${BuildConfig.VERSION_NAME}")
        }
}
