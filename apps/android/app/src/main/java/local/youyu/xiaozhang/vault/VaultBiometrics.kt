package local.youyu.xiaozhang.vault

import android.app.Activity
import android.app.AlertDialog
import android.hardware.biometrics.BiometricPrompt
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.fingerprint.FingerprintManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.view.WindowManager
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal const val BIO_ALIAS_PREFIX = "youyu-vault-bio-v1-"

sealed interface BioResult {
    class Success(val cipher: Cipher) : BioResult
    data object Cancelled : BioResult
    data object Unavailable : BioResult
}

interface VaultBiometrics {
    fun encrypt(alias: String): Cipher
    fun decrypt(alias: String, iv: ByteArray): Cipher
    fun authenticate(cipher: Cipher, onResult: (BioResult) -> Unit): () -> Unit
    fun delete(alias: String)
}

@Suppress("DEPRECATION")
internal class PlatformVaultBiometrics(private val activity: Activity) : VaultBiometrics {
    private fun keys() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    override fun encrypt(alias: String): Cipher {
        val spec = KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= 30) {
            spec.setUserAuthenticationParameters(0,KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else spec.setUserAuthenticationValidityDurationSeconds(-1)
        val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run {
            init(spec.build()); generateKey()
        }
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE,key) }
    }

    override fun decrypt(alias: String, iv: ByteArray): Cipher {
        val key = keys().getKey(alias,null) as? SecretKey ?: throw KeyPermanentlyInvalidatedException()
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,iv)) }
    }

    override fun delete(alias: String) { if (alias.startsWith(BIO_ALIAS_PREFIX)) keys().deleteEntry(alias) }

    override fun authenticate(cipher: Cipher, onResult: (BioResult) -> Unit): () -> Unit {
        val signal = CancellationSignal()
        if (Build.VERSION.SDK_INT >= 28) {
            val prompt = BiometricPrompt.Builder(activity).setTitle("验证身份以使用密码库")
                .setNegativeButton("取消",activity.mainExecutor) { _, _ -> onResult(BioResult.Cancelled) }
            if (Build.VERSION.SDK_INT >= 30) prompt.setAllowedAuthenticators(BIOMETRIC_STRONG)
            prompt.build().authenticate(BiometricPrompt.CryptoObject(cipher),signal,activity.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        val authorized = result.cryptoObject?.cipher
                        onResult(if (authorized === cipher) BioResult.Success(cipher) else BioResult.Unavailable)
                    }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        onResult(if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED ||
                            errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED) BioResult.Cancelled else BioResult.Unavailable)
                    }
                })
            return { signal.cancel() }
        }

        val manager = activity.getSystemService(FingerprintManager::class.java)
        if (manager == null || !manager.isHardwareDetected || !manager.hasEnrolledFingerprints()) {
            onResult(BioResult.Unavailable)
            return {}
        }
        val dialog = AlertDialog.Builder(activity).setTitle("验证身份以使用密码库").setMessage("请触摸指纹传感器。")
            .setNegativeButton("取消") { _,_ -> signal.cancel(); onResult(BioResult.Cancelled) }
            .setOnCancelListener { signal.cancel(); onResult(BioResult.Cancelled) }.create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        manager.authenticate(FingerprintManager.CryptoObject(cipher),signal,0,
            object : FingerprintManager.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: FingerprintManager.AuthenticationResult) {
                    dialog.dismiss()
                    onResult(if (result.cryptoObject.cipher === cipher) BioResult.Success(cipher) else BioResult.Unavailable)
                }
                override fun onAuthenticationError(code: Int, message: CharSequence) {
                    dialog.dismiss()
                    onResult(if (code == FingerprintManager.FINGERPRINT_ERROR_CANCELED) BioResult.Cancelled else BioResult.Unavailable)
                }
            },Handler(Looper.getMainLooper()))
        return { signal.cancel(); dialog.dismiss() }
    }
}
