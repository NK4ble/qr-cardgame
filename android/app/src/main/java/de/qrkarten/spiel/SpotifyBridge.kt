package de.qrkarten.spiel

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRouter
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.webkit.JavascriptInterface
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.Connector
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.protocol.client.Subscription
import com.spotify.protocol.types.PlayerState
import com.spotify.sdk.android.auth.AuthorizationClient
import com.spotify.sdk.android.auth.AuthorizationRequest
import com.spotify.sdk.android.auth.AuthorizationResponse
import org.json.JSONObject

/**
 * Verbindung zur installierten Spotify-App (App Remote SDK).
 * Ablauf: einmalig Zustimmung über die Spotify-Anmeldung holen, danach App Remote verbinden.
 * Spotify spielt im Hintergrund, die App zeigt keine Songinfos an.
 * Die Weboberfläche ruft diese Methoden über window.AndroidSpotify auf
 * und bekommt Antworten über window.onNative(json).
 */
class SpotifyBridge(
    private val activity: Activity,
    private val emitJs: (String) -> Unit
) {
    companion object {
        const val REQ_AUTH = 4711
        private const val CONNECT_TIMEOUT_MS = 20000L
    }

    private val main = Handler(Looper.getMainLooper())
    private val prefs = activity.getSharedPreferences("spotify", Context.MODE_PRIVATE)
    private var remote: SpotifyAppRemote? = null
    private var connecting = false
    private var attempt = 0
    private var clientId = ""
    private var redirectUri = ""
    private var stateSub: Subscription<PlayerState>? = null
    private var pending: Pending? = null
    private var playToken = 0
    private var afterConnect: (() -> Unit)? = null

    private class Pending(val uri: String, val frac: Double, val leadMs: Long, val token: Int)

    private fun emit(type: String, data: JSONObject = JSONObject()) {
        data.put("type", type)
        emitJs("window.onNative && window.onNative(" + JSONObject.quote(data.toString()) + ")")
    }

    private fun progress(msg: String) = emit("progress", JSONObject().put("message", msg))

    private fun fail(kind: String, msg: String) {
        connecting = false
        attempt++
        afterConnect = null
        emit("connectError", JSONObject().put("kind", kind).put("message", msg))
    }

    private fun connectedRemote(): SpotifyAppRemote? = remote?.takeIf { it.isConnected }

    private fun authorizedFor(id: String) = prefs.getString("authFor", "") == id

    @JavascriptInterface
    fun isSpotifyInstalled(): Boolean = SpotifyAppRemote.isSpotifyInstalled(activity)

    @JavascriptInterface
    fun isConnected(): Boolean = remote?.isConnected == true

    /** Versionsnummer der App (für den Update-Hinweis) */
    @JavascriptInterface
    fun appVersion(): Int {
        val pi = activity.packageManager.getPackageInfo(activity.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else {
            @Suppress("DEPRECATION")
            pi.versionCode
        }
    }

    /** Öffnet die Android-Auswahl der Tonausgabe für Spotify (ab Android 11), sonst die Bluetooth-Einstellungen */
    @JavascriptInterface
    fun openOutputPicker(): Boolean {
        if (Build.VERSION.SDK_INT < 30) {
            openBluetoothSettings()
            return false
        }
        return try {
            val i = Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG")
                .setPackage("com.android.systemui")
                .putExtra("package_name", "com.spotify.music")
            activity.sendBroadcast(i)
            true
        } catch (e: Exception) {
            openBluetoothSettings()
            false
        }
    }

    /** Öffnet die Spotify-Anmeldung im Browser (nur Spotify-Adressen) */
    @JavascriptInterface
    fun openUrl(url: String) {
        if (!url.startsWith("https://accounts.spotify.com/")) return
        main.post {
            try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e: Exception) {
            }
        }
    }

    @JavascriptInterface
    fun openBluetoothSettings() {
        main.post {
            try {
                activity.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            } catch (e: Exception) {
            }
        }
    }

    /** Aktuelle Tonausgabe für Musik, z. B. "bt:JBL Flip 5", "wired:Kopfhörer" oder "speaker:Handy-Lautsprecher" */
    @JavascriptInterface
    fun audioOutput(): String {
        return try {
            val am = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            // ab Android 13: das Gerät, auf das Musik gerade wirklich geleitet wird
            if (Build.VERSION.SDK_INT >= 33) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
                val dev = am.getAudioDevicesForAttributes(attrs).firstOrNull()
                if (dev != null) return describe(dev.type, dev.productName?.toString())
            }
            // ältere Versionen: ausgewählte Audio-Route
            @Suppress("DEPRECATION")
            val mr = activity.getSystemService(Context.MEDIA_ROUTER_SERVICE) as MediaRouter
            val route = mr.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO)
            val name = route.getName(activity)?.toString()?.trim().orEmpty()
            when (route.deviceType) {
                MediaRouter.RouteInfo.DEVICE_TYPE_BLUETOOTH -> "bt:" + name.ifEmpty { "Bluetooth" }
                MediaRouter.RouteInfo.DEVICE_TYPE_SPEAKER -> "speaker:Handy-Lautsprecher"
                else -> {
                    val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    if (outs.any { it.type in WIRED }) "wired:Kopfhörer (Kabel)" else "speaker:" + name.ifEmpty { "Handy-Lautsprecher" }
                }
            }
        } catch (e: Exception) {
            ""
        }
    }

    private val BT = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 26, 27, 30) // 26/27/30 = BLE-Audio
    private val WIRED = setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE
    )

    private fun describe(type: Int, product: String?): String {
        val name = product?.trim().orEmpty()
        return when (type) {
            in BT -> "bt:" + name.ifEmpty { "Bluetooth" }
            in WIRED -> "wired:Kopfhörer (Kabel)"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "speaker:Handy-Lautsprecher"
            AudioDeviceInfo.TYPE_HDMI -> "speaker:HDMI"
            else -> "speaker:" + name.ifEmpty { "Andere Ausgabe" }
        }
    }

    @JavascriptInterface
    fun connect(id: String, redirect: String, force: Boolean) {
        main.post {
            clientId = id.trim()
            redirectUri = redirect.trim()
            if (force && connecting) {
                connecting = false
                attempt++
            }
            doConnect()
        }
    }

    private fun doConnect() {
        if (connectedRemote() != null) {
            emit("connected")
            runAfterConnect()
            return
        }
        if (connecting) return
        if (clientId.isEmpty()) {
            fail("NoClientId", "Keine Client ID")
            return
        }
        if (!SpotifyAppRemote.isSpotifyInstalled(activity)) {
            fail("CouldNotFindSpotifyApp", "Spotify-App nicht gefunden")
            return
        }
        connecting = true
        if (authorizedFor(clientId)) startRemote() else authorize()
    }

    /** Schritt 1: Zustimmung über die Spotify-Anmeldung (öffnet kurz ein Spotify-Fenster) */
    private fun authorize() {
        progress("Spotify-Zustimmung wird geöffnet …")
        try {
            val req = AuthorizationRequest.Builder(clientId, AuthorizationResponse.Type.TOKEN, redirectUri)
                .setScopes(arrayOf("app-remote-control"))
                .setShowDialog(false)
                .build()
            AuthorizationClient.openLoginActivity(activity, REQ_AUTH, req)
        } catch (e: Exception) {
            fail("AuthError", e.message ?: e.javaClass.simpleName)
        }
    }

    /** Wird von MainActivity.onActivityResult aufgerufen */
    fun onAuthResult(resultCode: Int, data: Intent?) {
        val resp = AuthorizationClient.getResponse(resultCode, data)
        when (resp.type) {
            AuthorizationResponse.Type.TOKEN -> {
                prefs.edit().putString("authFor", clientId).apply()
                startRemote()
            }
            AuthorizationResponse.Type.ERROR -> fail("AuthError", resp.error ?: "unbekannter Fehler")
            else -> fail("AuthCancelled", "Anmeldung abgebrochen")
        }
    }

    /** Schritt 2: Verbindung zur Spotify-App */
    private fun startRemote() {
        connecting = true
        val my = ++attempt
        progress("Verbinde mit der Spotify-App …")
        val params = ConnectionParams.Builder(clientId)
            .setRedirectUri(redirectUri)
            .showAuthView(true)
            .build()
        main.postDelayed({
            if (connecting && my == attempt) {
                fail("Timeout", "Spotify antwortet nicht")
            }
        }, CONNECT_TIMEOUT_MS)
        SpotifyAppRemote.connect(activity, params, object : Connector.ConnectionListener {
            override fun onConnected(appRemote: SpotifyAppRemote) {
                connecting = false
                attempt++
                remote = appRemote
                subscribe(appRemote)
                emit("connected")
                runAfterConnect()
            }

            override fun onFailure(error: Throwable) {
                if (my != attempt) return
                remote = null
                val kind = error.javaClass.simpleName
                if (kind == "UserNotAuthorizedException") prefs.edit().remove("authFor").apply()
                fail(kind, error.message ?: "")
            }
        })
    }

    private fun runAfterConnect() {
        val f = afterConnect
        afterConnect = null
        f?.invoke()
    }

    private fun subscribe(r: SpotifyAppRemote) {
        stateSub?.cancel()
        val sub = r.playerApi.subscribeToPlayerState()
        sub.setEventCallback { st -> onState(st) }
        stateSub = sub
    }

    /** Wartet, bis der neue Song wirklich läuft, und springt dann an die zufällige Stelle. */
    private fun onState(st: PlayerState) {
        val p = pending ?: return
        val track = st.track ?: return
        if (track.uri != p.uri || track.duration <= 0) return
        pending = null
        var pos = 0L
        if (p.frac > 0.0) {
            val maxStart = (track.duration - p.leadMs - 3000L).coerceAtLeast(0L)
            pos = (maxStart * p.frac).toLong()
            val r = connectedRemote()
            if (pos > 1000L && r != null) {
                // erst nach dem Sprung wieder laut, damit der Songanfang nicht zu hören ist
                r.playerApi.seekTo(pos)
                    .setResultCallback { main.postDelayed({ unmuteMusic() }, 350) }
                    .setErrorCallback { _ -> unmuteMusic() }
            } else {
                pos = 0L
                unmuteMusic()
            }
        } else {
            unmuteMusic()
        }
        emit("started", JSONObject().put("start", pos))
    }

    @JavascriptInterface
    fun play(uri: String, frac: Double, leadMs: Double) {
        main.post { doPlay(uri, frac, leadMs.toLong()) }
    }

    private fun doPlay(uri: String, frac: Double, leadMs: Long) {
        val r = connectedRemote()
        if (r == null) {
            afterConnect = { doPlay(uri, frac, leadMs) }
            doConnect()
            return
        }
        val token = ++playToken
        val isTrack = uri.startsWith("spotify:track:")
        pending = if (isTrack) Pending(uri, frac.coerceIn(0.0, 1.0), leadMs, token) else null
        if (isTrack && frac > 0.0) muteMusic()
        r.playerApi.play(uri)
            .setResultCallback {
                if (!isTrack && token == playToken) emit("started", JSONObject().put("start", 0))
            }
            .setErrorCallback { e ->
                if (token == playToken) {
                    pending = null
                    unmuteMusic()
                    emit("playError", JSONObject().put("message", e.message ?: e.javaClass.simpleName))
                }
            }
        // Falls Spotify den Songwechsel nicht meldet: nach 6 s trotzdem als gestartet melden
        main.postDelayed({
            val p = pending
            if (p != null && p.token == token) {
                pending = null
                unmuteMusic()
                emit("started", JSONObject().put("start", 0))
            }
        }, 6000)
    }

    @JavascriptInterface
    fun pause() {
        main.post { connectedRemote()?.playerApi?.pause() }
    }

    @JavascriptInterface
    fun resume() {
        main.post {
            val r = connectedRemote()
            if (r != null) r.playerApi.resume() else {
                afterConnect = { connectedRemote()?.playerApi?.resume() }
                doConnect()
            }
        }
    }

    @JavascriptInterface
    fun seek(ms: Double) {
        main.post { connectedRemote()?.playerApi?.seekTo(ms.toLong()) }
    }

    /* ---------- Ton kurz stumm, solange Spotify an die zufällige Stelle springt ---------- */
    private var mutedByUs = false
    private var muteToken = 0

    private fun audio(): AudioManager = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun muteMusic() {
        try {
            val am = audio()
            if (!mutedByUs && !am.isStreamMute(AudioManager.STREAM_MUSIC)) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                mutedByUs = true
                val t = ++muteToken
                // Sicherheitsnetz: spätestens nach 8 s wieder laut
                main.postDelayed({ if (t == muteToken) unmuteMusic() }, 8000)
            }
        } catch (e: Exception) {
            mutedByUs = false
        }
    }

    private fun unmuteMusic() {
        if (!mutedByUs) return
        mutedByUs = false
        try {
            audio().adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
        } catch (e: Exception) {
        }
    }

    fun disconnect() {
        unmuteMusic()
        stateSub?.cancel()
        stateSub = null
        remote?.let { SpotifyAppRemote.disconnect(it) }
        remote = null
    }
}
