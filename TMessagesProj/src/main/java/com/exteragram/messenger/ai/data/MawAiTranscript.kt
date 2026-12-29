package com.exteragram.messenger.ai.data

import org.json.JSONArray
import org.json.JSONException
import java.util.UUID

/** Only completed turns belong to the transcript. Drafts and partial replies stay in the UI. */
internal object MawAiTranscript {
    data class Turn(val question: String, val answer: String)

    private const val MAX_TURNS = 32
    private const val MAX_CHARS = 64_000

    fun key(userId: Long, serviceId: String, url: String?, model: String?): String? {
        if (userId <= 0 || serviceId.isBlank()) return null
        // A service may be edited in place. Never forward its old transcript to a new endpoint.
        val scope = listOf(serviceId, url.orEmpty(), model.orEmpty()).joinToString("\u0000")
        return "$userId." + UUID.nameUUIDFromBytes(scope.toByteArray())
    }

    fun append(history: List<Turn>, question: String, answer: String): List<Turn> {
        if (question.isBlank() || answer.isBlank()) return history
        val updated = history + Turn(question, answer)
        var length = question.length + answer.length
        var start = updated.lastIndex
        while (start > 0 && updated.size - start < MAX_TURNS) {
            val previous = updated[start - 1]
            length += previous.question.length + previous.answer.length
            if (length > MAX_CHARS) break
            start--
        }
        return updated.drop(start)
    }

    fun encode(history: List<Turn>): String {
        val array = JSONArray()
        history.forEach {
            if (it.question.length + it.answer.length <= MAX_CHARS) {
                array.put(JSONArray().put(it.question).put(it.answer))
            }
        }
        return array.toString()
    }

    fun decode(raw: String?): List<Turn> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = try {
            JSONArray(raw)
        } catch (_: JSONException) {
            return emptyList()
        }
        var turns = emptyList<Turn>()
        for (i in maxOf(0, array.length() - MAX_TURNS) until array.length()) {
            val pair = array.optJSONArray(i) ?: continue
            if (pair.length() != 2) continue
            val question = pair.opt(0) as? String ?: continue
            val answer = pair.opt(1) as? String ?: continue
            if (question.length + answer.length <= MAX_CHARS) turns = append(turns, question, answer)
        }
        return turns
    }
}
