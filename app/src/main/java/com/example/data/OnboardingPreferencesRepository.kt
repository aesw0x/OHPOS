package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.onboardingDataStore: DataStore<Preferences> by preferencesDataStore(name = "onboarding_settings")

class OnboardingPreferencesRepository(private val context: Context) {
    private val dataStore = context.onboardingDataStore

    companion object {
        val IS_COMPLETED = booleanPreferencesKey("is_completed")
    }

    val isCompletedFlow: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[IS_COMPLETED] ?: false
    }

    suspend fun setCompleted(completed: Boolean) {
        dataStore.edit { prefs ->
            prefs[IS_COMPLETED] = completed
        }
    }
}
