package com.limiter.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks GitHub for a newer Limiter, downloads it, and asks Android to install it.
 * Android always shows its own "Update" prompt for sideloaded apps; one tap installs it.
 */
object Updater {
    private const val REPO = "okumujonathan7-gif/limiter-android"
    private const val LATEST = "https://api.github.com/repos/$REPO/releases/latest"
    private const val CHECK_EVERY_MS = 6 * 3_600_000L

    data class Update(val versionCode: Int, val name: String, val notes: String, val file: File)

    private fun prefs(c: Context) = c.getSharedPreferences("updater", Context.MODE_PRIVATE)

    /** An update that is downloaded and ready to install, if any. */
    fun ready(c: Context): Update? {
        val p = prefs(c)
        val code = p.getInt("ready_code", 0)
        val f = File(c.cacheDir, "update.apk")
        if (code <= BuildConfig.VERSION_CODE || !f.exists()) return null
        return Update(code, p.getString("ready_name", "") ?: "", p.getString("ready_notes", "") ?: "", f)
    }

    /** Looks for a new release (at most every 6 hours unless [force]). Runs on a background thread. */
    fun checkAsync(c: Context, force: Boolean = false, done: (Update?) -> Unit = {}) {
        val ctx = c.applicationContext
        val p = prefs(ctx)
        if (!force && System.currentTimeMillis() - p.getLong("last_check", 0) < CHECK_EVERY_MS) {
            done(ready(ctx)); return
        }
        Thread {
            val result = try { check(ctx) } catch (e: Exception) { null }
            p.edit().putLong("last_check", System.currentTimeMillis()).apply()
            done(result ?: ready(ctx))
        }.start()
    }

    private fun check(c: Context): Update? {
        val json = JSONObject(get(LATEST).readBytes().toString(Charsets.UTF_8))
        val tag = json.optString("tag_name")            // "v7" → version 7
        val code = tag.trimStart('v', 'V').substringBefore('.').toIntOrNull() ?: return null
        if (code <= BuildConfig.VERSION_CODE) return null
        val assets = json.optJSONArray("assets") ?: return null
        var url: String? = null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").endsWith(".apk")) { url = a.optString("browser_download_url"); break }
        }
        url ?: return null
        val f = File(c.cacheDir, "update.apk")
        val tmp = File(c.cacheDir, "update.part")
        get(url).use { input -> tmp.outputStream().use { input.copyTo(it) } }
        tmp.renameTo(f)
        prefs(c).edit().putInt("ready_code", code)
            .putString("ready_name", json.optString("name", tag))
            .putString("ready_notes", json.optString("body", "")).apply()
        return ready(c)
    }

    private fun get(url: String): java.io.InputStream {
        var u = url
        repeat(5) {
            val con = URL(u).openConnection() as HttpURLConnection
            con.instanceFollowRedirects = false
            con.connectTimeout = 15_000
            con.readTimeout = 60_000
            con.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
            con.setRequestProperty("User-Agent", "Limiter-Updater")
            val code = con.responseCode
            if (code in 300..399) { u = con.getHeaderField("Location"); con.disconnect(); return@repeat }
            if (code != 200) throw java.io.IOException("HTTP $code")
            return con.inputStream
        }
        throw java.io.IOException("Too many redirects")
    }

    /** Hands the downloaded APK to Android's installer. Android then shows its "Update" prompt. */
    fun install(c: Context, u: Update) {
        val installer = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            s.openWrite("limiter.apk", 0, u.file.length()).use { out ->
                u.file.inputStream().use { it.copyTo(out) }
                s.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(c, id,
                Intent(c, InstallResultReceiver::class.java), flags)
            s.commit(pi.intentSender)
        }
    }
}

/** Gets the installer's answer; if Android wants the person to confirm, shows its prompt. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> {}
            else -> android.widget.Toast.makeText(context,
                "Update didn't install: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown error"}",
                android.widget.Toast.LENGTH_LONG).show()
        }
    }
}
