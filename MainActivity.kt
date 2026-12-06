package com.winemu

import android.app.Activity
import android.app.DownloadManager
import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.webkit.*
import android.widget.FrameLayout
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var ui: WebView
    private lateinit var br: WebView
    private lateinit var dm: DownloadManager
    private val handler = Handler(Looper.getMainLooper())
    private val tracked = LinkedHashMap<Long, String>()
    private var brVisible = false
    private val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.also {
                it.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        root = FrameLayout(this)
        setContentView(root)
        val need = ArrayList<String>()
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 1)

        ui = WebView(this)
        ui.settings.javaScriptEnabled = true
        ui.settings.domStorageEnabled = true
        ui.overScrollMode = android.view.View.OVER_SCROLL_NEVER
        ui.addJavascriptInterface(Bridge(), "Native")
        ui.loadUrl("file:///android_asset/index.html")
        root.addView(ui, FrameLayout.LayoutParams(-1, -1))

        br = WebView(this)
        with(br.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = DESKTOP_UA
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(br, true)
        br.webViewClient = object : WebViewClient() {
            override fun onPageStarted(v: WebView, url: String, f: Bitmap?) = push(10)
            override fun onPageFinished(v: WebView, url: String) = push(100)
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val s = r.url.scheme ?: ""
                return s != "http" && s != "https"
            }
        }
        br.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(v: WebView, p: Int) = push(p)
            override fun onReceivedTitle(v: WebView, t: String?) = push(br.progress)
        }
        br.setDownloadListener { url, ua, cd, mime, _ -> startDownload(url, ua, cd, mime) }
        br.visibility = android.view.View.GONE
        root.addView(br, FrameLayout.LayoutParams(1, 1))
    }


    private val WINLATOR = listOf("com.winlator", "com.winlator.cmod")

    private fun findDownload(name: String): Uri? {
        val c = dm.query(DownloadManager.Query())
        try {
            while (c.moveToNext()) {
                val title = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE))
                val st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                if (title == name && st == DownloadManager.STATUS_SUCCESSFUL) {
                    val id = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID))
                    return dm.getUriForDownloadedFile(id)
                }
            }
        } finally { c.close() }
        return null
    }

    private fun toWinlator(name: String): String {
        val uri = findDownload(name) ?: return "nofile"
        val pkg = WINLATOR.firstOrNull { packageManager.getLaunchIntentForPackage(it) != null } ?: return "none"
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/octet-stream").setPackage(pkg).addFlags(flags))
            return "view"
        } catch (e: Exception) { }
        try {
            startActivity(Intent(Intent.ACTION_SEND).setType("application/octet-stream").setPackage(pkg)
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(flags))
            return "send"
        } catch (e: Exception) { }
        return try {
            startActivity(packageManager.getLaunchIntentForPackage(pkg)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "launch"
        } catch (e: Exception) { "none" }
    }


    private fun goFullscreen() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                or android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let {
                it.hide(android.view.WindowInsets.Type.systemBars())
                it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) goFullscreen()
    }

    override fun onResume() {
        super.onResume()
        goFullscreen()
    }


    private fun betterName(url: String, cd: String?, mime: String?): String {
        val g = URLUtil.guessFileName(url, cd, mime)
        if (!g.endsWith(".bin", true)) return g
        val seg = Uri.parse(url).lastPathSegment ?: return g
        return if (Regex("""\.(exe|msi|zip|apk|7z|rar)$""", RegexOption.IGNORE_CASE).containsMatchIn(seg)) seg else g
    }

    private var pendingDl: Array<String?>? = null

    private fun toastUi(t: String) = js("window.toast&&toast(" + JSONObject.quote(t) + ")")

    private fun startDownload(url: String, ua: String?, cd: String?, mime: String?) {
        if (!(url.startsWith("http://") || url.startsWith("https://"))) {
            toastUi("Эту ссылку скачать нельзя (не http/https)")
            return
        }
        val name = betterName(url, cd, mime)
        runOnUiThread {
            android.app.AlertDialog.Builder(this)
                .setTitle("Разрешить скачивание?")
                .setMessage(name + "\n" + (Uri.parse(url).host ?: ""))
                .setPositiveButton("Скачать") { _, _ -> doDownload(url, ua, cd, mime) }
                .setNegativeButton("Отмена", null)
                .show()
        }
    }

    private fun doDownload(url: String, ua: String?, cd: String?, mime: String?) {
        if (!(url.startsWith("http://") || url.startsWith("https://"))) {
            toastUi("Эту ссылку скачать нельзя (не http/https)")
            return
        }
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingDl = arrayOf(url, ua, cd, mime)
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 2)
            return
        }
        try {
            val name = betterName(url, cd, mime)
            val req = DownloadManager.Request(Uri.parse(url))
                .setMimeType(mime)
                .setTitle(name)
                .addRequestHeader("User-Agent", ua ?: DESKTOP_UA)
                .addRequestHeader("Referer", br.url ?: url)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            CookieManager.getInstance().getCookie(url)?.let { req.addRequestHeader("Cookie", it) }
            val id = dm.enqueue(req)
            tracked[id] = name
            poll()
        } catch (e: Exception) {
            toastUi("Не удалось начать загрузку: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 2) {
            val p = pendingDl
            pendingDl = null
            if (p != null) {
                if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED)
                    doDownload(p[0]!!, p[1], p[2], p[3])
                else toastUi("Без разрешения на файлы скачать нельзя")
            }
        }
    }

    private fun js(code: String) = ui.post { ui.evaluateJavascript(code, null) }

    private fun push(p: Int) {
        val url = JSONObject.quote(br.url ?: "")
        val title = JSONObject.quote(br.title ?: "")
        js("window.onNav&&onNav($url,$title,${br.canGoBack()},${br.canGoForward()},$p)")
    }

    private fun poll() {
        handler.removeCallbacks(pollTask)
        handler.postDelayed(pollTask, 400)
    }

    private val pollTask = object : Runnable {
        override fun run() {
            val it = tracked.entries.iterator()
            var active = false
            while (it.hasNext()) {
                val (id, name) = it.next()
                val c = dm.query(DownloadManager.Query().setFilterById(id))
                if (c.moveToFirst()) {
                    val st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    val got = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    val tot = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    val done = st == DownloadManager.STATUS_SUCCESSFUL
                    val fail = st == DownloadManager.STATUS_FAILED
                    val pct = if (done) 100 else if (tot > 0) (got * 100 / tot).toInt() else 0
                    js("window.onDl&&onDl($id,${JSONObject.quote(name)},$pct,$done,$fail,${if (tot > 0) tot else got})")
                    if (done || fail) it.remove() else active = true
                } else it.remove()
                c.close()
            }
            if (active) handler.postDelayed(this, 500)
        }
    }

    inner class Bridge {
        @JavascriptInterface fun show(x: Double, y: Double, w: Double, h: Double) = runOnUiThread {
            val d = resources.displayMetrics.density
            val lp = FrameLayout.LayoutParams((w * d).toInt(), (h * d).toInt())
            lp.leftMargin = (x * d).toInt(); lp.topMargin = (y * d).toInt()
            br.layoutParams = lp
            br.visibility = android.view.View.VISIBLE
            brVisible = true
        }
        @JavascriptInterface fun runExe(name: String): String = toWinlator(name)
        @JavascriptInterface fun hide() = runOnUiThread { br.visibility = android.view.View.GONE; brVisible = false }
        @JavascriptInterface fun load(u: String) = runOnUiThread { br.loadUrl(u) }
        @JavascriptInterface fun back() = runOnUiThread { if (br.canGoBack()) br.goBack() }
        @JavascriptInterface fun fwd() = runOnUiThread { if (br.canGoForward()) br.goForward() }
        @JavascriptInterface fun reload() = runOnUiThread { br.reload() }
        @JavascriptInterface fun saveAsset(name: String) {
            if (name != "Yandex.exe") return
            if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                runOnUiThread { requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1) }
                js("window.onSaved&&onSaved('$name',false,0)")
                return
            }
            Thread {
                var ok = false
                var size = 0L
                try {
                    assets.open(name).use { input ->
                        if (Build.VERSION.SDK_INT >= 29) {
                            val v = ContentValues().apply {
                                put(MediaStore.Downloads.DISPLAY_NAME, name)
                                put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                            }
                            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
                            contentResolver.openOutputStream(uri)!!.use { size = input.copyTo(it) }
                        } else {
                            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                            dir.mkdirs()
                            java.io.File(dir, name).outputStream().use { size = input.copyTo(it) }
                        }
                        ok = true
                    }
                } catch (e: Exception) { }
                js("window.onSaved&&onSaved('$name',$ok,$size)")
            }.start()
        }
        @JavascriptInterface fun openDownloads() = runOnUiThread {
            startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        @JavascriptInterface fun openFile(id: String) = runOnUiThread {
            try {
                val i = id.toLong()
                val uri = dm.getUriForDownloadedFile(i)
                val mime = dm.getMimeTypeForDownloadedFile(i) ?: "*/*"
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (brVisible && br.canGoBack()) br.goBack() else super.onBackPressed()
    }
}
