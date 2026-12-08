package local.youyu.xiaozhang.vault

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.icu.text.IDNA
import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

data class VaultTarget(val packageName: String,val certificate: String,val label: String)
internal data class InstalledApp(val packageName: String,val label: String)

object VaultTargets {
    @Suppress("DEPRECATION")
    fun resolve(pm: PackageManager,packageName: String): VaultTarget? {
        val info = try {
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            pm.getPackageInfo(packageName,flags)
        } catch (e: PackageManager.NameNotFoundException) { return null }
        val app = info.applicationInfo ?: return null
        if (!app.enabled || info.packageName != packageName) return null
        val signers = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        if (signers.isNullOrEmpty()) return null
        val hashes = signers.map { hash(it.toByteArray()) }.sorted()
        val certificate = if (hashes.size == 1) hashes.single()
            else hash(("YY-APK-SIGNERS-1:" + hashes.joinToString(",")).toByteArray(Charsets.US_ASCII))
        return VaultTarget(packageName,certificate,app.loadLabel(pm).toString())
    }

    private fun hash(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(Locale.ROOT,it.toInt() and 255) }

    @Suppress("DEPRECATION")
    internal fun installed(pm: PackageManager): List<InstalledApp> {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launchable = pm.queryIntentActivities(launcher,0).mapNotNull { it.activityInfo?.packageName }.toSet()
        return pm.getInstalledApplications(0).filter {
            it.enabled && (it.packageName in launchable || (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0)
        }.map { InstalledApp(it.packageName,it.loadLabel(pm).toString()) }
            .sortedWith(compareBy({it.label},{it.packageName}))
    }

    fun normalizeDomain(raw: String): String {
        val value = raw.trim()
        if (value.isEmpty()) return ""
        val uri = try { URI(if ("://" in value) value else "https://$value") }
            catch (e: URISyntaxException) { throw VaultFault(VaultError.DOMAIN) }
        if (!uri.scheme.equals("https",true) || uri.rawQuery != null || uri.rawFragment != null ||
            uri.rawPath.orEmpty() !in listOf("","/")) throw VaultFault(VaultError.DOMAIN)
        val authority = uri.rawAuthority ?: throw VaultFault(VaultError.DOMAIN)
        val rawHost = authority.removeSuffix(":443")
        if (rawHost.any { it in "@:%[]\\*" }) throw VaultFault(VaultError.DOMAIN)
        val validation = IDNA.Info()
        val ascii = StringBuilder()
        val idna = IDNA.getUTS46Instance(IDNA.USE_STD3_RULES or IDNA.NONTRANSITIONAL_TO_ASCII or
            IDNA.CHECK_BIDI or IDNA.CHECK_CONTEXTJ or IDNA.CHECK_CONTEXTO)
        idna.nameToASCII(rawHost,ascii,validation)
        if (validation.hasErrors()) throw VaultFault(VaultError.DOMAIN)
        val host = ascii.toString().lowercase(Locale.ROOT).removeSuffix(".")
        if (host.length !in 3..253 || '.' !in host || host.split('.').any { it.isEmpty() }) throw VaultFault(VaultError.DOMAIN)
        return host
    }
}

internal object VaultPasswords {
    private val random = SecureRandom()
    private val groups = listOf("ABCDEFGHJKLMNPQRSTUVWXYZ","abcdefghijkmnopqrstuvwxyz","23456789","!#$%&*+-=?@_")
    private val alphabet = groups.joinToString("")

    fun generate(): CharArray {
        val chars = CharArray(24) { i ->
            val pool = groups.getOrNull(i) ?: alphabet
            pool[random.nextInt(pool.length)]
        }
        for (i in chars.lastIndex downTo 1) {
            val j = random.nextInt(i+1)
            val tmp = chars[i]; chars[i] = chars[j]; chars[j] = tmp
        }
        return chars
    }
}
