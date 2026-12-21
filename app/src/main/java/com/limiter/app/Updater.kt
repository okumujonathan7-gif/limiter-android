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
    /** The `updates` branch holds latest.json and the newest signed APK. */
    private const val BASE = "https://raw.githubusercontent.com/$REPO/updates/"
    private const val LATEST = BASE + "latest.json"
    private const val CHECK_EVERY_MS = 3_600_000L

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

    /** The last thing that went wrong while checking, shown when checking by hand. */
    @Volatile var lastError: String? = null
        private set

    /** Called with the newest version found online while it downloads (null when none). */
    @Volatile var onFound: ((String) -> Unit)? = null

    /** Looks for a new version (every hour unless [force]). Runs on a background thread. */
    fun checkAsync(c: Context, force: Boolean = false, done: (Update?) -> Unit = {}) {
        val ctx = c.applicationContext
        val p = prefs(ctx)
        if (!force && System.currentTimeMillis() - p.getLong("last_check", 0) < CHECK_EVERY_MS) {
            done(ready(ctx)); return
        }
        Thread {
            lastError = null
            val result = try { check(ctx) } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName; null
            }
            if (lastError == null) p.edit().putLong("last_check", System.currentTimeMillis()).apply()
            done(result ?: ready(ctx))
        }.start()
    }

    private fun check(c: Context): Update? {
        // {"versionCode": 3, "name": "Limiter 1.3", "notes": "What's new", "apk": "Limiter.apk"}
        val json = JSONObject(get(LATEST + "?t=" + System.currentTimeMillis()).readBytes().toString(Charsets.UTF_8))
        val code = json.optInt("versionCode", 0)
        if (code <= BuildConfig.VERSION_CODE) return null
        val url = BASE + json.optString("apk", "Limiter.apk")
        ready(c)?.takeIf { it.versionCode >= code }?.let { return it } // already downloaded
        onFound?.invoke(json.optString("name", "Limiter 1.$code"))
        val f = File(c.cacheDir, "update.apk")
        val tmp = File(c.cacheDir, "update.part")
        get(url).use { input -> tmp.outputStream().use { input.copyTo(it) } }
        tmp.renameTo(f)
        prefs(c).edit().putInt("ready_code", code)
            .putString("ready_name", json.optString("name", "Limiter 1.$code"))
            .putString("ready_notes", json.optString("notes", "")).apply()
        return ready(c)
    }

    private fun get(url: String): java.io.InputStream {
        var u = url
        repeat(5) {
            val con = URL(u).openConnection() as HttpURLConnection
            con.instanceFollowRedirects = false
            con.connectTimeout = 20_000
            con.readTimeout = 120_000
            con.useCaches = false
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
