package com.airgesture.control

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
class DiagnosticActionSummaryTest {
    @Test fun traceDistinguishesUnconfirmedTimeoutFromPendingTap() {
        val gate = com.airgesture.control.pointer.ClickHysteresisStateMachine()
        val interpreter = GestureInterpreter(clickStateMachine = gate)
        gate.processFrame(.5f, 0)
        gate.processFrame(.22f, 50)
        assertEquals("ENGAGING", interpreter.contactTrace().getString("state"))
        gate.processFrame(.22f, 300)
        val trace = interpreter.contactTrace()
        assertEquals("AMBIGUOUS_ENGAGEMENT_TIMEOUT", trace.getString("rejection"))
        assertFalse(trace.getBoolean("pending"))
        assertTrue(trace.getBoolean("waitingForCrossing"))
        assertEquals(250L, trace.getLong("approachLimitMs"))
        assertEquals(0, DiagnosticFrameData.encodeHands(null, 90).length())
    }

    @Test fun outcomesPairByRequestIdDespiteOutOfOrderCallbacksAndLegacyRecordsStayUnpaired() {
        val records = listOf(
            JSONObject("""{"event":"action_requested","action":"TAP","requestId":1}"""),
            JSONObject("""{"event":"action_requested","action":"SELECT_ITEM","requestId":2}"""),
            JSONObject("""{"event":"selection_changed","kind":"selected","selectionId":1}"""),
            JSONObject("""{"event":"selection_changed","kind":"activation_rejected","reason":"target_missing_or_changed","requestId":2}"""),
            JSONObject("""{"event":"action_outcome","outcome":"PLATFORM_UNAVAILABLE","requestId":2}"""),
            JSONObject("""{"event":"action_outcome","outcome":"COMPLETED","requestId":1}"""),
            JSONObject("""{"event":"action_outcome","outcome":"SUBMITTED"}"""))
        val result = DiagnosticActionSummary.summarize(records.asSequence())
        assertEquals(1, result.getJSONObject("selectionChanges").getInt("selected"))
        assertEquals(1, result.getJSONObject("selectionReasons").getInt("target_missing_or_changed"))
        assertEquals("COMPLETED", result.getJSONObject("byAction").getJSONObject("TAP").getJSONArray("results").getString(0))
        assertEquals("PLATFORM_UNAVAILABLE", result.getJSONObject("byAction").getJSONObject("SELECT_ITEM").getJSONArray("results").getString(0))
        assertEquals(1, result.getInt("unpairedOutcomes"))
    }

    @Test fun callbacksAloneCannotVerifyEffectsAndOnlyUniqueLocalTouchesCanMatch() {
        fun request(id: Int, t: Int) = JSONObject().put("event","action_requested").put("action","TAP")
            .put("requestId", id).put("timestampMs", t).put("visiblePixelX", 42).put("visiblePixelY", 80)
        fun outcome(id: Int, result: String) = JSONObject().put("event","action_outcome")
            .put("requestId", id).put("outcome",result)
        fun touch(t: Int, x: Int = 42) = JSONObject().put("event","local_touch").put("phase","DOWN")
            .put("downTimeMs", t).put("pixelX", x).put("pixelY", 80)
        val result = DiagnosticActionSummary.summarize(sequenceOf(
            request(14, 10), outcome(14, "SUBMITTED"), touch(44), outcome(14, "COMPLETED"),
            request(16, 500), outcome(16, "COMPLETED"), touch(510, 75),
            request(25, 900), outcome(25, "SUBMITTED"), touch(940), outcome(25, "COMPLETED"),
            JSONObject().put("event","target_response").put("downTimeMs", 940),
            request(26, 1300), request(27, 1320), outcome(26,"SUBMITTED"), outcome(27,"SUBMITTED"),
            touch(1340), request(28, 1800), outcome(28,"PLATFORM_REJECTED"), touch(1810)
        )).getJSONArray("pointerEvidence")
        assertEquals("TOUCH_OBSERVED", result.getJSONObject(0).getString("observation"))
        assertEquals("EFFECT_UNVERIFIED", result.getJSONObject(0).getString("effect"))
        assertEquals("EFFECT_UNVERIFIED", result.getJSONObject(1).getString("effect"))
        assertEquals("TARGET_RESPONSE_OBSERVED", result.getJSONObject(2).getString("effect"))
        assertEquals("INFERRED_TIME_AND_POSITION", result.getJSONObject(2).getString("association"))
        for (i in 3..5) assertEquals("NONE", result.getJSONObject(i).getString("association"))
    }
}
