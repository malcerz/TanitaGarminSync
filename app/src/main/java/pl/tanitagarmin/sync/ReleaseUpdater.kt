package pl.tanitagarmin.sync

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Public GitHub releases only. Downloads and verifies APK before invoking the system installer. */
class ReleaseUpdater(private val activity: Activity, private val status: (String) -> Unit) {
    private val pool = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean(false)
    private val prefs = activity.getSharedPreferences("app_updates", 0)
    private val installed = activity.packageManager.getPackageInfo(activity.packageName, 0)
    private val current = installed.versionName.orEmpty()
    private var pending: File? = null
    private var awaitingPermission = false
    private var closed = false

    private data class Release(val tag: String, val url: String, val size: Long, val digest: String?)

    fun check(manual: Boolean) {
        if (closed || (!manual && System.currentTimeMillis() - prefs.getLong("checked", 0L) < 86400000L)) return
        if (!busy.compareAndSet(false, true)) return
        status("Wersja $current • sprawdzanie…")
        pool.execute {
            try {
                val conn = connection("https://api.github.com/repos/malcerz/TanitaGarminSync/releases/latest")
                val release = try {
                    if (conn.responseCode == 404) null else {
                        check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
                        val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                        val tag = json.getString("tag_name")
                        val assets = json.getJSONArray("assets")
                        var found: Release? = null
                        if (!json.optBoolean("draft") && !json.optBoolean("prerelease") && VersionOrder.isNewer(tag, current)) {
                            for (i in 0 until assets.length()) {
                                val a = assets.getJSONObject(i)
                                val url = a.getString("browser_download_url")
                                val size = a.optLong("size")
                                if (a.getString("name") == "TanitaGarminSync.apk" &&
                                    url.startsWith("https://github.com/malcerz/TanitaGarminSync/releases/download/") &&
                                    size in 1..MAX_APK) {
                                    found = Release(tag, url, size, a.optString("digest").takeIf { it.startsWith("sha256:") })
                                    break
                                }
                            }
                            check(found != null) { "Wydanie nie zawiera prawidłowego APK" }
                        }
                        found
                    }
                } finally { conn.disconnect() }
                prefs.edit().putLong("checked", System.currentTimeMillis()).apply()
                ui {
                    if (release == null) status("Wersja $current • brak nowszego wydania")
                    else {
                        status("Wersja $current • dostępna ${release.tag}")
                        MaterialAlertDialogBuilder(activity)
                            .setTitle("Dostępna aktualizacja ${release.tag}")
                            .setMessage("Pobrać i zainstalować nową wersję z GitHub Releases?")
                            .setNegativeButton("Później", null)
                            .setPositiveButton("Pobierz") { _, _ -> download(release) }.show()
                    }
                }
            } catch (e: Exception) {
                ui { status("Wersja $current • nie udało się sprawdzić: ${e.message}") }
            } finally { busy.set(false) }
        }
    }

    private fun download(release: Release) {
        if (closed || !busy.compareAndSet(false, true)) return
        status("Pobieranie aktualizacji…")
        pool.execute {
            val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
            val file = File(dir, "TanitaGarminSync.apk")
            try {
                val conn = connection(release.url)
                val hash = java.security.MessageDigest.getInstance("SHA-256")
                var bytes = 0L
                try {
                    check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
                    conn.inputStream.use { input -> file.outputStream().use { out ->
                        val buffer = ByteArray(65536)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            bytes += n
                            check(bytes <= release.size && bytes <= MAX_APK) { "Nieprawidłowy rozmiar APK" }
                            hash.update(buffer, 0, n)
                            out.write(buffer, 0, n)
                        }
                    } }
                } finally { conn.disconnect() }
                check(bytes == release.size) { "Niepełny plik APK" }
                release.digest?.let {
                    val actual = hash.digest().joinToString("") { b -> "%02x".format(b.toInt() and 255) }
                    check(it.equals("sha256:$actual", ignoreCase = true)) { "Nieprawidłowy SHA-256" }
                }
                verify(file)
                ui { pending = file; install() }
            } catch (e: Exception) {
                file.delete()
                ui { status("Aktualizacja przerwana: ${e.message}") }
            } finally { busy.set(false) }
        }
    }

    @Suppress("DEPRECATION")
    private fun verify(file: File) {
        val pm = activity.packageManager
        val flag = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val candidate = pm.getPackageArchiveInfo(file.absolutePath, flag) ?: error("Nieprawidłowy APK")
        val own = pm.getPackageInfo(activity.packageName, flag)
        check(candidate.packageName == own.packageName) { "Inna nazwa pakietu" }
        val newCode = if (Build.VERSION.SDK_INT >= 28) candidate.longVersionCode else candidate.versionCode.toLong()
        val oldCode = if (Build.VERSION.SDK_INT >= 28) own.longVersionCode else own.versionCode.toLong()
        check(newCode > oldCode) { "APK nie jest nowszy" }
        val a = if (Build.VERSION.SDK_INT >= 28) candidate.signingInfo?.apkContentsSigners else candidate.signatures
        val b = if (Build.VERSION.SDK_INT >= 28) own.signingInfo?.apkContentsSigners else own.signatures
        check(!a.isNullOrEmpty() && !b.isNullOrEmpty() &&
            a.map { it.toCharsString() }.toSet() == b.map { it.toCharsString() }.toSet()) {
            "Inny klucz podpisu APK. Aktualizacja nie może zastąpić obecnej instalacji."
        }
    }

    private fun install() {
        val file = pending ?: return
        try {
            if (!activity.packageManager.canRequestPackageInstalls()) {
                status("Zezwól na instalowanie aktualizacji z tej aplikacji.")
                awaitingPermission = true
                activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
                return
            }
            awaitingPermission = false
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.updates", file)
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            activity.startActivity(intent)
            pending = null
            status("Potwierdź instalację w systemowym instalatorze.")
        } catch (e: Exception) { status("Nie można otworzyć instalatora: ${e.message}") }
    }

    fun resume() {
        if (awaitingPermission) {
            awaitingPermission = false
            if (activity.packageManager.canRequestPackageInstalls()) install()
            else { pending = null; status("Instalacja anulowana — brak zezwolenia.") }
        }
    }
    fun close() { closed = true; pool.shutdownNow() }
    private fun ui(action: () -> Unit) {
        activity.runOnUiThread { if (!closed && !activity.isFinishing && !activity.isDestroyed) action() }
    }
    private fun connection(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 30000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "TanitaGarminSync/$current")
        setRequestProperty("Accept", if (url.startsWith("https://api.github.com/")) "application/vnd.github+json" else "application/octet-stream")
    }
    companion object { private const val MAX_APK = 100L * 1024 * 1024 }
}
