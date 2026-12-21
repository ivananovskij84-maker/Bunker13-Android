package com.bunker13.rp

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebSettings
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private val executor = Executors.newSingleThreadExecutor()
    private var updateDownloadId = -1L
    private var receiverRegistered = false

    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id == updateDownloadId) installDownloadedApk()
        }
    }

    @Suppress("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        webView = WebView(this)
        webView.setBackgroundColor(android.graphics.Color.rgb(12, 14, 17))
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
            allowContentAccess = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
        }
        webView.webViewClient = WebViewClient()
        webView.webChromeClient = WebChromeClient()
        webView.overScrollMode = View.OVER_SCROLL_NEVER
        setContentView(webView)

        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(downloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(downloadReceiver, filter)
        }
        receiverRegistered = true

        if (savedInstanceState == null) {
            webView.loadUrl("file:///android_asset/index.html")
            checkForUpdate()
        } else {
            webView.restoreState(savedInstanceState)
        }
    }

    private fun checkForUpdate() {
        executor.execute {
            var connection: HttpURLConnection? = null
            try {
                connection = URL("https://api.github.com/repos/ivananovskij84-maker/Bunker13-Android/releases/latest")
                    .openConnection() as HttpURLConnection
                connection.connectTimeout = 10000
                connection.readTimeout = 10000
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                val tag = json.optString("tag_name")
                val latestCode = tag.substringAfterLast('.').toLongOrNull() ?: return@execute
                val installedCode = if (Build.VERSION.SDK_INT >= 28) {
                    packageManager.getPackageInfo(packageName, 0).longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    packageManager.getPackageInfo(packageName, 0).versionCode.toLong()
                }
                if (latestCode <= installedCode) return@execute

                val assets = json.optJSONArray("assets") ?: return@execute
                var apkUrl: String? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    if (asset.optString("name") == "Bunker13.apk") {
                        apkUrl = asset.optString("browser_download_url")
                        break
                    }
                }
                val downloadUrl = apkUrl ?: return@execute
                val title = json.optString("name", "Bunker13 $tag")
                val notes = json.optString("body", "Доступна новая версия игры.")
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        AlertDialog.Builder(this)
                            .setTitle("Обнаружено обновление")
                            .setMessage("$title\n\nУстановлена версия: $installedCode\nНовая версия: $latestCode\n\n$notes")
                            .setPositiveButton("Скачать обновление") { _, _ -> downloadUpdate(downloadUrl) }
                            .setNegativeButton("Позже", null)
                            .setCancelable(true)
                            .show()
                    }
                }
            } catch (_: Exception) {
                // No connection or GitHub temporarily unavailable: continue launching the game.
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun downloadUpdate(url: String) {
        try {
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle("Обновление Bunker13")
                .setDescription("Скачивание новой версии игры")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, "Bunker13-update.apk")
            val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            updateDownloadId = manager.enqueue(request)
            Toast.makeText(this, "Скачивание обновления началось", Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Не удалось начать загрузку обновления", Toast.LENGTH_LONG).show()
        }
    }

    private fun installDownloadedApk() {
        val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val uri = manager.getUriForDownloadedFile(updateDownloadId)
        if (uri == null) {
            Toast.makeText(this, "Не удалось скачать APK. Попробуйте ещё раз.", Toast.LENGTH_LONG).show()
            return
        }
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            getSharedPreferences("updater", MODE_PRIVATE).edit().putLong("pending_download", updateDownloadId).apply()
            AlertDialog.Builder(this)
                .setTitle("Разрешите установку")
                .setMessage("Android просит разрешить установку приложений из этого источника. После разрешения вернитесь в Bunker13.")
                .setPositiveButton("Открыть настройки") { _, _ ->
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                }
                .setNegativeButton("Отмена", null)
                .show()
            return
        }
        openInstaller(uri)
    }

    private fun openInstaller(uri: Uri) {
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Не удалось открыть установщик Android", Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        if (Build.VERSION.SDK_INT >= 26 && packageManager.canRequestPackageInstalls()) {
            val prefs = getSharedPreferences("updater", MODE_PRIVATE)
            val pending = prefs.getLong("pending_download", -1L)
            if (pending != -1L) {
                prefs.edit().remove("pending_download").apply()
                updateDownloadId = pending
                val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                openInstaller(manager.getUriForDownloadedFile(pending) ?: return)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        webView.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Deprecated in Android")
    override fun onBackPressed() {
        if (this::webView.isInitialized && webView.canGoBack()) webView.goBack()
        else super.onBackPressed()
    }

    override fun onDestroy() {
        if (receiverRegistered) unregisterReceiver(downloadReceiver)
        executor.shutdownNow()
        if (this::webView.isInitialized) webView.destroy()
        super.onDestroy()
    }
}
