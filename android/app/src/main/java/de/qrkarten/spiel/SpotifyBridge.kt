package de.qrkarten.spiel

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.Connector
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.protocol.client.Subscription
import com.spotify.protocol.types.PlayerState
import org.json.JSONObject

/**
 * Verbindung zur installierten Spotify-App (App Remote SDK).
 * Spotify spielt im Hintergrund, die App zeigt keine Songinfos an.
 * Die Weboberfläche ruft diese Methoden über window.AndroidSpotify auf
 * und bekommt Antworten über window.onNative(json).
 */
class SpotifyBridge(
    private val activity: Activity,
    private val emitJs: (String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private var remote: SpotifyAppRemote? = null
    private var connecting = false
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

    private fun connectedRemote(): SpotifyAppRemote? = remote?.takeIf { it.isConnected }

    @JavascriptInterface
    fun isSpotifyInstalled(): Boolean = SpotifyAppRemote.isSpotifyInstalled(activity)

    @JavascriptInterface
    fun isConnected(): Boolean = remote?.isConnected == true

    @JavascriptInterface
    fun connect(id: String, redirect: String) {
        main.post {
            clientId = id.trim()
            redirectUri = redirect.trim()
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
            emit("connectError", JSONObject().put("kind", "NoClientId").put("message", "Keine Client ID"))
            return
        }
        connecting = true
        val params = ConnectionParams.Builder(clientId)
            .setRedirectUri(redirectUri)
            .showAuthView(true)
            .build()
        SpotifyAppRemote.connect(activity, params, object : Connector.ConnectionListener {
            override fun onConnected(appRemote: SpotifyAppRemote) {
                connecting = false
                remote = appRemote
                subscribe(appRemote)
                emit("connected")
                runAfterConnect()
            }

            override fun onFailure(error: Throwable) {
                connecting = false
                remote = null
                afterConnect = null
                emit(
                    "connectError",
                    JSONObject().put("kind", error.javaClass.simpleName).put("message", error.message ?: "")
                )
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
            if (pos > 1000L) connectedRemote()?.playerApi?.seekTo(pos) else pos = 0L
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
        r.playerApi.play(uri)
            .setResultCallback {
                if (!isTrack && token == playToken) emit("started", JSONObject().put("start", 0))
            }
            .setErrorCallback { e ->
                if (token == playToken) {
                    pending = null
                    emit("playError", JSONObject().put("message", e.message ?: e.javaClass.simpleName))
                }
            }
        // Falls Spotify den Songwechsel nicht meldet: nach 6 s trotzdem als gestartet melden
        main.postDelayed({
            val p = pending
            if (p != null && p.token == token) {
                pending = null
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

    fun disconnect() {
        stateSub?.cancel()
        stateSub = null
        remote?.let { SpotifyAppRemote.disconnect(it) }
        remote = null
    }
}
