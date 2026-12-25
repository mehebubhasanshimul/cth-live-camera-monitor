package com.cyberteamhelp.livecameramonitor

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.widget.Toast
import java.io.ByteArrayInputStream
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import org.json.JSONObject

/**
 * Stable WebView host (v2.4.0):
 * - No camera permission request at launch (only when user picks Camera mode).
 * - Assets served over https://appassets.androidplatform.net via shouldInterceptRequest
 *   (secure origin for getUserMedia + ES module import; no file:// universal access).
 * - Renderer-process-gone recovery instead of "keeps stopping".
 * - Nullable WebView + guarded lifecycle, safe destroy.
 */
class MainActivity : Activity() {
    private var web: WebView? = null

    inner class Bridge {
        @JavascriptInterface
        fun hasCameraPermission(): Boolean =
            checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

        @JavascriptInterface
        fun openUrl(url: String) {
            runOnUiThread {
                try {
                    if (url.startsWith("https://")) {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                } catch (_: Exception) { }
            }
        }

        @JavascriptInterface
        fun shareText(text: String) {
            runOnUiThread {
                try {
                    val i = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    startActivity(Intent.createChooser(i, "SUPER POWER CAMERA"))
                } catch (_: Exception) { }
            }
        }

        @JavascriptInterface
        fun saveFile(name: String, mime: String, base64: String) {
            Thread {
                try {
                    val bytes = Base64.decode(base64, Base64.DEFAULT)
                    val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    if (Build.VERSION.SDK_INT >= 29) {
                        val values = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, safe)
                            put(MediaStore.Downloads.MIME_TYPE, mime)
                            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        }
                        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                            ?: throw Exception("Downloads খোলা যায়নি")
                        contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                            ?: throw Exception("লেখা যায়নি")
                    } else {
                        val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                        java.io.File(dir, safe).writeBytes(bytes)
                    }
                    runOnUiThread { Toast.makeText(this@MainActivity, "সেভ হয়েছে: Downloads/$safe", Toast.LENGTH_LONG).show() }
                } catch (e: Exception) {
                    runOnUiThread { Toast.makeText(this@MainActivity, "সেভ হয়নি: " + e.message, Toast.LENGTH_LONG).show() }
                }
            }.start()
        }

        @JavascriptInterface
        fun appVersion(): String = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName ?: "3.4.0"
        } catch (_: Exception) { "3.4.0" }

        /** In-app update: download the release APK and open the system installer.
         *  Same package + stable signing key => in-place update, no uninstall. */
        @JavascriptInterface
        fun downloadInstall(url: String) {
            if (!url.startsWith("https://github.com/mehebubhasanshimul/cth-live-camera-monitor/")) return
            Thread {
                try {
                    if (Build.VERSION.SDK_INT >= 26 &&
                        !packageManager.canRequestPackageInstalls()
                    ) {
                        runOnUiThread {
                            Toast.makeText(
                                this@MainActivity,
                                "আগে 'Install unknown apps' Allow করো, তারপর আবার আপডেট চাপো",
                                Toast.LENGTH_LONG
                            ).show()
                            try {
                                startActivity(
                                    Intent(
                                        android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.parse("package:$packageName")
                                    )
                                )
                            } catch (_: Exception) { }
                        }
                        return@Thread
                    }
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "আপডেট ডাউনলোড হচ্ছে… একটু অপেক্ষা করো", Toast.LENGTH_LONG).show()
                    }
                    val dir = java.io.File(cacheDir, "updates").apply { mkdirs() }
                    val apk = java.io.File(dir, "app-debug.apk")
                    // Manual redirect follow: GitHub releases redirect to a
                    // different host, which HttpURLConnection may not follow.
                    var current = url
                    var done = false
                    for (hop in 0..6) {
                        val conn = java.net.URL(current).openConnection() as java.net.HttpURLConnection
                        conn.instanceFollowRedirects = false
                        conn.connectTimeout = 20000
                        conn.readTimeout = 60000
                        conn.setRequestProperty("User-Agent", "SUPER-POWER-CAMERA")
                        val code = conn.responseCode
                        if (code in 300..399) {
                            val loc = conn.getHeaderField("Location")
                                ?: throw Exception("Redirect পাওয়া যায়নি")
                            current = java.net.URL(java.net.URL(current), loc).toString()
                            conn.disconnect()
                            continue
                        }
                        if (code != 200) throw Exception("সার্ভার HTTP $code")
                        conn.inputStream.use { input ->
                            apk.outputStream().use { output -> input.copyTo(output) }
                        }
                        done = true
                        break
                    }
                    if (!done) throw Exception("অনেক বেশি redirect")
                    if (apk.length() < 10000) throw Exception("ডাউনলোড অসম্পূর্ণ")
                    val head = ByteArray(2)
                    apk.inputStream().use { it.read(head) }
                    if (head[0] != 'P'.code.toByte() || head[1] != 'K'.code.toByte())
                        throw Exception("APK ফাইল ঠিক নেই, আবার চেষ্টা করো")
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        this@MainActivity,
                        "com.cyberteamhelp.livecameramonitor.fileprovider",
                        apk
                    )
                    runOnUiThread {
                        try {
                            val i = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, "application/vnd.android.package-archive")
                                addFlags(
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                        Intent.FLAG_ACTIVITY_NEW_TASK
                                )
                            }
                            startActivity(i)
                        } catch (e: Exception) {
                            Toast.makeText(
                                this@MainActivity,
                                "Install খোলা যায়নি: " + e.message,
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        Toast.makeText(
                            this@MainActivity,
                            "আপডেট ডাউনলোড হয়নি: " + e.message,
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }.start()
        }


        /** WiFi signal for the overlay. SSID may be "<unknown ssid>" without
         *  location permission on newer Android; RSSI/speed still work. */
        @JavascriptInterface
        fun wifiInfo(): String {
            return try {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                val caps = cm.getNetworkCapabilities(cm.activeNetwork)
                val onWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION") val info = wm.connectionInfo
                val o = JSONObject()
                o.put("connected", onWifi)
                if (onWifi && info != null) {
                    val ssid = (info.ssid ?: "").trim('"')
                    o.put("ssid", if (ssid.isEmpty() || ssid == "<unknown ssid>") "WiFi" else ssid)
                    o.put("rssi", info.rssi)
                    o.put("linkSpeedMbps", info.linkSpeed)
                    if (Build.VERSION.SDK_INT >= 21) o.put("frequencyMhz", info.frequency)
                    val ip = info.ipAddress
                    if (ip != 0) o.put("ip", "%d.%d.%d.%d".format(ip and 0xff, ip shr 8 and 0xff, ip shr 16 and 0xff, ip shr 24 and 0xff))
                }
                o.toString()
            } catch (_: Exception) { "{\"connected\":false}" }
        }

        /** Optional location for Satellite screen distance/pass. Only asked
         *  when the user taps the location button; never at launch. */
        @JavascriptInterface
        fun requestLocation() {
            runOnUiThread {
                try {
                    val ok = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                        checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    if (ok) notifyLocationPermission(true)
                    else requestPermissions(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        ), 8
                    )
                } catch (_: Exception) { notifyLocationPermission(false) }
            }
        }

        /** True fullscreen (immersive) — this is an app, not a browser. */
        @JavascriptInterface
        fun setFullscreen(on: Boolean) {
            runOnUiThread {
                try {
                    if (on) hideSystemBars()
                    else if (Build.VERSION.SDK_INT >= 30) {
                        window.insetsController?.show(
                            WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    }
                } catch (_: Exception) { }
            }
        }

        @JavascriptInterface
        fun requestCamera() {
            runOnUiThread {
                try {
                    if (hasCameraPermission()) notifyCameraPermission(true)
                    else requestPermissions(arrayOf(Manifest.permission.CAMERA), 7)
                } catch (_: Exception) { notifyCameraPermission(false) }
            }
        }
    }

    private fun notifyLocationPermission(granted: Boolean) {
        try {
            web?.evaluateJavascript(
                "window.__cthLocationPermission && window.__cthLocationPermission($granted)", null
            )
        } catch (_: Exception) { }
    }

    private fun notifyCameraPermission(granted: Boolean) {
        try {
            web?.evaluateJavascript(
                "window.__cthCameraPermission && window.__cthCameraPermission($granted)", null
            )
        } catch (_: Exception) { }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 8) {
            val granted = grantResults.any { it == PackageManager.PERMISSION_GRANTED }
            notifyLocationPermission(granted)
            val cb = pendingGeoCallback
            pendingGeoCallback = null
            try { cb?.invoke(pendingGeoOrigin, granted, false) } catch (_: Exception) { }
        }
        if (requestCode == 7) {
            val granted = grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            // Resolve the JS promise only after Android has actually decided,
            // so getUserMedia never races ahead of the permission dialog.
            notifyCameraPermission(granted)
            val pending = pendingPermissionRequest
            pendingPermissionRequest = null
            try {
                if (pending != null) {
                    val wanted = pending.resources.filter {
                        it == PermissionRequest.RESOURCE_VIDEO_CAPTURE ||
                        it == PermissionRequest.RESOURCE_AUDIO_CAPTURE
                    }.toTypedArray()
                    if (granted && wanted.isNotEmpty()) pending.grant(wanted) else pending.deny()
                }
            } catch (_: Exception) { }
        }
    }

    private var pendingPermissionRequest: PermissionRequest? = null
    private var pendingGeoOrigin: String? = null
    private var pendingGeoCallback: android.webkit.GeolocationPermissions.Callback? = null

    private fun hideSystemBars() {
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                window.attributes.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= 30) {
                window.setDecorFitsSystemWindows(false)
                window.insetsController?.apply {
                    hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                    systemBarsBehavior =
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                )
            }
        } catch (_: Exception) { }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try { window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) } catch (_: Exception) { }
        hideSystemBars()
        createWebView()
    }

    private fun createWebView() {
        val w = WebView(this)
        w.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        )
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = false
            useWideViewPort = true
            textZoom = 100
            builtInZoomControls = false
            displayZoomControls = false
            setSupportZoom(false)
            cacheMode = WebSettings.LOAD_DEFAULT
            allowFileAccess = false
            allowContentAccess = false
        }
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView, request: WebResourceRequest
            ): WebResourceResponse? {
                val url = request.url
                if (url.host != "appassets.androidplatform.net") return null
                val path = (url.path ?: "").removePrefix("/assets/")
                if (path.isEmpty() || path.contains("..")) return null
                return try {
                    val mime = when {
                        path.endsWith(".html") -> "text/html"
                        path.endsWith(".js") -> "text/javascript"
                        path.endsWith(".json") -> "application/json"
                        path.endsWith(".svg") -> "image/svg+xml"
                        path.endsWith(".png") -> "image/png"
                        path.endsWith(".jpg") || path.endsWith(".jpeg") -> "image/jpeg"
                        path.endsWith(".webp") -> "image/webp"
                        else -> "application/octet-stream"
                    }
                    WebResourceResponse(mime, "UTF-8", assets.open(path))
                } catch (_: Exception) {
                    WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
                        mapOf("Access-Control-Allow-Origin" to "*"),
                        ByteArrayInputStream(ByteArray(0)))
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // WebView renderer died (common on HyperOS) — recreate instead of crashing the app.
                try {
                    (view.parent as? ViewGroup)?.removeView(view)
                    view.destroy()
                } catch (_: Exception) { }
                if (web === view) web = null
                createWebView()
                return true
            }
        }
        w.settings.setGeolocationEnabled(true)
        w.webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: android.webkit.GeolocationPermissions.Callback?
            ) {
                runOnUiThread {
                    try {
                        val ok = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                        if (ok) callback?.invoke(origin, true, false)
                        else {
                            pendingGeoOrigin = origin
                            pendingGeoCallback = callback
                            requestPermissions(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                ), 8
                            )
                        }
                    } catch (_: Exception) {
                        try { callback?.invoke(origin, false, false) } catch (_: Exception) { }
                    }
                }
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    try {
                        val wanted = request.resources.filter {
                            it == PermissionRequest.RESOURCE_VIDEO_CAPTURE ||
                            it == PermissionRequest.RESOURCE_AUDIO_CAPTURE
                        }.toTypedArray()
                        val granted = checkSelfPermission(Manifest.permission.CAMERA) ==
                            PackageManager.PERMISSION_GRANTED &&
                            checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                        if (wanted.isNotEmpty() && granted) request.grant(wanted)
                        else if (wanted.isNotEmpty()) {
                            // Ask Android first (camera+mic for video call),
                            // then grant/deny this WebView request.
                            pendingPermissionRequest = request
                            requestPermissions(
                                arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO), 7)
                        } else request.deny()
                    } catch (_: Exception) {
                        try { request.deny() } catch (_: Exception) { }
                    }
                }
            }
        }
        try { w.addJavascriptInterface(Bridge(), "AndroidBridge") } catch (_: Exception) { }
        web = w
        setContentView(w)
        w.loadUrl("https://appassets.androidplatform.net/assets/index.html")
    }

    override fun onPause() {
        super.onPause()
        try { web?.onPause() } catch (_: Exception) { }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        try { web?.onResume() } catch (_: Exception) { }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val w = web
        if (w == null) { super.onBackPressed(); return }
        // Close the topmost in-app panel first; exit only when nothing is open.
        w.evaluateJavascript(
            "(function(){try{return window.__cthBack?window.__cthBack():false}catch(e){return false}})()"
        ) { result ->
            if (result != "true") {
                @Suppress("DEPRECATION") super.onBackPressed()
            }
        }
    }

    override fun onDestroy() {
        try {
            web?.let { w ->
                (w.parent as? ViewGroup)?.removeView(w)
                w.stopLoading()
                w.destroy()
            }
        } catch (_: Exception) { }
        web = null
        super.onDestroy()
    }
}
