package com.exteragram.messenger.plugins

/** Install-time policy only. It cannot revoke access from a running plugin. */
internal class MawGuardPolicy(val strict: Boolean, val denied: Set<String>, private val blockedFiles: Set<String> = emptySet()) {
    data class Scan(val complete: Boolean, val critical: Boolean, val categories: Set<String>, val sha256: String? = null)

    enum class Reason { INCOMPLETE, CRITICAL, CATEGORY, BLOCKED_FILE }

    val required: Boolean get() = strict || denied.isNotEmpty() || blockedFiles.isNotEmpty()

    fun reject(scan: Scan?): Reason? = when {
        !required -> null
        scan?.sha256 in blockedFiles -> Reason.BLOCKED_FILE
        scan == null || !scan.complete || (blockedFiles.isNotEmpty() && scan.sha256 == null) -> Reason.INCOMPLETE
        strict && scan.critical -> Reason.CRITICAL
        scan.categories.any(denied::contains) -> Reason.CATEGORY
        else -> null
    }
}

/**
 * Engine entry is synchronous, before work is dispatched to the plugins queue.
 * A direct SDK call or a nested call cannot reuse the install sheet's approval.
 */
internal class MawInstallGrants {
    private val approval = ThreadLocal<Pair<String, String>>()

    fun withApproval(path: String, id: String, dispatch: () -> Unit) {
        approval.set(path to id)
        try {
            dispatch()
        } finally {
            approval.remove()
        }
    }

    fun take(path: String, id: String?): Boolean {
        val expected = approval.get() ?: return false
        approval.remove()
        return expected.first == path && expected.second == id
    }
}
