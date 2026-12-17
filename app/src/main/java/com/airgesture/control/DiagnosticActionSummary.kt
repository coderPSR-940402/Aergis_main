package com.airgesture.control

import org.json.JSONArray
import org.json.JSONObject

/** Derive action/selection evidence from retained logs, including recovered sessions. */
internal object DiagnosticActionSummary {
    private val accepted = setOf("SUBMITTED", "COMPLETED")
    private class Touch(val down: JSONObject, val start: Long) {
        var terminal: String? = null
        var last = start
        var moved = false
        var ambiguous = false

        fun observe(event: JSONObject) {
            val time = (event.opt("eventTimeMs") as? Number)?.toLong() ?: return
            if (terminal != null || time < last) return
            last = time
            when (event.optString("phase")) {
                "MOVE" -> if (kotlin.math.hypot(event.optDouble("pixelX") - down.optDouble("pixelX"),
                    event.optDouble("pixelY") - down.optDouble("pixelY")) > 0.0) moved = true
                "UP" -> terminal = if (moved) "MOVED_AND_RELEASED" else "RELEASED"
                "CANCEL" -> terminal = "CANCELLED"
            }
        }
    }

    fun summarize(events: Sequence<JSONObject>): JSONObject {
        val selections = JSONObject()
        val reasons = JSONObject()
        val actions = JSONObject()
        val requests = linkedMapOf<Long, Pair<String, MutableList<String>>>()
        val pointer = linkedMapOf<Long, JSONObject>()
        val touches = mutableMapOf<Long, Touch>()
        val responses = mutableSetOf<Long>()
        var unpaired = 0
        var unreadable = 0
        fun increment(target: JSONObject, key: String) { target.put(key, target.optInt(key) + 1) }
        for (event in events) {
            val id = (event.opt("requestId") as? Number)?.toLong()
            when (event.optString("event")) {
                "local_touch" -> {
                    val start = (event.opt("downTimeMs") as? Number)?.toLong() ?: continue
                    if (event.optString("phase") == "DOWN") {
                        if (start in touches) touches.getValue(start).ambiguous = true
                        else touches[start] = Touch(event, start)
                    } else touches[start]?.observe(event)
                }
                "target_response" -> if (event.has("downTimeMs")) responses.add(event.optLong("downTimeMs"))
                "unreadable" -> unreadable++
                "selection_changed" -> {
                    increment(selections, event.optString("kind", "unknown"))
                    increment(reasons, event.optString("reason", "unknown"))
                }
                "action_requested" -> {
                    val action = event.optString("action", "unknown")
                    if (id != null && action in listOf("TAP", "POINTER_DRAG")) pointer[id] = event
                    val entry = actions.optJSONObject(action) ?: JSONObject().put("requested", 0)
                        .put("results", JSONArray()).also { actions.put(action, it) }
                    increment(entry, "requested")
                    if (id != null) requests[id] = action to mutableListOf()
                }
                "action_outcome" -> {
                    val request = id?.let(requests::get)
                    if (request == null) unpaired++ else request.second.add(event.optString("outcome", "unknown"))
                }
            }
        }
        for ((action, outcomes) in requests.values) {
            // SUBMITTED is intermediate. Keep a recorded terminal response when present.
            val result = outcomes.firstOrNull { it != "SUBMITTED" } ?: outcomes.lastOrNull() ?: "NO_RECORDED_OUTCOME"
            actions.getJSONObject(action).getJSONArray("results").put(result)
        }
        // Touch events have no accessibility request ID. Only associate unique matches in
        // Android uptime and raw screen pixels. An accessibility callback cannot prove a hit.
        val matches = mutableMapOf<Long, MutableList<Long>>()
        val eligible = pointer.filter { (id, event) ->
            event.has("timestampMs") && requests.getValue(id).second.any { it in accepted }
        }.entries.sortedBy { it.value.optLong("timestampMs") }
        var start = 0
        for (touch in touches.values.sortedBy { it.start }) {
            if (touch.ambiguous) continue
            val down = touch.down
            val time = down.optLong("downTimeMs")
            while (start < eligible.size && time - eligible[start].value.optLong("timestampMs") > 250L) start++
            val match = eligible.subList(start, eligible.size).asSequence().takeWhile { it.value.optLong("timestampMs") <= time }
                .singleOrNull { (_, event) ->
                    kotlin.math.hypot(event.optDouble("visiblePixelX") - down.optDouble("pixelX"),
                        event.optDouble("visiblePixelY") - down.optDouble("pixelY")) <= 4.0
                }
            if (match != null) matches.getOrPut(match.key) { mutableListOf() }.add(time)
        }
        val evidence = JSONArray()
        for ((id, request) in pointer) {
            val down = matches[id]?.singleOrNull()
            val touch = down?.let(touches::get)
            val states = JSONArray().put("ACTION_REQUESTED")
            for (outcome in requests.getValue(id).second) states.put(when (outcome) {
                "SUBMITTED" -> "DISPATCH_ACCEPTED"
                "COMPLETED" -> "DISPATCH_COMPLETED"
                "CANCELLED" -> "DISPATCH_CANCELLED"
                "POLICY_DENIED", "PLATFORM_REJECTED", "PLATFORM_UNAVAILABLE" -> "DISPATCH_REJECTED"
                else -> outcome
            })
            evidence.put(JSONObject().put("requestId", id).put("action", request.optString("action"))
                .put("contactFrameId", request.opt("contactFrameId"))
                .put("touchSequence", if (touch == null) "NONE" else touch.terminal ?: "INCOMPLETE")
                .put("observedDurationMs", touch?.takeIf { it.terminal != null }?.let { it.last - it.start })
                .put("states", states).put("downTimeMs", down)
                .put("association", if (down == null) "NONE" else "INFERRED_TIME_AND_POSITION")
                .put("observation", if (down == null) "NONE" else "TOUCH_OBSERVED")
                .put("effect", if (down != null && touch?.terminal != "CANCELLED" && down in responses) "TARGET_RESPONSE_OBSERVED" else "EFFECT_UNVERIFIED"))
        }
        return JSONObject().put("pointerEvidence", evidence).put("selectionChanges", selections).put("selectionReasons", reasons)
            .put("byAction", actions).put("unpairedOutcomes", unpaired).put("unreadableEvents", unreadable)
    }
}
