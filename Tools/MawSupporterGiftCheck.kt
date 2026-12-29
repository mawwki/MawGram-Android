package com.exteragram.messenger.maw

import org.json.JSONObject

fun main() {
    val id = 9_000_000_001L
    val base = """{"recipient_id":$id,"number":17,"issuer_id":9000000002,"issued_at":1710000000,"art_key":"gold"}"""
    fun select(vararg items: String) = MawSupporterGift.select(
        JSONObject("""{"gifts":[${items.joinToString(",")}]}"""), id)
    val old = select(base)!!
    check(old.number == 17 && old.tier == "gold" && old.issuerId == 9000000002L)
    check(MawSupporterGift.parse(JSONObject(old.toJson()), id) == old)
    val active = """{"recipient_id":$id,"number":5,"tier":"diamond","status":"active","message":"Hi\u202e!"}"""
    val revoked = active.replace("active", "revoked")
    val other = base.replace(id.toString(), "1").replace(":17", ":1")
    check(select(base, other, active)!!.let { it.number == 5 && it.message == "Hi !" })
    check(select(revoked, base) == old)
    check(select(revoked) == null && select() == null)
    for (invalid in listOf(other, base.replace("gold", "../bogus"), base.replace(":17", ":0"),
        base.replace(":17", ":17.2"), base.replace(":17", ":4294967297"))) {
        check(runCatching { select(invalid) }.isFailure)
    }
    for (body in listOf("{}", """{"ok":false,"gifts":[]}""", """{"recipient_id":2,"gifts":[]}""")) {
        check(runCatching { MawSupporterGift.select(JSONObject(body), id) }.isFailure)
    }
    println("Komaru desktop and Android payloads, IDs, serial ordering, revocations, validation and cache passed")
}
