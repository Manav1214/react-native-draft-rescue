package com.draftrescue

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface DraftCipher {
  fun seal(plain: ByteArray, aad: ByteArray): ByteArray

  /** Throws [GeneralSecurityException] when the data was changed or the key is gone. */
  fun open(sealed: ByteArray, aad: ByteArray): ByteArray
}

/** AES-256-GCM with a key that never leaves Android Keystore. */
class KeystoreCipher : DraftCipher {
  override fun seal(plain: ByteArray, aad: ByteArray): ByteArray = try {
    encrypt(plain, aad)
  } catch (e: KeyPermanentlyInvalidatedException) {
    replaceKeyAndEncrypt(plain, aad)
  } catch (e: UnrecoverableKeyException) {
    replaceKeyAndEncrypt(plain, aad)
  }

  override fun open(sealed: ByteArray, aad: ByteArray): ByteArray {
    if (sealed.size < IV_BYTES + 16) throw GeneralSecurityException("Encrypted data is too short")
    val key = storedKey() ?: throw GeneralSecurityException("The draft key is gone")
    return Cipher.getInstance(TRANSFORM).run {
      init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, IV_BYTES))
      updateAAD(aad)
      doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }
  }

  private fun encrypt(plain: ByteArray, aad: ByteArray): ByteArray =
    Cipher.getInstance(TRANSFORM).run {
      init(Cipher.ENCRYPT_MODE, storedKey() ?: newKey())
      updateAAD(aad)
      iv + doFinal(plain)
    }

  /** Older drafts are already unreadable at this point, so a new key loses nothing more. */
  private fun replaceKeyAndEncrypt(plain: ByteArray, aad: ByteArray): ByteArray {
    keyStore().deleteEntry(ALIAS)
    return encrypt(plain, aad)
  }

  private fun keyStore() = KeyStore.getInstance(PROVIDER).apply { load(null) }

  private fun storedKey() = keyStore().getKey(ALIAS, null) as? SecretKey

  private fun newKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
    init(
      KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build()
    )
    generateKey()
  }

  private companion object {
    const val PROVIDER = "AndroidKeyStore"
    const val ALIAS = "com.draftrescue.drafts"
    const val TRANSFORM = "AES/GCM/NoPadding"
    const val IV_BYTES = 12
  }
}
