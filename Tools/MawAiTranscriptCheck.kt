package com.exteragram.messenger.ai.data

fun main() {
    val user = 9_000_000_001L
    with(MawAiTranscript) {
        val first = key(user, "provider", "endpoint", "model")!!
        val second = key(user + 1, "provider", "endpoint", "model")!!
        check(first != second && "endpoint" !in first)
        check(first == key(user, "provider", "endpoint", "model"))
        check(first != key(user, "other", "endpoint", "model"))
        check(first != key(user, "provider", "other", "model"))
        check(first != key(user, "provider", "endpoint", "other"))
        check(key(0, "provider", null, null) == null && key(-1, "provider", null, null) == null)
        check(key(user, "", null, null) == null && key(user, "local", null, "model") != null)

        val text = append(emptyList(), "Привет 🐯\n\"мир\"", "こんにちは")
        check(text == decode(encode(text)))
        val store = mutableMapOf(first to encode(text), second to encode(append(emptyList(), "other", "ok")))
        store.remove(first)
        check(decode(store[first]).isEmpty())
        check(decode(store[second]).single().question == "other")
        check(append(text, "missing", " ") == text)
        check(decode("{bad").isEmpty())
        check(decode("""[[null,"bad"],["ok","yes"],[1,2],["missing"],["","a"],{"user":"q"}]""")
            .single().answer == "yes")
        var history = emptyList<MawAiTranscript.Turn>()
        repeat(80) { history = append(history, "q$it", "a$it") }
        check(history.size == 32 && history.first().question == "q48")
        check(decode(encode(history)).last().answer == "a79")
        history = append(history, "x", "z".repeat(63_999))
        check(history.size == 1 && decode(encode(history)) == history)
        check(append(history, "next", "answer").single().question == "next")
        check(decode(encode(append(history, "x", "z".repeat(64_000)))).isEmpty())
    }
    println("MawAiTranscript checks passed")
}
