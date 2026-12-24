package io.github.codemastervy.hatv

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class EntityState(
    val entityId: String,
    val state: String,
    val accessToken: String?,          // camera.* entities: rotating token for camera_proxy URLs
    val friendlyName: String? = null,
    val deviceClass: String? = null,
) {
    /** Likely a person / doorbell / motion sensor: listed first in the setup picker. */
    val looksLikeDoorSensor: Boolean get() {
        val text = (entityId + " " + (friendlyName ?: "")).lowercase()
        return deviceClass in setOf("occupancy", "motion", "presence", "doorbell") ||
            listOf("person", "doorbell", "visitor", "motion", "people").any { it in text }
    }
}

/** What changed about one entity. Null = not mentioned, so unchanged. */
data class EntityUpdate(val entityId: String, val state: String?, val accessToken: String?)

sealed interface HaMessage {
    data object AuthRequired : HaMessage
    data class AuthOk(val haVersion: String?) : HaMessage
    data class AuthInvalid(val message: String) : HaMessage
    data class Result(val id: Int, val success: Boolean, val states: List<EntityState>?, val error: String?) : HaMessage
    /** [live] = these changed just now; otherwise it is how things are at the moment of subscribing. */
    data class Entities(val id: Int, val live: Boolean, val updates: List<EntityUpdate>) : HaMessage
    data object Pong : HaMessage
    data object Other : HaMessage
}

/** Home Assistant WebSocket API messages (https://developers.home-assistant.io/docs/api/websocket). */
object HaProtocol {
    fun auth(token: String): String =
        JSONObject().put("type", "auth").put("access_token", token).toString()

    /**
     * Sends the current states first, then every state and attribute change (what HA's own frontend uses).
     * Not subscribe_trigger: Home Assistant refuses that one to users who aren't administrators.
     */
    fun subscribeEntities(id: Int, entityIds: List<String>): String = JSONObject()
        .put("id", id)
        .put("type", "subscribe_entities")
        .put("entity_ids", JSONArray(entityIds))
        .toString()

    fun getStates(id: Int): String = JSONObject().put("id", id).put("type", "get_states").toString()

    fun ping(id: Int): String = JSONObject().put("id", id).put("type", "ping").toString()

    /** HA may send a single object or (with coalescing) an array of them. */
    fun parse(text: String): List<HaMessage> = try {
        val t = text.trimStart()
        if (t.startsWith("[")) {
            val arr = JSONArray(t)
            (0 until arr.length()).map { parseOne(arr.optJSONObject(it)) }
        } else listOf(parseOne(JSONObject(t)))
    } catch (e: JSONException) {
        listOf(HaMessage.Other)
    }

    private fun parseOne(o: JSONObject?): HaMessage {
        if (o == null) return HaMessage.Other
        return when (o.optString("type")) {
            "auth_required" -> HaMessage.AuthRequired
            "auth_ok" -> HaMessage.AuthOk(o.optString("ha_version").ifEmpty { null })
            "auth_invalid" -> HaMessage.AuthInvalid(o.optString("message", "Invalid token"))
            "pong" -> HaMessage.Pong
            "result" -> {
                val states = (o.opt("result") as? JSONArray)?.let { arr ->
                    (0 until arr.length()).mapNotNull { parseState(arr.optJSONObject(it)) }
                }
                val err = o.optJSONObject("error")?.optString("message")
                HaMessage.Result(o.optInt("id", -1), o.optBoolean("success", false), states, err)
            }
            "event" -> parseEntities(o.optInt("id", -1), o.optJSONObject("event"))
            else -> HaMessage.Other
        }
    }

    /** {"a": {entity: {"s": state, "a": attributes}}} = all, {"c": {entity: {"+": {"s", "a"}, "-": …}}} = changes. */
    private fun parseEntities(id: Int, event: JSONObject?): HaMessage {
        val all = event?.optJSONObject("a")
        val changes = event?.optJSONObject("c")
        val source = all ?: changes ?: return HaMessage.Other
        val updates = source.keys().asSequence().mapNotNull { entity ->
            val o = source.optJSONObject(entity)?.let { if (all != null) it else it.optJSONObject("+") } ?: return@mapNotNull null
            EntityUpdate(entity, o.optString("s").ifEmpty { null }, o.optJSONObject("a")?.optString("access_token")?.ifEmpty { null })
        }.toList()
        return HaMessage.Entities(id, live = all == null, updates)
    }

    fun parseState(o: JSONObject?): EntityState? {
        if (o == null) return null
        val id = o.optString("entity_id").ifEmpty { return null }
        val attrs = o.optJSONObject("attributes")
        val token = attrs?.optString("access_token")?.ifEmpty { null }
        val name = attrs?.optString("friendly_name")?.ifEmpty { null }
        val deviceClass = attrs?.optString("device_class")?.ifEmpty { null }
        return EntityState(id, o.optString("state"), token, name, deviceClass)
    }
}
