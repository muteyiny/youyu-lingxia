package local.youyu.xiaozhang.platform

import android.app.assist.AssistStructure
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.os.Build
import android.view.View
import android.view.autofill.AutofillId
import local.youyu.xiaozhang.vault.VaultEntry
import local.youyu.xiaozhang.vault.VaultFault
import local.youyu.xiaozhang.vault.VaultTargets

internal data class VaultFillForm(
    val component: ComponentName, val certificate: String, val domain: String,
    val userId: AutofillId, val passwordId: AutofillId, val userPath: String, val passwordPath: String, val groupPath: String
) {
    fun accepts(entry: VaultEntry) = entry.deletedAt == null && entry.packageName == component.packageName &&
        entry.certificate == certificate && entry.domain == domain && entry.password.isNotEmpty()
}

private const val WEB_FIXTURE = "local.youyu.xiaozhang.fixture"
private const val WEB_ORIGIN = "login.youyu-fixture.invalid"
private data class Field(val id: AutofillId,val path: String,val group: String,val domain: String)
private class UnsupportedForm : Exception()

// Framework owns activityComponent; all information below a window root is client supplied.
// A signed app is eligible for its exact verified App Link host, subject to a separate user vault binding.
private fun Context.trustedHost(target: ComponentName,host: String): Boolean {
    if (target.packageName == WEB_FIXTURE || host.endsWith(".invalid")) {
        return target == ComponentName(WEB_FIXTURE,WEB_FIXTURE + ".FormActivity") && host == WEB_ORIGIN &&
            packageManager.checkSignatures(packageName,WEB_FIXTURE) == PackageManager.SIGNATURE_MATCH
    }
    if (Build.VERSION.SDK_INT < 31) return false
    val verifier = getSystemService(DomainVerificationManager::class.java) ?: return false
    val state = try { verifier.getDomainVerificationUserState(target.packageName) }
        catch (e: PackageManager.NameNotFoundException) { return false }
    return state?.hostToStateMap?.get(host) == DomainVerificationUserState.DOMAIN_STATE_VERIFIED
}

internal fun Context.vaultFillForm(structure: AssistStructure): VaultFillForm? {
    if (structure.windowNodeCount != 1) return null
    val target = structure.activityComponent ?: return null
    if (target.packageName == packageName) return null
    val installed = VaultTargets.resolve(packageManager,target.packageName) ?: return null
    val fields = mutableMapOf<Boolean,Field>()
    val origins = mutableSetOf<String>()
    val viewIds = mutableSetOf<AutofillId>()
    var visited = 0
    fun walk(node: AssistStructure.ViewNode, parent: String, path: String, depth: Int, inherited: String, inWeb: Boolean, formPath: String?) {
        if (depth > 64 || ++visited > 4096) throw UnsupportedForm()
        if (node.visibility != View.VISIBLE || !node.isEnabled || node.isAssistBlocked) return
        node.autofillId?.let { if (!viewIds.add(it)) throw UnsupportedForm() }
        val host = node.webDomain
        val scheme = if (Build.VERSION.SDK_INT >= 28) node.webScheme else null
        var domain = inherited
        if (host != null || scheme != null) {
            if (host == null || host != host.trim() || !scheme.equals("https",true) || host.any { it in "/?#:@%\\*" }) throw UnsupportedForm()
            val normalized = try { VaultTargets.normalizeDomain(host) } catch (e: VaultFault) { throw UnsupportedForm() }
            if ((inherited.isNotEmpty() && inherited != normalized) || !trustedHost(target,normalized)) throw UnsupportedForm()
            domain = normalized
            origins.add(domain)
        }
        val html = node.htmlInfo
        val tag = html?.tag?.lowercase(java.util.Locale.ROOT)
        if (tag == "iframe" || tag == "frame") throw UnsupportedForm()
        val group = if (tag == "form") path else formPath
        val web = inWeb || host != null || html != null || node.className?.endsWith("WebView") == true
        val hints = node.autofillHints.orEmpty()
        val attributes = if (tag == "input") html.attributes.orEmpty().associate {
            it.first.lowercase(java.util.Locale.ROOT) to it.second.lowercase(java.util.Locale.ROOT)
        } else emptyMap()
        val autocomplete = attributes["autocomplete"]?.split(' ')?.filter(String::isNotEmpty).orEmpty()
        if (autocomplete.any { it == "new-password" || it == "one-time-code" } || "new-password" in hints || "newPassword" in hints) throw UnsupportedForm()
        val user = View.AUTOFILL_HINT_USERNAME in hints || View.AUTOFILL_HINT_EMAIL_ADDRESS in hints ||
            (web && ("username" in autocomplete || "email" in autocomplete || (autocomplete.isEmpty() && attributes["type"] == "email")))
        val pass = View.AUTOFILL_HINT_PASSWORD in hints ||
            (web && ("current-password" in hints || "current-password" in autocomplete || (autocomplete.isEmpty() && attributes["type"] == "password")))
        if (user || pass) {
            val id = node.autofillId ?: throw UnsupportedForm()
            if (user == pass || node.autofillType != View.AUTOFILL_TYPE_TEXT || (web && domain.isEmpty())) throw UnsupportedForm()
            if (fields.put(pass,Field(id,path,group ?: parent,domain)) != null) throw UnsupportedForm()
        }
        for (i in 0 until node.childCount) walk(node.getChildAt(i),path,"$path/$i",depth+1,domain,web,group)
    }
    try { walk(structure.getWindowNodeAt(0).rootViewNode,"","0",0,"",false,null) }
    catch (e: UnsupportedForm) { return null }
    val user = fields[false] ?: return null
    val pass = fields[true] ?: return null
    if (origins.size > 1 || user.group != pass.group || user.id == pass.id || user.domain != pass.domain ||
        (origins.isNotEmpty() && user.domain.isEmpty())) return null
    return VaultFillForm(target,installed.certificate,user.domain,user.id,pass.id,user.path,pass.path,user.group)
}
