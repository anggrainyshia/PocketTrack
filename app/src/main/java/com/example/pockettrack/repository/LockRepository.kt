package com.example.pockettrack.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.MessageDigest
import com.example.pockettrack.domain.PinAttempts

/**
 * Stores the App Lock PIN (hashed, never plaintext) and lock/biometric toggles in
 * EncryptedSharedPreferences — deliberately not Room, per the design handoff.
 */
class LockRepository(private val context: Context) {
    private val prefs: SharedPreferences by lazy { openPrefs() }

    companion object {
        private const val PREFS_NAME     = "pockettrack_lock_prefs"
        private const val KEY_PIN_HASH   = "pin_hash"
        private const val KEY_LOCK_ON    = "lock_enabled"
        private const val KEY_BIOMETRIC  = "biometric_enabled"
    }

    /**
     * Opens the encrypted prefs, self-healing if the on-disk keyset can't be decrypted
     * with the current Android Keystore key. This happens in practice on some OEM builds
     * (observed on a Samsung One UI device) where `pm clear` / an app-data wipe doesn't
     * atomically clear the Keystore-backed master key alongside the SharedPreferences
     * file, leaving a stale key that no longer matches the stored ciphertext and makes
     * every future read throw `AEADBadTagException`. Since AppViewModel reads lock state
     * eagerly at construction time, an unhandled throw here crashes the app on every
     * launch with no way to recover short of a full uninstall. There's no way to recover
     * the old (undecryptable) PIN/lock settings in that state anyway, so the safe repair
     * is to wipe the corrupted prefs file and the master key, then rebuild fresh —
     * equivalent to App Lock defaulting back to "off" rather than bricking the app.
     */
    private fun openPrefs(): SharedPreferences =
        try {
            buildEncryptedPrefs()
        } catch (e: Exception) {
            context.deleteSharedPreferences(PREFS_NAME)
            runCatching {
                java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                    .deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
            }
            buildEncryptedPrefs()
        }

    private fun buildEncryptedPrefs(): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private fun hash(pin: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(pin.toByteArray())
            .joinToString("") { "%02x".format(it) }

    fun isPinSet(): Boolean = prefs.contains(KEY_PIN_HASH)

    fun setPin(pin: String) {
        require(pin.length == 4 && pin.all { it in '0'..'9' })
        resetAttempts()
        prefs.edit().putString(KEY_PIN_HASH, hash(pin)).apply()
    }

    private fun attempts() = PinAttempts(prefs.getInt("pin_failures", 0), prefs.getLong("pin_blocked_until", 0))

    fun retrySeconds(): Long = attempts().remainingSeconds(System.currentTimeMillis())

    fun resetAttempts() {
        prefs.edit().remove("pin_failures").remove("pin_blocked_until").commit()
    }

    fun verifyPin(pin: String): Boolean {
        val state = attempts()
        val now = System.currentTimeMillis()
        if (state.remainingSeconds(now) > 0) return false
        val correct = prefs.getString(KEY_PIN_HASH, null) == hash(pin)
        if (correct) resetAttempts() else {
            val next = state.failed(now)
            prefs.edit().putInt("pin_failures", next.failures)
                .putLong("pin_blocked_until", next.blockedUntil).commit()
        }
        return correct
    }

    fun clearPin() {
        prefs.edit().remove(KEY_PIN_HASH).apply()
    }

    fun isLockEnabled(): Boolean = prefs.getBoolean(KEY_LOCK_ON, false)

    fun setLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LOCK_ON, enabled).apply()
    }

    fun isBiometricEnabled(): Boolean = prefs.getBoolean(KEY_BIOMETRIC, false)

    fun setBiometricEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BIOMETRIC, enabled).apply()
    }
}
