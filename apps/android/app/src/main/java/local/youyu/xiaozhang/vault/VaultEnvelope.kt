package local.youyu.xiaozhang.vault


import java.security.SecureRandom
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

enum class VaultError(val display: String) {
    NO_RECOVERY("尚未设置恢复码，请使用主密码"),
    RECOVERY_INPUT("恢复码格式无效，请核对已保存的恢复码"),
    RECOVERY_CONFIRM("恢复码核对不一致"),
    CREDENTIAL("凭证未通过或密钥信息损坏"),
    INTEGRITY("密码库完整性校验失败"),
    FORMAT("密码库文件格式损坏"),
    VERSION("此版本的密码库暂不支持"),
    SAME_PASSWORD("新主密码须与当前主密码不同"),
    PASSWORD_LENGTH("主密码需为 12 至 256 个字符"),
    CONFLICT("密码库已更改，请重新解锁"),
    LOCKED("密码库已锁定"),
    SIZE("密码库内容超过容量限制"),
    TARGET("无法核对已安装应用的当前签名，请重新选择"),
    DOMAIN("请输入完整网站域名或 HTTPS 网站地址，限标准端口且不含路径、通配符或账户信息"),
    ENTRY("请输入条目名称和密码，并核对条目格式")
}

class VaultFault(val reason: VaultError) : Exception(reason.display)

data class VaultEntry(
    val id: String, val title: String, val username: String, val password: String,
    val packageName: String = "", val certificate: String = "", val domain: String = "",
    val notes: String = "", val group: String = "", val deletedAt: Long? = null
) {
    override fun toString() = "VaultEntry(redacted)"
}

internal object VaultEnvelope {
    const val MAX_SIZE = 512 * 1024
    private val magic = "YYVAULT".toByteArray(Charsets.US_ASCII)
    private const val VERSION = 1
    private const val ID_SIZE = 16
    private const val SALT_SIZE = 16
    private const val IV_SIZE = 12
    private const val WRAP_SIZE = 32 + 16
    private val random = SecureRandom()
    private val columns = listOf("id","title","username","password","packageName","certificate","domain","notes","group")

    fun randomBytes(count: Int) = ByteArray(count).also(random::nextBytes)

    // prefix contains the suite, vault identity and all portable credential slots.
    class Parsed(val prefix: ByteArray, val iv: ByteArray, val ciphertext: ByteArray) {
        val identity get() = prefix.copyOfRange(0,24)
        val masterSlot get() = prefix.copyOfRange(0,100)
        val recoverySlot get() = prefix.copyOfRange(100,prefix.size)
        val hasRecovery get() = prefix[100].toInt() == 1
    }

    fun parse(bytes: ByteArray): Parsed {
        if (bytes.size > MAX_SIZE) throw VaultFault(VaultError.SIZE)
        val fixed = magic.size + 1 + ID_SIZE + SALT_SIZE + IV_SIZE + WRAP_SIZE + 1
        if (bytes.size < fixed + IV_SIZE + 16 || !bytes.copyOfRange(0, magic.size).contentEquals(magic))
            throw VaultFault(VaultError.FORMAT)
        if (bytes[magic.size].toInt() != VERSION) throw VaultFault(VaultError.VERSION)
        val end = when (bytes[fixed-1].toInt()) {
            0 -> fixed
            1 -> fixed + IV_SIZE + WRAP_SIZE
            else -> throw VaultFault(VaultError.FORMAT)
        }
        if (bytes.size < end + IV_SIZE + 16) throw VaultFault(VaultError.FORMAT)
        return Parsed(bytes.copyOfRange(0,end), bytes.copyOfRange(end,end+IV_SIZE), bytes.copyOfRange(end+IV_SIZE,bytes.size))
    }

    fun checkNewPassword(password: CharArray) {
        if (password.size !in 12..256) throw VaultFault(VaultError.PASSWORD_LENGTH)
    }

    private fun derive(password: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password, salt, 600_000, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }

    internal fun crypt(mode: Int, key: ByteArray, iv: ByteArray, aad: ByteArray, bytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(mode, SecretKeySpec(key,"AES"), GCMParameterSpec(128,iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(bytes)
    }

    fun initialPrefix(password: CharArray, dek: ByteArray): ByteArray {
        checkNewPassword(password)
        val identity = magic + byteArrayOf(VERSION.toByte()) + randomBytes(ID_SIZE)
        return passwordPrefix(identity,password,dek) + byteArrayOf(0)
    }

    fun rewrapMaster(parsed: Parsed, password: CharArray, dek: ByteArray): ByteArray {
        checkNewPassword(password)
        return passwordPrefix(parsed.identity,password,dek) +
            parsed.recoverySlot
    }

    fun passwordPrefix(identity: ByteArray,password: CharArray,dek: ByteArray): ByteArray {
        val salt = randomBytes(SALT_SIZE)
        val iv = randomBytes(IV_SIZE)
        val kek = derive(password,salt)
        return try {
            val wrapped = crypt(Cipher.ENCRYPT_MODE, kek, iv, identity + byteArrayOf(1) + salt + iv, dek)
            identity + salt + iv + wrapped
        } finally { kek.fill(0) }
    }

    fun unwrap(parsed: Parsed, password: CharArray): ByteArray {
        if (password.size !in 12..256) throw VaultFault(VaultError.CREDENTIAL)
        val header = parsed.prefix
        val identity = header.copyOfRange(0,24)
        val salt = header.copyOfRange(24,40)
        val iv = header.copyOfRange(40,52)
        val kek = derive(password,salt)
        return try {
            crypt(Cipher.DECRYPT_MODE, kek, iv, identity + byteArrayOf(1) + salt + iv, header.copyOfRange(52,100))
        } catch (e: BadPaddingException) { throw VaultFault(VaultError.CREDENTIAL) }
        finally { kek.fill(0) }
    }

    private fun validateEntry(e: VaultEntry) {
        if (e.id.isBlank() || e.id.length > 128 || e.title.isBlank() || e.password.isEmpty() ||
            e.deletedAt?.let { it < 0 } == true || e.packageName.isEmpty() != e.certificate.isEmpty() ||
            (e.certificate.isNotEmpty() && !e.certificate.matches(Regex("[0-9a-f]{64}"))))
            throw VaultFault(VaultError.ENTRY)
    }

    fun seal(prefix: ByteArray, dek: ByteArray, entries: List<VaultEntry>): ByteArray {
        if (entries.size > MAX_SIZE / 32) throw VaultFault(VaultError.SIZE)
        val array = JSONArray()
        val ids = HashSet<String>()
        var chars = 0L
        for (entry in entries) {
            validateEntry(entry)
            if (!ids.add(entry.id)) throw VaultFault(VaultError.ENTRY)
            val fields = listOf(entry.id,entry.title,entry.username,entry.password,entry.packageName,
                entry.certificate,entry.domain,entry.notes,entry.group)
            chars += fields.sumOf { it.length.toLong() }
            if (chars > MAX_SIZE) throw VaultFault(VaultError.SIZE)
            val row = JSONObject()
            columns.forEachIndexed { index, column -> row.put(column,fields[index]) }
            row.put("deletedAt",entry.deletedAt ?: JSONObject.NULL)
            array.put(row)
        }
        val body = JSONObject().put("version",1).put("entries",array).toString().toByteArray(Charsets.UTF_8)
        try {
            val iv = randomBytes(IV_SIZE)
            val header = prefix + iv
            if (header.size + body.size + 16 > MAX_SIZE) throw VaultFault(VaultError.SIZE)
            return header + crypt(Cipher.ENCRYPT_MODE,dek,iv,header,body)
        } finally { body.fill(0) }
    }

    fun read(parsed: Parsed, dek: ByteArray): List<VaultEntry> {
        val body = try { crypt(Cipher.DECRYPT_MODE,dek,parsed.iv,parsed.prefix + parsed.iv,parsed.ciphertext) }
        catch (e: BadPaddingException) { throw VaultFault(VaultError.INTEGRITY) }
        try {
            val root = JSONObject(String(body,Charsets.UTF_8))
            if (root.get("version") != 1 || root.length() != 2) throw VaultFault(VaultError.FORMAT)
            val rows = root.getJSONArray("entries")
            val ids = HashSet<String>()
            return (0 until rows.length()).map { index ->
                val row = rows.getJSONObject(index)
                if (row.length() != columns.size + 1) throw VaultFault(VaultError.FORMAT)
                val v = columns.map { row.get(it) as? String ?: throw VaultFault(VaultError.FORMAT) }
                val deleted = when (val value = row.get("deletedAt")) {
                    JSONObject.NULL -> null
                    is Int -> value.toLong()
                    is Long -> value
                    else -> throw VaultFault(VaultError.FORMAT)
                }
                VaultEntry(v[0],v[1],v[2],v[3],v[4],v[5],v[6],v[7],v[8],deleted).also {
                    validateEntry(it)
                    if (!ids.add(it.id)) throw VaultFault(VaultError.ENTRY)
                }
            }
        } catch (e: JSONException) { throw VaultFault(VaultError.FORMAT) }
        finally { body.fill(0) }
    }
}
