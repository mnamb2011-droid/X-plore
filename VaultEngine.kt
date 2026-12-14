package com.xplore.multitab

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object VaultEngine {
    private const val PREF_NAME = "xplore_vault_prefs"
    private const val KEY_PIN_HASH = "pin_hash"

    fun vaultDir(context: Context): File = File(context.filesDir, "encrypted_vault").apply { mkdirs() }

    fun hasPin(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return !prefs.getString(KEY_PIN_HASH, null).isNullOrEmpty()
    }

    fun setPin(context: Context, pin: String) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_PIN_HASH, sha256Hex("xplore_vault_salt:$pin")).apply()
    }

    fun verifyPin(context: Context, pin: String): Boolean {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_PIN_HASH, null) ?: return false
        return saved == sha256Hex("xplore_vault_salt:$pin")
    }

    private fun deriveKey(context: Context): SecretKeySpec {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        var masterHex = prefs.getString("master_key", null)
        if (masterHex == null) {
            val rnd = ByteArray(32)
            SecureRandom().nextBytes(rnd)
            masterHex = rnd.joinToString("") { "%02x".format(it) }
            prefs.edit().putString("master_key", masterHex).apply()
        }
        val keyBytes = ByteArray(32) { i -> masterHex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        return SecretKeySpec(keyBytes, "AES")
    }

    fun encryptIntoVault(context: Context, source: File, deleteOriginal: Boolean = false): File {
        val iv = ByteArray(12)
        SecureRandom().nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(context), GCMParameterSpec(128, iv))
        val outFile = File(vaultDir(context), "${source.name}.xvault")
        FileOutputStream(outFile).use { fos ->
            fos.write(iv)
            CipherOutputStream(fos, cipher).use { cos ->
                FileInputStream(source).use { fis -> fis.copyTo(cos, 64 * 1024) }
            }
        }
        if (deleteOriginal) source.delete()
        return outFile
    }

    fun decryptFromVault(context: Context, vaultFile: File, destDir: File): File {
        val origName = vaultFile.name.removeSuffix(".xvault")
        val outFile = File(destDir, origName)
        FileInputStream(vaultFile).use { fis ->
            val iv = ByteArray(12)
            val n = fis.read(iv)
            require(n == 12) { "ملف خزنة تالف" }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, deriveKey(context), GCMParameterSpec(128, iv))
            CipherInputStream(fis, cipher).use { cis ->
                FileOutputStream(outFile).use { fos -> cis.copyTo(fos, 64 * 1024) }
            }
        }
        return outFile
    }

    fun listVaultFiles(context: Context): List<File> {
        return vaultDir(context).listFiles()?.filter { it.isFile }?.sortedBy { it.name.lowercase() }.orEmpty()
    }

    private fun sha256Hex(text: String): String {
        val dig = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return dig.joinToString("") { "%02x".format(it) }
    }
}
