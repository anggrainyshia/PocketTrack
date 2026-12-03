package com.example.pockettrack.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "user_prefs")

class PreferencesRepository(private val context: Context) {
    companion object {
        private val CURRENCY_KEY        = stringPreferencesKey("currency")
        private val THEME_KEY           = stringPreferencesKey("theme_mode")
        // Tracks which Firebase uid Room was last synced against, so a sign-in with a
        // *different* uid on the same device (e.g. a shared device) can wipe the local
        // cache before syncing — otherwise the previous account's data would get pushed
        // into the new account's Firestore on the next sync sweep.
        private val LAST_SYNCED_UID_KEY = stringPreferencesKey("last_synced_uid")
    }

    val currencyFlow: Flow<String>       = context.dataStore.data.map { it[CURRENCY_KEY] ?: "IDR" }
    val themeModeFlow: Flow<String>      = context.dataStore.data.map { it[THEME_KEY]    ?: "System" }
    val lastSyncedUidFlow: Flow<String?> = context.dataStore.data.map { it[LAST_SYNCED_UID_KEY] }

    suspend fun setCurrency(currency: String) { context.dataStore.edit { it[CURRENCY_KEY] = currency } }
    suspend fun setThemeMode(mode: String)    { context.dataStore.edit { it[THEME_KEY]    = mode    } }

    suspend fun setLastSyncedUid(uid: String?) {
        context.dataStore.edit {
            if (uid == null) it.remove(LAST_SYNCED_UID_KEY) else it[LAST_SYNCED_UID_KEY] = uid
        }
    }
}
