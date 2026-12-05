package com.example.wawidget

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object Updater {
    const val REPO = "khalidalbarqi20/Whatsw"

    /** يرجع (رقم أحدث بناء، رابط الـ APK) أو null */
    fun latest(): Pair<Int, String>? {
        val conn = URL("https://api.github.com/repos/$REPO/releases/latest")
            .openConnection() as HttpURLConnection
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.connectTimeout = 15000
        conn.readTimeout = 15000
        if (conn.responseCode != 200) throw Exception("GitHub رجّع ${conn.responseCode} (تأكد إن المستودع Public وفيه Release)")
        val o = JSONObject(conn.inputStream.bufferedReader().readText())
        val n = o.getString("tag_name").removePrefix("build-").toIntOrNull() ?: return null
        val assets = o.getJSONArray("assets")
        if (assets.length() == 0) return null
        return Pair(n, assets.getJSONObject(0).getString("browser_download_url"))
    }

    fun install(c: Context, url: String) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 60000
        val pi = c.packageManager.packageInstaller
        val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        pi.openSession(id).use { s ->
            conn.inputStream.use { ins ->
                s.openWrite("app", 0, -1).use { out ->
                    ins.copyTo(out)
                    s.fsync(out)
                }
            }
            val pend = PendingIntent.getBroadcast(
                c, id, Intent(c, InstallReceiver::class.java),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            s.commit(pend.intentSender)
        }
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            c.startActivity(confirm)
        }
    }
}
