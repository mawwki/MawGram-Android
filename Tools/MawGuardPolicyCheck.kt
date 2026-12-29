package com.exteragram.messenger.plugins

/** Host-side checks. No plugins or Android runtime are loaded. */
fun main() {
    val normal = MawGuardPolicy(false, emptySet())
    val strict = MawGuardPolicy(true, emptySet())
    val clear = MawGuardPolicy.Scan(true, false, emptySet())
    val critical = clear.copy(critical = true)
    val limited = clear.copy(complete = false)
    check(!normal.required && strict.required)
    check(normal.reject(null) == null && normal.reject(critical) == null)
    check(strict.reject(clear) == null)
    check(strict.reject(critical) == MawGuardPolicy.Reason.CRITICAL)
    check(strict.reject(limited) == MawGuardPolicy.Reason.INCOMPLETE)
    check(strict.reject(null) == MawGuardPolicy.Reason.INCOMPLETE)
    val all = setOf("NETWORK", "FILES", "MESSAGES", "ACCOUNT", "DEVICE")
    for (category in all) {
        val policy = MawGuardPolicy(false, setOf(category))
        check(policy.required)
        check(policy.reject(clear) == null)
        check(policy.reject(limited) == MawGuardPolicy.Reason.INCOMPLETE)
        check(policy.reject(clear.copy(categories = all - category)) == null)
        check(policy.reject(clear.copy(categories = all)) == MawGuardPolicy.Reason.CATEGORY)
        check(policy.reject(clear.copy(categories = setOf(category))) == MawGuardPolicy.Reason.CATEGORY)
    }
    val hash = "b".repeat(64)
    val blocked = MawGuardPolicy(false, emptySet(), setOf(hash))
    check(blocked.required)
    check(blocked.reject(clear.copy(sha256 = hash)) == MawGuardPolicy.Reason.BLOCKED_FILE)
    check(blocked.reject(clear.copy(sha256 = "c".repeat(64))) == null)
    check(blocked.reject(clear) == MawGuardPolicy.Reason.INCOMPLETE)
    check(blocked.reject(null) == MawGuardPolicy.Reason.INCOMPLETE)
    val grants = MawInstallGrants()
    check(!grants.take("file", "id"))
    grants.withApproval("file", "id") {
        check(!grants.take("file2", "id"))
        check(!grants.take("file", "id"))
    }
    grants.withApproval("file", "id") {
        check(grants.take("file", "id"))
        check(!grants.take("file", "id"))
    }
    grants.withApproval("file", "id") {
        check(!grants.take("file", "other"))
    }
    runCatching { grants.withApproval("file", "id") { error("aborted") } }
    check(!grants.take("file", "id"))
    println("PluginGuard policy and one-use approval checks passed")
}
