package com.exteragram.messenger.plugins

import com.chaquo.python.Python
import com.exteragram.messenger.maw.MawBlockedFiles
import com.exteragram.messenger.maw.MawConfig
import com.exteragram.messenger.plugins.analyzer.AnalysisCatalog.Category
import com.exteragram.messenger.plugins.analyzer.AnalyzerReport
import com.exteragram.messenger.plugins.analyzer.PluginAnalyzer
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R

object MawPluginGuard {
    internal const val RUNTIME_POLICY = "_maw_plugin_policy"

    // Mandatory for every plugin, independent of the optional install-time scanner.
    internal fun activateRuntimePolicy(python: Python, pluginsPath: String) {
        python.getModule(RUNTIME_POLICY).callAttr("activate", pluginsPath)
    }

    private val approvals = MawInstallGrants()
    private val filters = listOf(Category.NETWORK, Category.FILES, Category.ACCOUNT, Category.MESSAGES, Category.DEVICE)

    private fun policy() = MawGuardPolicy(
        MawConfig.boolValue("maw_guard_strict"),
        filters.filter { MawConfig.boolValue("maw_guard_block_" + it.name.lowercase()) }.mapTo(mutableSetOf()) { it.name },
        MawBlockedFiles.hashes()
    )

    // Called by the bundled Python SDK as well as the Kotlin engine.
    @JvmStatic
    fun required(): Boolean = policy().required

    @JvmStatic
    fun acceptInstall(path: String, metadata: Plugin?): Boolean =
        approvals.take(path, metadata?.getId()) || !required()

    @JvmStatic
    fun unverifiedMessage(): String = LocaleController.getString(R.string.MawGuardUnverified)

    internal fun scan(result: PluginAnalyzer.Result): MawGuardPolicy.Scan? {
        val report = result.report ?: return null
        if (result.status != PluginAnalyzer.STATUS_DONE || result.snapshot == null ||
            result.sha256 == null || report.subjectHash != result.sha256) return null

        // Inspect raw findings too. The displayed statements may combine or hide secondary evidence.
        val categories = mutableSetOf<String>()
        var critical = report.maxSeverity >= AnalyzerReport.SEVERITY_CRITICAL
        fun collect(id: String, capabilities: List<String>, severity: Int) {
            if (severity >= AnalyzerReport.SEVERITY_CRITICAL) critical = true
            categories += report.catalog.categoryFor(id).name
            capabilities.forEach { categories += report.catalog.categoryFor(it).name }
        }
        report.statements.forEach { collect(it.id, it.capabilities, it.severity) }
        report.findings.values.forEach { collect(it.rule, it.capabilities, it.severity) }
        return MawGuardPolicy.Scan(report.limits.isEmpty(), critical, categories, result.sha256)
    }

    internal fun rejection(scan: MawGuardPolicy.Scan?): String? {
        val policy = policy()
        return when (policy.reject(scan)) {
            MawGuardPolicy.Reason.BLOCKED_FILE -> LocaleController.getString(R.string.MawGuardHashRefused)
            MawGuardPolicy.Reason.INCOMPLETE -> unverifiedMessage()
            MawGuardPolicy.Reason.CRITICAL -> LocaleController.getString(R.string.MawGuardCritical)
            MawGuardPolicy.Reason.CATEGORY -> {
                val names = filters.filter { it.name in policy.denied && it.name in requireNotNull(scan).categories }
                    .joinToString(", ") { LocaleController.getString(it.titleRes) }
                LocaleController.formatString(R.string.MawGuardDenied, names)
            }
            null -> null
        }
    }

    /** Called only with the hash-verified snapshot chosen by PluginAnalyzer.installCopy. */
    internal fun authorize(scan: MawGuardPolicy.Scan?, path: String, id: String, dispatch: () -> Unit): Boolean {
        val policy = policy()
        if (policy.reject(scan) != null) return false
        if (policy.required) approvals.withApproval(path, id, dispatch) else dispatch()
        return true
    }
}
