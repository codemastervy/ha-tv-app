package io.github.codemastervy.hatv

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HaProtocolTest {
    @Test fun authFlowMessages() {
        assertEquals(listOf(HaMessage.AuthRequired), HaProtocol.parse("""{"type":"auth_required","ha_version":"2026.10.1"}"""))
        assertEquals(listOf(HaMessage.AuthOk("2026.10.1")), HaProtocol.parse("""{"type":"auth_ok","ha_version":"2026.10.1"}"""))
        assertEquals(listOf(HaMessage.AuthInvalid("Invalid access token or password")),
            HaProtocol.parse("""{"type":"auth_invalid","message":"Invalid access token or password"}"""))
    }

    @Test fun authMessageShape() {
        val o = JSONObject(HaProtocol.auth("abc"))
        assertEquals("auth", o.getString("type"))
        assertEquals("abc", o.getString("access_token"))
    }

    @Test fun subscribeEntitiesShape() {
        val o = JSONObject(HaProtocol.subscribeEntities(3, listOf("binary_sensor.door_person", "camera.door")))
        assertEquals(3, o.getInt("id"))
        assertEquals("subscribe_entities", o.getString("type"))
        assertEquals("camera.door", o.getJSONArray("entity_ids").getString(1))
    }

    // Messages below are as Home Assistant 2026.2 sends them.
    @Test fun firstEventHasEverything() {
        val msg = """{"id":1,"type":"event","event":{"a":{
            "binary_sensor.door_person":{"s":"off","a":{"friendly_name":"Door"},"c":"01K","lc":1766534400.1},
            "camera.door":{"s":"idle","a":{"access_token":"tok123"},"c":"01K","lc":1766534400.1}}}}"""
        assertEquals(listOf(HaMessage.Entities(1, false, listOf(
            EntityUpdate("binary_sensor.door_person", "off", null), EntityUpdate("camera.door", "idle", "tok123")))),
            HaProtocol.parse(msg).map { (it as HaMessage.Entities).copy(updates = it.updates.sortedBy(EntityUpdate::entityId)) })
    }

    @Test fun changesOnlyHaveWhatChanged() {
        assertEquals(listOf(HaMessage.Entities(1, true, listOf(EntityUpdate("binary_sensor.door_person", "on", null)))),
            HaProtocol.parse("""{"id":1,"type":"event","event":{"c":{"binary_sensor.door_person":{"+":{"s":"on","lc":1.5,"c":"01K"}}}}}"""))
        assertEquals(listOf(HaMessage.Entities(1, true, listOf(EntityUpdate("camera.door", null, "new")))),
            HaProtocol.parse("""{"id":1,"type":"event","event":{"c":{"camera.door":{"+":{"a":{"access_token":"new"},"lu":1.5}}}}}"""))
        assertEquals(listOf(HaMessage.Entities(1, true, emptyList())),
            HaProtocol.parse("""{"id":1,"type":"event","event":{"c":{"camera.door":{"-":{"a":["brand"]}}}}}"""))
    }

    @Test fun getStatesResult() {
        val msg = """{"id":2,"type":"result","success":true,"result":[
            {"entity_id":"light.kitchen","state":"on","attributes":{}},
            {"entity_id":"binary_sensor.door_person","state":"off","attributes":{}},
            {"entity_id":"camera.door","state":"idle","attributes":{"access_token":"xyz"}}]}"""
        val r = HaProtocol.parse(msg).single() as HaMessage.Result
        assertEquals(2, r.id)
        assertTrue(r.success)
        assertEquals(3, r.states!!.size)
        assertEquals("xyz", r.states!!.first { it.entityId == "camera.door" }.accessToken)
    }

    @Test fun subscribeResultHasNoStates() {
        val r = HaProtocol.parse("""{"id":1,"type":"result","success":true,"result":null}""").single() as HaMessage.Result
        assertNull(r.states)
    }

    @Test fun errorResult() {
        val r = HaProtocol.parse("""{"id":5,"type":"result","success":false,"error":{"code":"unknown_command","message":"Unknown command."}}""")
            .single() as HaMessage.Result
        assertEquals("Unknown command.", r.error)
    }

    @Test fun coalescedArrayAndGarbage() {
        assertEquals(listOf(HaMessage.Pong, HaMessage.AuthRequired),
            HaProtocol.parse("""[{"id":9,"type":"pong"},{"type":"auth_required"}]"""))
        assertEquals(listOf(HaMessage.Other), HaProtocol.parse("not json"))
        assertEquals(listOf(HaMessage.Other), HaProtocol.parse("""{"type":"something_new"}"""))
    }

    @Test fun doorSensorHeuristic() {
        assertTrue(EntityState("binary_sensor.front_person", "off", null).looksLikeDoorSensor)
        assertTrue(EntityState("binary_sensor.porch", "off", null, "Porch", "occupancy").looksLikeDoorSensor)
        assertTrue(EntityState("binary_sensor.x", "off", null, "Front Doorbell").looksLikeDoorSensor)
        assertFalse(EntityState("binary_sensor.plant_pothos_due", "off", null, "Plant pothos due").looksLikeDoorSensor)
    }
}
