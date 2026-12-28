package com.jittube.app.update

import android.app.Activity
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.jittube.app.data.LocalLibrary
import com.jittube.app.data.OkHttpDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File

data class UpdateInfo(
    val versionName: String,
    val notes: String,
    val apkUrl: String
)

object UpdateChecker {
    const val CURRENT_VERSION = "1.2.0"

    suspend fun fetchLatestUpdate(repoSlug: String): UpdateInfo? = withContext(Dispatchers.IO) {
        val clean = repoSlug.trim().removePrefix("https://github.com/").removeSuffix("/")
        if (!clean.contains("/")) return@withContext null

        val url = "https://api.github.com/repos/$clean/releases/latest"
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "JIT-TUBE-Android/$CURRENT_VERSION")
            .build()

        OkHttpDownloader.getInstance().client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@withContext null
            val body = res.body?.string() ?: return@withContext null
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").removePrefix("v").trim()
            if (tag.isBlank()) return@withContext null
            val notes = json.optString("body", "New improvements and bug fixes.")
            val assets = json.optJSONArray("assets") ?: return@withContext null
            var apkUrl = ""
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name", "")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apkUrl = a.optString("browser_download_url", "")
                    break
                }
            }
            if (apkUrl.isBlank()) return@withContext null
            UpdateInfo(versionName = tag, notes = notes, apkUrl = apkUrl)
        }
    }

    fun isNewerVersion(remote: String, current: String = CURRENT_VERSION): Boolean {
        val r = remote.split(".").mapNotNull { it.toIntOrNull() }
        val c = current.split(".").mapNotNull { it.toIntOrNull() }
        val maxLen = maxOf(r.size, c.size)
        for (i in 0 until maxLen) {
            val rv = r.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }

    fun showConfigDialog(activity: Activity, library: LocalLibrary, onCheckNow: (String) -> Unit) {
        val input = EditText(activity).apply {
            hint = "username/jit-tube"
            setText(library.getUpdateRepo())
            setSingleLine(true)
        }
        val info = TextView(activity).apply {
            text = "Current version: v$CURRENT_VERSION\n\nEnter your GitHub repository (e.g. myname/jit-tube) to receive online APK updates automatically from GitHub Releases:"
            textSize = 13f
            setPadding(0, 0, 0, 20)
        }
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(56, 28, 56, 8)
            addView(info)
            addView(input)
        }

        AlertDialog.Builder(activity)
            .setTitle("Online Update System")
            .setView(wrap)
            .setPositiveButton("Check Update") { _, _ ->
                val slug = input.text?.toString()?.trim().orEmpty()
                library.setUpdateRepo(slug)
                if (slug.contains("/")) {
                    onCheckNow(slug)
                } else {
                    Toast.makeText(activity, "Enter format: username/repo", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    fun showUpdateDialog(activity: Activity, update: UpdateInfo) {
        AlertDialog.Builder(activity)
            .setTitle("Update Available: v${update.versionName}")
            .setMessage("You have v$CURRENT_VERSION.\n\n${update.notes.take(400)}")
            .setPositiveButton("Download & Install") { _, _ ->
                downloadAndInstall(activity, update)
            }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun downloadAndInstall(activity: Activity, update: UpdateInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            Toast.makeText(activity, "Allow 'Install unknown apps' for JIT TUBE, then tap again", Toast.LENGTH_LONG).show()
            try {
                activity.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${activity.packageName}")
                    )
                )
            } catch (_: Exception) { /* ignore */ }
            return
        }

        try {
            val fileName = "JIT-TUBE-v${update.versionName}.apk"
            val dir = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            val destFile = File(dir, fileName)
            if (destFile.exists()) destFile.delete()

            val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val req = DownloadManager.Request(Uri.parse(update.apkUrl))
                .setTitle("JIT TUBE v${update.versionName}")
                .setDescription("Downloading update...")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(activity, Environment.DIRECTORY_DOWNLOADS, fileName)

            val downloadId = dm.enqueue(req)
            Toast.makeText(activity, "Downloading v${update.versionName}...", Toast.LENGTH_SHORT).show()

            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    val id = intent?.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L) ?: -1L
                    if (id == downloadId) {
                        try { activity.unregisterReceiver(this) } catch (_: Exception) {}
                        if (destFile.exists()) {
                            installApk(activity, destFile)
                        }
                    }
                }
            }
            ContextCompat.registerReceiver(
                activity,
                receiver,
                IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
                ContextCompat.RECEIVER_EXPORTED
            )
        } catch (e: Exception) {
            Toast.makeText(activity, "Update failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun installApk(activity: Activity, apkFile: File) {
        try {
            val uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(activity, "Could not launch installer: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
