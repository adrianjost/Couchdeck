package dev.adrianjost.lightbar

import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Minimal Home Assistant WebSocket client: authenticates, loads the states of every entity
 * LightBar can show (lights, switches, buttons; see [kindOf]),
 * follows state changes and calls services. All listener callbacks run on the main thread.
 */
class HaClient(
    private val baseUrl: String,
    private val token: String,
    private val listener: Listener,
    /** Also load which area each entity is in; only the settings screen needs that. */
    private val withAreas: Boolean = false,
) {
    enum class Status { CONNECTING, CONNECTED, AUTH_FAILED, DISCONNECTED }

    interface Listener {
        fun onStatus(status: Status)
        /** Full snapshot of every supported entity, sent once after connecting. */
        fun onStates(states: List<JSONObject>)
        fun onStateChanged(state: JSONObject)
        /** Area name per entity id, sent once after connecting if requested. Missing when the token may not read the registries. */
        fun onAreas(areaOf: Map<String, String>) {}
    }

    private val main = Handler(Looper.getMainLooper())
    private var socket: WebSocket? = null
    private var nextId = 1
    private var statesRequestId = -1
    /** Request ids of the three registry lists, and their results as they arrive. */
    private var registryIds = emptyMap<Int, String>()
    private val registry = HashMap<String, Any>()
    private var closed = true

    var status = Status.DISCONNECTED
        private set

    private val retry = Runnable { if (!closed) open() }

    fun connect() {
        if (!closed) return
        closed = false
        open()
    }

    fun close() {
        closed = true
        main.removeCallbacks(retry)
        socket?.close(1000, null)
        socket = null
        status = Status.DISCONNECTED
    }

    /** Calls [service] in the entity's own domain, e.g. `switch.turn_on` or `button.press`. */
    fun callService(service: String, entityId: String, data: JSONObject? = null) {
        if (status != Status.CONNECTED) return
        send(
            JSONObject()
                .put("id", nextId++)
                .put("type", "call_service")
                .put("domain", domainOf(entityId))
                .put("service", service)
                .put("service_data", data ?: JSONObject())
                .put("target", JSONObject().put("entity_id", entityOf(entityId)))
        )
    }

    private fun open() {
        setStatus(Status.CONNECTING)
        val request = try {
            Request.Builder().url(websocketUrl(baseUrl)).build()
        } catch (e: IllegalArgumentException) {
            setStatus(Status.DISCONNECTED)
            return
        }
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                main.post { if (webSocket === socket) handle(text) }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = dropped(webSocket)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = dropped(webSocket)
        })
    }

    private fun dropped(webSocket: WebSocket) {
        main.post {
            if (webSocket !== socket) return@post
            socket = null
            if (status != Status.AUTH_FAILED) setStatus(Status.DISCONNECTED)
            if (!closed && status != Status.AUTH_FAILED) main.postDelayed(retry, 3000)
        }
    }

    private fun handle(text: String) {
        val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (msg.optString("type")) {
            "auth_required" -> send(JSONObject().put("type", "auth").put("access_token", token))
            "auth_invalid" -> {
                setStatus(Status.AUTH_FAILED)
                socket?.close(1000, null)
            }
            "auth_ok" -> {
                nextId = 1
                statesRequestId = nextId++
                send(JSONObject().put("id", statesRequestId).put("type", "get_states"))
                send(
                    JSONObject().put("id", nextId++).put("type", "subscribe_events")
                        .put("event_type", "state_changed")
                )
                if (withAreas) {
                    registry.clear()
                    registryIds = listOf("config/area_registry/list", "config/device_registry/list", "config/entity_registry/list_for_display")
                        .associateBy { type -> nextId++.also { send(JSONObject().put("id", it).put("type", type)) } }
                }
                setStatus(Status.CONNECTED)
            }
            "result" -> if (msg.optInt("id") in registryIds) {
                handleRegistry(registryIds.getValue(msg.optInt("id")), msg)
            } else if (msg.optInt("id") == statesRequestId) {
                val result = msg.optJSONArray("result") ?: return
                listener.onStates(
                    (0 until result.length())
                        .mapNotNull { result.optJSONObject(it) }
                        .filter { isSupportedEntity(it.optString("entity_id")) }
                )
            }
            "event" -> {
                val state = msg.optJSONObject("event")?.optJSONObject("data")?.optJSONObject("new_state") ?: return
                if (isSupportedEntity(state.optString("entity_id"))) listener.onStateChanged(state)
            }
        }
    }

    /** Collects the three registry lists and, once all are there, resolves each entity's area. */
    private fun handleRegistry(type: String, msg: JSONObject) {
        registry[type] = msg.opt("result") ?: JSONObject.NULL
        if (registry.size < registryIds.size) return
        val areas = (registry["config/area_registry/list"] as? org.json.JSONArray)?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.associate { it.optString("area_id") to it.optString("name") }
        }.orEmpty()
        val deviceArea = (registry["config/device_registry/list"] as? org.json.JSONArray)?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                .filter { !it.isNull("area_id") }
                .associate { it.optString("id") to it.optString("area_id") }
        }.orEmpty()
        // The display list uses short keys: ei = entity id, ai = area id, di = device id.
        val entities = (registry["config/entity_registry/list_for_display"] as? JSONObject)?.optJSONArray("entities")
        val result = HashMap<String, String>()
        if (entities != null) for (i in 0 until entities.length()) {
            val e = entities.optJSONObject(i) ?: continue
            val id = e.optString("ei")
            if (!isSupportedEntity(id)) continue
            val areaId = e.optString("ai").ifEmpty { deviceArea[e.optString("di")].orEmpty() }
            areas[areaId]?.let { result[id] = it }
        }
        if (result.isNotEmpty()) listener.onAreas(result)
    }

    private fun send(obj: JSONObject) {
        socket?.send(obj.toString())
    }

    private fun setStatus(s: Status) {
        status = s
        listener.onStatus(s)
    }

    companion object {
        private val http = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .build()

        /** Accepts "192.168.1.5", "homeassistant.local:8123", "https://ha.example.com" and similar. */
        fun websocketUrl(input: String): String {
            var url = input.trim().trimEnd('/')
            if (!url.contains("://")) {
                if (!url.contains(":")) url += ":8123"
                url = "http://$url"
            }
            url = url.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
            return "$url/api/websocket"
        }
    }
}
