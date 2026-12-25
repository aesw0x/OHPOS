package com.example.util

import com.example.data.BillDao
import com.example.data.InvoiceNumberConfig
import com.example.data.InvoiceNumberFormat
import com.example.data.InvoiceNumberPreferencesRepository
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class NextInvoicePlan(
    val resolvedConfig: InvoiceNumberConfig,
    val didRollover: Boolean,
    val sequence: Int,
    val periodKey: String,
    val invoiceNumber: String
)

object InvoiceNumberGenerator {
    const val MAX_PREFIX_LENGTH = 4
    const val DEFAULT_PREFIX = "INV"
    const val GST_MAX_INVOICE_LENGTH = 16

    fun sanitizePrefixOrEmpty(raw: String): String {
        return raw.uppercase(Locale.US)
            .filter { it in 'A'..'Z' || it in '0'..'9' }
            .take(MAX_PREFIX_LENGTH)
    }

    fun sanitizePrefix(raw: String): String {
        return sanitizePrefixOrEmpty(raw).ifBlank { DEFAULT_PREFIX }
    }

    fun sanitizeForFilename(invoiceNumber: String): String {
        val cleaned = invoiceNumber.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return cleaned.ifBlank { "bill" }
    }

    fun getFinancialYearStartYear(
        timestampMs: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Int {
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = timestampMs }
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH)
        return if (month >= Calendar.APRIL) year else year - 1
    }

    fun getFinancialYearBounds(
        fyStartYear: Int,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Pair<Long, Long> {
        val start = firstDayOfFinancialYearMillis(fyStartYear, timeZone)
        val end = firstDayOfFinancialYearMillis(fyStartYear + 1, timeZone)
        return start to end
    }

    fun firstDayOfFinancialYearMillis(
        fyStartYear: Int,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Long {
        val cal = Calendar.getInstance(timeZone).apply {
            clear()
            set(fyStartYear, Calendar.APRIL, 1, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    fun formatFinancialYearShort(fyStartYear: Int): String {
        val startTwo = ((fyStartYear % 100) + 100) % 100
        val endTwo = (((fyStartYear + 1) % 100) + 100) % 100
        return String.format(Locale.US, "%02d-%02d", startTwo, endTwo)
    }

    fun formatFinancialYearLabel(fyStartYear: Int): String {
        val endTwo = (((fyStartYear + 1) % 100) + 100) % 100
        return String.format(Locale.US, "FY %d-%02d", fyStartYear, endTwo)
    }

    fun buildPeriodKey(
        format: InvoiceNumberFormat,
        prefix: String,
        timestampMs: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val cleanPrefix = sanitizePrefix(prefix)
        return when (format) {
            InvoiceNumberFormat.SIMPLE -> "SIMPLE"
            InvoiceNumberFormat.PREFIX_SERIAL -> "PREFIX_SERIAL:$cleanPrefix"
            InvoiceNumberFormat.DATE_SERIAL -> {
                val df = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { this.timeZone = timeZone }
                "DATE_SERIAL:${df.format(Date(timestampMs))}"
            }
            InvoiceNumberFormat.MONTH_SERIAL -> {
                val df = SimpleDateFormat("yyyy-MM", Locale.US).apply { this.timeZone = timeZone }
                "MONTH_SERIAL:${df.format(Date(timestampMs))}"
            }
            InvoiceNumberFormat.FY_SERIAL -> {
                val fyStart = getFinancialYearStartYear(timestampMs, timeZone)
                "FY_SERIAL:$fyStart"
            }
            InvoiceNumberFormat.PREFIX_FY_SERIAL -> {
                val fyStart = getFinancialYearStartYear(timestampMs, timeZone)
                "PREFIX_FY_SERIAL:$cleanPrefix:$fyStart"
            }
        }
    }

    fun formatNumber(
        format: InvoiceNumberFormat,
        sequence: Int,
        timestampMs: Long,
        prefix: String = DEFAULT_PREFIX,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val safeSeq = sequence.coerceAtLeast(1)
        val cleanPrefix = sanitizePrefix(prefix)
        val seqStr = if (format.minDigits > 1) {
            safeSeq.toString().padStart(format.minDigits, '0')
        } else {
            safeSeq.toString()
        }

        return when (format) {
            InvoiceNumberFormat.SIMPLE -> seqStr
            InvoiceNumberFormat.DATE_SERIAL -> {
                val df = SimpleDateFormat("yyMMdd", Locale.US).apply { this.timeZone = timeZone }
                "${df.format(Date(timestampMs))}-$seqStr"
            }
            InvoiceNumberFormat.PREFIX_SERIAL -> "$cleanPrefix-$seqStr"
            InvoiceNumberFormat.FY_SERIAL -> {
                val fyStart = getFinancialYearStartYear(timestampMs, timeZone)
                "${formatFinancialYearShort(fyStart)}/$seqStr"
            }
            InvoiceNumberFormat.PREFIX_FY_SERIAL -> {
                val fyStart = getFinancialYearStartYear(timestampMs, timeZone)
                "$cleanPrefix/${formatFinancialYearShort(fyStart)}/$seqStr"
            }
            InvoiceNumberFormat.MONTH_SERIAL -> {
                val df = SimpleDateFormat("yyyyMM", Locale.US).apply { this.timeZone = timeZone }
                "${df.format(Date(timestampMs))}-$seqStr"
            }
        }
    }

    fun resolveRollover(
        config: InvoiceNumberConfig,
        nowMs: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Pair<InvoiceNumberConfig, Boolean> {
        val currentFyStart = getFinancialYearStartYear(nowMs, timeZone)
        if (config.scheduledNextFyEnabled &&
            config.scheduledEffectiveFyStartYear > 0 &&
            currentFyStart >= config.scheduledEffectiveFyStartYear
        ) {
            val promotedPrefix = if (config.scheduledNextFyFormat.usesPrefix) {
                sanitizePrefix(config.scheduledNextFyPrefix)
            } else {
                config.customPrefix
            }
            val updated = config.copy(
                activeFormat = config.scheduledNextFyFormat,
                customPrefix = promotedPrefix,
                lastSequence = 0,
                lastPeriodKey = "",
                isSequenceInitialized = true,
                pendingStartSequence = 0,
                pendingStartPeriodKey = "",
                scheduledNextFyEnabled = false,
                scheduledEffectiveFyStartYear = 0
            )
            return updated to true
        }
        return config to false
    }

    fun computeNextPlan(
        config: InvoiceNumberConfig,
        nowMs: Long,
        existingFyInvoiceNumbers: Set<String>,
        maxExistingBillId: Int,
        timeZone: TimeZone = TimeZone.getDefault()
    ): NextInvoicePlan {
        val (effective, didRollover) = resolveRollover(config, nowMs, timeZone)
        val periodKey = buildPeriodKey(effective.activeFormat, effective.customPrefix, nowMs, timeZone)

        val candidateSeq = when {
            effective.pendingStartSequence >= 1 && effective.pendingStartPeriodKey == periodKey ->
                effective.pendingStartSequence
            !effective.isSequenceInitialized &&
                effective.activeFormat == InvoiceNumberFormat.SIMPLE &&
                maxExistingBillId > 0 ->
                maxExistingBillId + 1
            effective.lastPeriodKey == periodKey && effective.lastSequence > 0 ->
                effective.lastSequence + 1
            else -> 1
        }

        var seq = candidateSeq.coerceAtLeast(1)
        var formatted = formatNumber(effective.activeFormat, seq, nowMs, effective.customPrefix, timeZone)
        while (formatted in existingFyInvoiceNumbers) {
            seq++
            formatted = formatNumber(effective.activeFormat, seq, nowMs, effective.customPrefix, timeZone)
        }

        return NextInvoicePlan(
            resolvedConfig = effective,
            didRollover = didRollover,
            sequence = seq,
            periodKey = periodKey,
            invoiceNumber = formatted
        )
    }

    suspend fun applyScheduledRolloverIfDue(
        repo: InvoiceNumberPreferencesRepository,
        nowMs: Long = System.currentTimeMillis()
    ): InvoiceNumberConfig {
        val current = repo.configFlow.first()
        val (resolved, didRollover) = resolveRollover(current, nowMs)
        if (didRollover) {
            repo.applyRollover(resolved)
        }
        return resolved
    }

    suspend fun prepareNextInvoiceNumber(
        repo: InvoiceNumberPreferencesRepository,
        billDao: BillDao,
        nowMs: Long = System.currentTimeMillis()
    ): NextInvoicePlan {
        val current = repo.configFlow.first()
        val fyStartYear = getFinancialYearStartYear(nowMs)
        val (fyStartMs, fyEndMs) = getFinancialYearBounds(fyStartYear)
        val maxBillId = billDao.getMaxBillIdSync()

        // Fast O(1) indexed check handles the 99.99% case without loading the entire FY into RAM.
        val initialPlan = computeNextPlan(
            config = current,
            nowMs = nowMs,
            existingFyInvoiceNumbers = emptySet(),
            maxExistingBillId = maxBillId
        )
        if (!billDao.existsInvoiceNumberInRangeSync(initialPlan.invoiceNumber, fyStartMs, fyEndMs)) {
            return initialPlan
        }

        // Only on actual collision, load FY invoice numbers once to avoid N+1 sequential queries.
        val existingNumbers = billDao.getInvoiceNumbersInRangeSync(fyStartMs, fyEndMs).toHashSet()
        return computeNextPlan(
            config = current,
            nowMs = nowMs,
            existingFyInvoiceNumbers = existingNumbers,
            maxExistingBillId = maxBillId
        )
    }
}
