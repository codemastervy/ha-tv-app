package io.github.codemastervy.hatv

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectionGateTest {
    private val g = DetectionGate(quietMs = 60_000)

    @Test fun alreadyOnAtStartDoesNotShow() {
        assertFalse(g.onPersonState("on", 0))
    }

    @Test fun offThenOnShowsOnce() {
        assertFalse(g.onPersonState("off", 0))
        assertTrue(g.onPersonState("on", 1_000))
        assertFalse(g.onPersonState("on", 2_000))   // repeated "on" (attribute change) doesn't re-show
    }

    @Test fun flickeringSensorIsOneVisit() {
        // Exactly what the Reolink sensor did during the walk-past test: on/off every few seconds.
        g.onPersonState("off", 0)
        assertTrue(g.onPersonState("on", 32_800))
        var t = 32_800L
        repeat(10) {
            t += 5_000; assertFalse(g.onPersonState("off", t))
            t += 1_000; assertFalse(g.onPersonState("on", t))
        }
    }

    @Test fun newVisitAfterQuietTime() {
        g.onPersonState("off", 0)
        assertTrue(g.onPersonState("on", 1_000))
        g.onPersonState("off", 10_000)
        assertFalse(g.onPersonState("on", 69_999))   // off for 59.999 s: same visit
        g.onPersonState("off", 70_000)
        assertTrue(g.onPersonState("on", 130_000))   // off for exactly 60 s: new visit
    }

    @Test fun firstDetectionAfterServiceStartShowsImmediately() {
        // The sensor has been off for ages; the service just started. First walk-past must show, no waiting.
        g.onPersonState("off", 5_000_000)
        assertTrue(g.onPersonState("on", 5_000_100))
    }

    @Test fun staleOnAtStartThenQuietThenNewVisit() {
        assertFalse(g.onPersonState("on", 0))
        g.onPersonState("off", 1_000)
        assertFalse(g.onPersonState("on", 30_000))
        g.onPersonState("off", 31_000)
        assertTrue(g.onPersonState("on", 91_000))
    }

    @Test fun unavailableDoesNotEndOrStartAVisit() {
        g.onPersonState("off", 0)
        assertTrue(g.onPersonState("on", 1_000))
        assertFalse(g.onPersonState("unavailable", 2_000))
        assertFalse(g.onPersonState("on", 3_000))
    }

    @Test fun zeroQuietMeansEveryOffOnShows() {
        val z = DetectionGate(quietMs = 0)
        z.onPersonState("off", 0)
        assertTrue(z.onPersonState("on", 1))
        z.onPersonState("off", 2)
        assertTrue(z.onPersonState("on", 3))
    }

    @Test fun debugBlipThenResetAllowsRealDetectionImmediately() {
        g.onPersonState("off", 0)
        assertTrue(g.onPersonState("on", 1_000))     // debug blip "on"
        g.onPersonState("off", 1_000)                // debug blip "off"
        assertFalse(g.onPersonState("on", 5_000))    // within quiet time: same visit
        g.reset()
        assertTrue(g.onPersonState("on", 6_000))
    }

    @Test fun resetBeforeAnyStateArms() {
        g.reset()
        assertTrue(g.onPersonState("on", 0))
    }
}

class DoorSensorsTest {
    private val s = DoorSensors(DetectionGate(quietMs = 60_000))
    private val person = "binary_sensor.person"
    private val motion = "binary_sensor.motion"
    private val bell = "event.doorbell"

    @Test fun twoSensorsAreOneVisit() {
        assertFalse(s.onStates(mapOf(person to "off", motion to "off"), false, 0))
        assertTrue(s.onStates(mapOf(motion to "on"), true, 1_000))
        assertFalse(s.onStates(mapOf(person to "on"), true, 2_000))
        s.onStates(mapOf(motion to "off"), true, 3_000)
        s.onStates(mapOf(person to "off"), true, 100_000)
        assertFalse(s.onStates(mapOf(motion to "on"), true, 110_000))   // person was still there until 100 s
        s.onStates(mapOf(motion to "off"), true, 111_000)
        assertTrue(s.onStates(mapOf(motion to "on"), true, 171_000))
    }

    @Test fun oneSensorAlreadyOnAtStartDoesNotShow() {
        assertFalse(s.onStates(mapOf(person to "off", motion to "on"), false, 0))
    }

    @Test fun aSensorThatIsUnavailableDoesNotHideTheOther() {
        s.onStates(mapOf(person to "off", motion to "unavailable"), false, 0)
        assertTrue(s.onStates(mapOf(person to "on"), true, 1_000))
    }

    @Test fun ringingShowsEvenWhilePersonWasAlreadyShown() {
        s.onStates(mapOf(person to "off", bell to "2026-12-24T01:00:00"), false, 0)
        assertTrue(s.onStates(mapOf(person to "on"), true, 1_000))
        assertTrue(s.onStates(mapOf(bell to "2026-12-24T02:00:00"), true, 40_000))
        assertFalse(s.onStates(mapOf(bell to "2026-12-24T02:00:00"), true, 41_000))   // only an attribute changed
    }

    @Test fun ringThenPersonIsOneVisit() {
        s.onStates(mapOf(person to "off", bell to "unknown"), false, 0)
        assertTrue(s.onStates(mapOf(bell to "2026-12-24T02:00:00"), true, 1_000))
        assertFalse(s.onStates(mapOf(person to "on"), true, 2_000))
    }

    @Test fun oldRingsStayQuiet() {
        s.onStates(mapOf(bell to "2026-12-24T01:00:00"), false, 0)
        // Rang while the TV was off or offline: found on connecting again.
        assertFalse(s.onStates(mapOf(bell to "2026-12-24T02:00:00"), false, 1_000))
        // Home Assistant restarts: the same press comes back.
        assertFalse(s.onStates(mapOf(bell to "unavailable"), true, 2_000))
        assertFalse(s.onStates(mapOf(bell to "2026-12-24T02:00:00"), true, 3_000))
        assertTrue(s.onStates(mapOf(bell to "2026-12-24T03:00:00"), true, 4_000))
    }

    @Test fun firstEverStateAfterRestartIsNotARing() {
        s.onStates(mapOf(bell to "unavailable"), false, 0)
        assertFalse(s.onStates(mapOf(bell to "2026-12-24T01:00:00"), true, 1_000))
    }
}

class BackoffTest {
    @Test fun doublesToSixtyAndResets() {
        val b = Backoff()
        assertEquals(listOf(2L, 4L, 8L, 16L, 32L, 60L, 60L), List(7) { b.next() })
        b.reset(); assertEquals(2L, b.next())
    }
}

class RedactTest {
    private val jwt = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJhYmMifQ.c2lnbmF0dXJlX2hlcmU"

    @Test fun stripsTokenQuery() {
        val s = Redact.redact("GET http://192.0.2.10:8123/api/camera_proxy_stream/camera.door?token=a1b2c3&x=1 failed")
        assertFalse(s.contains("a1b2c3"))
        assertTrue(s.contains("?token=***&x=1"))
    }

    @Test fun stripsJsonTokensBearerAndJwt() {
        val s = Redact.redact("""{"type":"auth","access_token":"secret99"} Authorization: Bearer abc.def-ghi $jwt""")
        assertFalse(s.contains("secret99"))
        assertFalse(s.contains("abc.def-ghi"))
        assertFalse(s.contains(jwt))
    }

    @Test fun leavesNormalTextAlone() {
        val s = "Connecting to ws://192.0.2.10:8123/api/websocket"
        assertEquals(s, Redact.redact(s))
    }

    @Test fun maskNeverShowsCharacters() {
        val m = Redact.mask(jwt)
        assertTrue(m.isNotEmpty())
        assertTrue(m.none { it in jwt })
        assertEquals("", Redact.mask(null))
    }
}

class UrlsAndJsTest {
    @Test fun urlHelpers() {
        assertEquals("http://192.0.2.10:8123", Urls.normalizeBase(" http://192.0.2.10:8123/ "))
        assertEquals("http://h:8123/dashboard-tv/tv?kiosk", Urls.join("http://h:8123", "/dashboard-tv/tv?kiosk"))
        assertEquals("http://h:8123/x", Urls.join("http://h:8123", "x"))
        assertEquals("ws://192.0.2.10:8123/api/websocket", Urls.webSocket("http://192.0.2.10:8123/"))
        assertEquals("wss://ha.example/api/websocket", Urls.webSocket("https://ha.example"))
        assertEquals("192.0.2.10", Urls.host("http://192.0.2.10:8123"))
        assertTrue(Urls.isLoginPage("http://h/auth/authorize?response_type=code"))
        assertFalse(Urls.isLoginPage("http://h/dashboard-tv/tv"))
        assertFalse(Urls.isValidBase("192.0.2.10:8123"))
        assertTrue(Urls.isValidBase("http://192.0.2.10:8123"))
        assertEquals("http://h/api/camera_proxy_stream/camera.door?token=a%2Bb",
            Urls.cameraStream("http://h", "camera.door", "a+b"))
    }

    @Test fun anythingPastedBecomesABaseUrl() {
        for ((typed, base) in mapOf(
            "192.0.2.10" to "http://192.0.2.10:8123",
            "192.0.2.10:8124" to "http://192.0.2.10:8124",
            "homeassistant.local/lovelace/0" to "http://homeassistant.local:8123",
            "HTTP://HomeAssistant.local:8123/lovelace/0?kiosk" to "http://homeassistant.local:8123",
            "https://ha.example/" to "https://ha.example",
            "http://my_ha:8123" to "http://my_ha:8123",
            "http://user:pass@h:8123" to "http://h:8123",
            "http://[fd00::1]:8123/x" to "http://[fd00::1]:8123",
            "" to "",
        )) assertEquals(base, Urls.normalizeBase(typed))
        assertFalse(Urls.isValidBase(Urls.normalizeBase("ftp://h")))
        assertFalse(Urls.isValidBase(Urls.normalizeBase("http://")))
        assertTrue(Urls.isValidBase("http://my_ha:8123"))
    }

    @Test fun sameOriginNeedsSchemeHostAndPort() {
        val ha = "http://h:8123"
        assertTrue(Urls.sameOrigin("http://H:8123/lovelace/0?x=http://other", ha))
        assertTrue(Urls.sameOrigin("https://ha.example:443/a", "https://ha.example"))
        for (other in listOf("http://h:9000/", "https://h:8123/", "http://h.evil.test:8123/", "http://h:8123@evil.test/",
            "intent://h:8123/", "about:blank", null)) assertFalse("$other", Urls.sameOrigin(other, ha))
    }

    @Test fun entityLists() {
        assertEquals(listOf("binary_sensor.a", "event.b"), EntityIds.split(" binary_sensor.a, event.b ,binary_sensor.a"))
        assertEquals(emptyList<String>(), EntityIds.split("  "))
        assertTrue(EntityIds.isValid("camera.front_door"))
        assertFalse(EntityIds.isValid("camera.x/../../secret"))
        assertFalse(EntityIds.isValid("front door"))
    }

    @Test fun hassTokensShape() {
        val now = 1_700_000_000_000L
        val o = Js.hassTokens("http://h:8123", "TOK", now)
        assertEquals("TOK", o.getString("access_token"))
        assertEquals("Bearer", o.getString("token_type"))
        assertEquals(1800, o.getInt("expires_in"))
        assertEquals("http://h:8123", o.getString("hassUrl"))
        assertEquals("http://h:8123/", o.getString("clientId"))
        assertEquals("", o.getString("refresh_token"))
        assertTrue(o.getLong("expires") >= now + 10L * 365 * 24 * 3600 * 1000)
    }

    @Test fun storeTokensEscapesSafely() {
        val js = Js.storeTokens("http://h", "a'b\"c</script>", 0)
        // the token appears only JSON-escaped inside the object literal
        assertTrue(js.contains(JSONObject.quote("a'b\"c</script>")))
        assertTrue(js.startsWith("(function(){"))
    }
}
