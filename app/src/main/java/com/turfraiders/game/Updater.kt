package com.turfraiders.game

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Self-update from this game's GitHub releases (betas included).
 *
 * It only reads the public releases list of [REPO] (nothing about the player is sent), picks the
 * newest `vX.Y.Z` / `vX.Y.Z-beta` release that has an APK, downloads it into the app's cache and
 * hands it to Android's installer — which always asks the player to confirm.
 */
object Updater {
    const val REPO = "gobi12b/pawland"
    const val ACTION_STATUS = "com.turfraiders.game.INSTALL_STATUS"
    private val TAG = Regex("""^v(\d+)\.(\d+)\.(\d+)(-beta(?:\.(\d+))?)?$""")

    data class Release(val tag: String, val name: String, val apkUrl: String, val size: Long, val notes: String)

    /** Comparable version: major, minor, patch, then a full release beats its betas. */
    fun parse(v: String): IntArray? {
        val m = TAG.matchEntire(if (v.startsWith("v")) v else "v$v") ?: return null
        val (a, b, c) = m.destructured
        val beta = m.groupValues[4].isNotEmpty()
        val betaN = m.groupValues[5].toIntOrNull() ?: 0
        return intArrayOf(a.toInt(), b.toInt(), c.toInt(), if (beta) 0 else 1, betaN)
    }

    fun newer(a: IntArray, b: IntArray): Boolean {
        for (i in a.indices) if (a[i] != b[i]) return a[i] > b[i]
        return false
    }

    fun currentVersion(ctx: Context): String =
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0.0.0" } catch (_: Exception) { "0.0.0" }

    /** Newest release with an APK that is newer than [current] (null if up to date). Network call: run off the UI thread. */
    fun latestNewer(current: String): Release? {
        val conn = URL("https://api.github.com/repos/$REPO/releases?per_page=30").openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "Pawland-Updater")
        val body = try { conn.inputStream.bufferedReader().use { it.readText() } } finally { conn.disconnect() }
        val cur = parse(current) ?: intArrayOf(0, 0, 0, 0, 0)
        var best: Release? = null
        var bestV: IntArray? = null
        val arr = JSONArray(body)
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            if (r.optBoolean("draft")) continue
            val tag = r.optString("tag_name")
            val v = parse(tag) ?: continue
            val assets = r.optJSONArray("assets") ?: continue
            var url = ""
            var size = 0L
            for (k in 0 until assets.length()) {
                val a = assets.getJSONObject(k)
                if (a.optString("name").endsWith(".apk")) { url = a.optString("browser_download_url"); size = a.optLong("size"); break }
            }
            if (url.isEmpty() || !url.startsWith("https://github.com/$REPO/releases/download/")) continue
            if (!newer(v, cur)) continue
            if (bestV == null || newer(v, bestV)) {
                bestV = v
                best = Release(tag, r.optString("name", tag), url, size, r.optString("body").take(400))
            }
        }
        return best
    }

    /** Downloads the APK into the cache (follows GitHub's redirect). Off the UI thread. */
    fun download(ctx: Context, r: Release, progress: (Int) -> Unit): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "pawland-${r.tag}.apk")
        var url = URL(r.apkUrl)
        repeat(5) {
            val conn = url.openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 10000
            conn.readTimeout = 20000
            conn.setRequestProperty("User-Agent", "Pawland-Updater")
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location") ?: error("redirect without location")
                conn.disconnect()
                val next = URL(url, loc)
                require(next.protocol == "https") { "insecure redirect" }
                url = next
                return@repeat
            }
            require(code == 200) { "download failed ($code)" }
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: r.size
            conn.inputStream.use { inp ->
                out.outputStream().use { o ->
                    val buf = ByteArray(16 * 1024)
                    var done = 0L
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        if (total > 0) progress((done * 100 / total).toInt())
                    }
                }
            }
            conn.disconnect()
            return out
        }
        error("too many redirects")
    }

    /** Android 8+: the player must allow "Install unknown apps" for Pawland once. */
    fun canInstall(ctx: Context) = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(a: Activity) {
        if (Build.VERSION.SDK_INT >= 26) {
            a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}")))
        }
    }

    /** Streams the APK into a PackageInstaller session; Android then shows its own confirm screen. */
    fun install(a: Activity, apk: File) {
        val pi = a.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(a.packageName)
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            apk.inputStream().use { inp ->
                s.openWrite("pawland.apk", 0, apk.length()).use { o ->
                    inp.copyTo(o)
                    s.fsync(o)
                }
            }
            val back = Intent(a, MainActivity::class.java).setAction(ACTION_STATUS)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val sender = PendingIntent.getActivity(a, id, back, flags).intentSender
            s.commit(sender)
        }
    }

    /** Handles the installer's callback; returns a message for the player, or null. */
    fun onStatus(a: Activity, intent: Intent): String? {
        if (intent.action != ACTION_STATUS) return null
        return when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) a.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                null
            }
            PackageInstaller.STATUS_SUCCESS -> "Pawland is up to date 🎉"
            PackageInstaller.STATUS_FAILURE_ABORTED -> "Update cancelled"
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                "This update is signed differently from the installed app — install it from GitHub manually"
            else -> "Update failed: " + (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown error")
        }
    }
}
