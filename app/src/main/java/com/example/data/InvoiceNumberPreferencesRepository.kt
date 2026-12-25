package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.invoiceNumberDataStore: DataStore<Preferences> by preferencesDataStore(name = "invoice_number_settings")

enum class InvoiceNumberFormat(
    val displayName: String,
    val patternLabel: String,
    val description: String,
    val resetCycleLabel: String,
    val usesPrefix: Boolean,
    val minDigits: Int
) {
    SIMPLE(
        displayName = "Simple Number",
        patternLabel = "1, 2, 3...",
        description = "Classic sequential numbering.",
        resetCycleLabel = "Continuous",
        usesPrefix = false,
        minDigits = 1
    ),
    DATE_SERIAL(
        displayName = "Date + Daily Serial",
        patternLabel = "YYMMDD-001",
        description = "Date-stamped counter that resets daily.",
        resetCycleLabel = "Resets daily",
        usesPrefix = false,
        minDigits = 3
    ),
    PREFIX_SERIAL(
        displayName = "Prefixed Serial",
        patternLabel = "INV-0001",
        description = "Custom prefix with sequential counter.",
        resetCycleLabel = "Continuous",
        usesPrefix = true,
        minDigits = 4
    ),
    FY_SERIAL(
        displayName = "Financial Year Serial",
        patternLabel = "26-27/0001",
        description = "Indian Financial Year (Apr–Mar) series.",
        resetCycleLabel = "Resets every Apr 1",
        usesPrefix = false,
        minDigits = 4
    ),
    PREFIX_FY_SERIAL(
        displayName = "Prefix + Financial Year",
        patternLabel = "INV/26-27/0001",
        description = "GST-ready tax invoice format with prefix & FY.",
        resetCycleLabel = "Resets every Apr 1",
        usesPrefix = true,
        minDigits = 4
    ),
    MONTH_SERIAL(
        displayName = "Month + Serial",
        patternLabel = "YYYYMM-001",
        description = "Monthly counter for GSTR-1 reconciliation.",
        resetCycleLabel = "Resets monthly",
        usesPrefix = false,
        minDigits = 3
    );

    companion object {
        fun fromName(name: String?): InvoiceNumberFormat =
            entries.firstOrNull { it.name == name } ?: SIMPLE
    }
}

data class InvoiceNumberConfig(
    val activeFormat: InvoiceNumberFormat = InvoiceNumberFormat.SIMPLE,
    val customPrefix: String = "INV",
    val lastSequence: Int = 0,
    val lastPeriodKey: String = "",
    val isSequenceInitialized: Boolean = false,
    val pendingStartSequence: Int = 0,
    val pendingStartPeriodKey: String = "",
    val scheduledNextFyEnabled: Boolean = false,
    val scheduledNextFyFormat: InvoiceNumberFormat = InvoiceNumberFormat.FY_SERIAL,
    val scheduledNextFyPrefix: String = "INV",
    val scheduledEffectiveFyStartYear: Int = 0
)

class InvoiceNumberPreferencesRepository(private val context: Context) {
    private val dataStore = context.invoiceNumberDataStore

    companion object {
        val ACTIVE_FORMAT = stringPreferencesKey("active_format")
        val CUSTOM_PREFIX = stringPreferencesKey("custom_prefix")
        val LAST_SEQUENCE = intPreferencesKey("last_sequence")
        val LAST_PERIOD_KEY = stringPreferencesKey("last_period_key")
        val IS_SEQUENCE_INITIALIZED = booleanPreferencesKey("is_sequence_initialized")
        val PENDING_START_SEQUENCE = intPreferencesKey("pending_start_sequence")
        val PENDING_START_PERIOD_KEY = stringPreferencesKey("pending_start_period_key")
        val SCHEDULED_NEXT_FY_ENABLED = booleanPreferencesKey("scheduled_next_fy_enabled")
        val SCHEDULED_NEXT_FY_FORMAT = stringPreferencesKey("scheduled_next_fy_format")
        val SCHEDULED_NEXT_FY_PREFIX = stringPreferencesKey("scheduled_next_fy_prefix")
        val SCHEDULED_EFFECTIVE_FY_START_YEAR = intPreferencesKey("scheduled_effective_fy_start_year")
    }

    val configFlow: Flow<InvoiceNumberConfig> = dataStore.data.map { prefs ->
        InvoiceNumberConfig(
            activeFormat = InvoiceNumberFormat.fromName(prefs[ACTIVE_FORMAT]),
            customPrefix = prefs[CUSTOM_PREFIX] ?: "INV",
            lastSequence = prefs[LAST_SEQUENCE] ?: 0,
            lastPeriodKey = prefs[LAST_PERIOD_KEY] ?: "",
            isSequenceInitialized = prefs[IS_SEQUENCE_INITIALIZED] ?: false,
            pendingStartSequence = prefs[PENDING_START_SEQUENCE] ?: 0,
            pendingStartPeriodKey = prefs[PENDING_START_PERIOD_KEY] ?: "",
            scheduledNextFyEnabled = prefs[SCHEDULED_NEXT_FY_ENABLED] ?: false,
            scheduledNextFyFormat = InvoiceNumberFormat.fromName(
                prefs[SCHEDULED_NEXT_FY_FORMAT] ?: InvoiceNumberFormat.FY_SERIAL.name
            ),
            scheduledNextFyPrefix = prefs[SCHEDULED_NEXT_FY_PREFIX] ?: "INV",
            scheduledEffectiveFyStartYear = prefs[SCHEDULED_EFFECTIVE_FY_START_YEAR] ?: 0
        )
    }

    suspend fun saveSettings(
        activeFormat: InvoiceNumberFormat,
        customPrefix: String,
        pendingStartSequence: Int,
        pendingStartPeriodKey: String,
        scheduledNextFyEnabled: Boolean,
        scheduledNextFyFormat: InvoiceNumberFormat,
        scheduledNextFyPrefix: String,
        scheduledEffectiveFyStartYear: Int,
        markInitialized: Boolean = true
    ) {
        dataStore.edit { prefs ->
            prefs[ACTIVE_FORMAT] = activeFormat.name
            prefs[CUSTOM_PREFIX] = customPrefix
            prefs[PENDING_START_SEQUENCE] = pendingStartSequence
            prefs[PENDING_START_PERIOD_KEY] = pendingStartPeriodKey
            prefs[SCHEDULED_NEXT_FY_ENABLED] = scheduledNextFyEnabled
            prefs[SCHEDULED_NEXT_FY_FORMAT] = scheduledNextFyFormat.name
            prefs[SCHEDULED_NEXT_FY_PREFIX] = scheduledNextFyPrefix
            prefs[SCHEDULED_EFFECTIVE_FY_START_YEAR] = scheduledEffectiveFyStartYear
            if (markInitialized) {
                prefs[IS_SEQUENCE_INITIALIZED] = true
            }
        }
    }

    suspend fun applyRollover(newConfig: InvoiceNumberConfig) {
        dataStore.edit { prefs ->
            prefs[ACTIVE_FORMAT] = newConfig.activeFormat.name
            prefs[CUSTOM_PREFIX] = newConfig.customPrefix
            prefs[LAST_SEQUENCE] = 0
            prefs[LAST_PERIOD_KEY] = ""
            prefs[IS_SEQUENCE_INITIALIZED] = true
            prefs[PENDING_START_SEQUENCE] = 0
            prefs[PENDING_START_PERIOD_KEY] = ""
            prefs[SCHEDULED_NEXT_FY_ENABLED] = false
            prefs[SCHEDULED_EFFECTIVE_FY_START_YEAR] = 0
        }
    }

    suspend fun commitIssuedNumber(
        resolvedConfig: InvoiceNumberConfig,
        issuedSequence: Int,
        periodKey: String
    ) {
        dataStore.edit { prefs ->
            prefs[ACTIVE_FORMAT] = resolvedConfig.activeFormat.name
            prefs[CUSTOM_PREFIX] = resolvedConfig.customPrefix
            prefs[LAST_SEQUENCE] = issuedSequence
            prefs[LAST_PERIOD_KEY] = periodKey
            prefs[IS_SEQUENCE_INITIALIZED] = true
            prefs[PENDING_START_SEQUENCE] = 0
            prefs[PENDING_START_PERIOD_KEY] = ""
            prefs[SCHEDULED_NEXT_FY_ENABLED] = resolvedConfig.scheduledNextFyEnabled
            prefs[SCHEDULED_NEXT_FY_FORMAT] = resolvedConfig.scheduledNextFyFormat.name
            prefs[SCHEDULED_NEXT_FY_PREFIX] = resolvedConfig.scheduledNextFyPrefix
            prefs[SCHEDULED_EFFECTIVE_FY_START_YEAR] = resolvedConfig.scheduledEffectiveFyStartYear
        }
    }
}
