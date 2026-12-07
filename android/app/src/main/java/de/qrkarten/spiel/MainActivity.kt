package de.qrkarten.spiel

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.window.OnBackInvokedDispatcher
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject

class MainActivity : Activity() {

    companion object {
        private const val HOST = "appassets.androidplatform.net"
        private const val START_URL = "https://$HOST/assets/index.html"
        private const val REQ_CAMERA = 7
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    }

    private lateinit var root: FrameLayout
    private lateinit var web: WebView
    private lateinit var spotify: SpotifyBridge
    private lateinit var chrome: Chrome
    private var pendingPermission: PermissionRequest? = null
    private var pageReady = false
    private var pendingAuth: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        root = FrameLayout(this)
        root.setBackgroundColor(Color.parseColor("#0F1614"))
        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#0F1614"))
        root.addView(web, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)

        // Ab Android 15 zeichnet die App unter Status- und Navigationsleiste: Abstand selbst setzen
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener { v, insets ->
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, b.bottom)
                insets
            }
        }

        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        spotify = SpotifyBridge(this) { js -> runOnUiThread { web.evaluateJavascript(js, null) } }

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
        }
        web.addJavascriptInterface(spotify, "AndroidSpotify")

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)

            override fun onPageFinished(view: WebView, url: String) {
                pageReady = true
                pendingAuth?.let { deliverAuth(it) }
                pendingAuth = null
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                if (request.url.host == HOST) return false
                openExternal(request.url)
                return true
            }
        }
        chrome = Chrome()
        web.webChromeClient = chrome

        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
        }

        web.loadUrl(START_URL)
        handleAuthIntent(intent)
    }

    /* ---------- Rückkehr aus dem Browser (rille://auth?code=…) ---------- */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAuthIntent(intent)
    }

    private fun handleAuthIntent(i: Intent?) {
        val u = i?.data ?: return
        if (u.scheme != "rille" || u.host != "auth") return
        val q = u.encodedQuery ?: ""
        if (pageReady) deliverAuth(q) else pendingAuth = q
    }

    private fun deliverAuth(q: String) {
        web.evaluateJavascript("window.onAuthRedirect && window.onAuthRedirect(" + JSONObject.quote(q) + ")", null)
    }

    private fun openExternal(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
        }
    }

    private fun handleBack() {
        if (chrome.isFullscreen()) {
            chrome.onHideCustomView()
            return
        }
        web.evaluateJavascript("(window.appBack && window.appBack()) ? '1' : '0'") { r ->
            if (r != "\"1\"") finish()
        }
    }

    @Deprecated("Nur für Android 12 und älter")
    override fun onBackPressed() {
        handleBack()
    }

    /* ---------- Rückmeldung der Spotify-Anmeldung ---------- */
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == SpotifyBridge.REQ_AUTH) spotify.onAuthResult(resultCode, data)
    }

    /* ---------- Kamera-Erlaubnis für den Scanner ---------- */
    private fun handlePermission(request: PermissionRequest) {
        val wantsCamera = request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
        if (!wantsCamera || request.origin.host != HOST) {
            request.deny()
            return
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            request.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
        } else {
            pendingPermission?.deny()
            pendingPermission = request
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_CAMERA) return
        val r = pendingPermission ?: return
        pendingPermission = null
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            r.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
        } else {
            r.deny()
        }
    }

    /* ---------- Vollbild für YouTube ---------- */
    private inner class Chrome : WebChromeClient() {
        private var customView: View? = null
        private var customCallback: CustomViewCallback? = null

        fun isFullscreen(): Boolean = customView != null

        // kein graues Standardbild mit Play-Knopf, solange Kamera oder Video laden
        override fun getDefaultVideoPoster(): Bitmap? = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

        override fun onPermissionRequest(request: PermissionRequest) {
            runOnUiThread { handlePermission(request) }
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (customView != null) {
                callback.onCustomViewHidden()
                return
            }
            customView = view
            customCallback = callback
            view.setBackgroundColor(Color.BLACK)
            root.addView(view, FrameLayout.LayoutParams(MATCH, MATCH))
            web.visibility = View.GONE
        }

        override fun onHideCustomView() {
            val v = customView ?: return
            root.removeView(v)
            customView = null
            web.visibility = View.VISIBLE
            customCallback?.onCustomViewHidden()
            customCallback = null
        }
    }

    override fun onDestroy() {
        spotify.disconnect()
        web.destroy()
        super.onDestroy()
    }
}
