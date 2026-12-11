package com.agentos.app.telephony

import android.content.Context
import android.util.Log
import com.agentos.app.native.executors.ContactsLookup
import com.agentos.app.native.executors.SendSmsExecutor
import com.agentos.core.model.AgentContext
import com.agentos.core.model.asParam
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate

private const val TAG = "MissedCallAutoResponder"

/**
 * Optionally texts an unknown, non-spam missed caller asking who they are. It fires from
 * [IncomingCallListener] / [AgentOsInCallService] on a missed call, outside the classify → plan →
 * execute pipeline: there's no utterance, and no confirmation sheet.
 *
 * Because it sends SMS with nobody tapping anything, the 2026-12-04 security pass made it
 * conservative. Caller ID can be spoofed, so without limits anyone could make the phone text
 * numbers of their choosing, and the reply tells a scammer the line is live. Now:
 * - **Off by default.** The user turns it on in Your profile ([AutoTextSettings]).
 * - **Indian mobile numbers only** ([normalizeIndianMobile]): no short codes, premium or service
 *   numbers, landlines, international numbers or withheld callers.
 * - **Each number at most once, ever**, remembered across restarts. Before, the list was
 *   in memory, so a restart meant the same caller could be texted again.
 * - **At most [DAILY_CAP] texts a day.**
 * - Still skipped: saved contacts and numbers on the user's block list.
 */
object MissedCallAutoResponder {
    const val DAILY_CAP = 3
    const val MESSAGE = "Sorry I missed your call — who's this?"

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    // Serialises the check-and-record, so two missed calls at once (dual SIM) can't both pass
    // the daily cap or both text the same number.
    private val lock = Mutex()

    fun onMissedCall(appContext: Context, number: String) {
        scope.launch {
            val decision = lock.withLock {
                val today = LocalDate.now()
                val d = decide(
                    enabled = AutoTextSettings.isEnabled(appContext),
                    number = number,
                    isContact = runCatching { ContactsLookup.queryByNumber(appContext, number) }.getOrNull() != null,
                    isBlocked = runCatching { SpamListStore.isBlocked(appContext, number) }.getOrDefault(false),
                    history = AutoTextSettings.history(appContext),
                    today = today,
                )
                // Recorded before sending: a failed send still counts, so a caller can't retry
                // until one goes through.
                if (d == Decision.SEND) AutoTextSettings.record(appContext, normalizeIndianMobile(number)!!, today)
                d
            }
            if (decision != Decision.SEND) {
                Log.i(TAG, "Missed call: not auto-texting ($decision)")
                return@launch
            }
            val result = SendSmsExecutor(appContext).execute(
                mapOf("number" to number.asParam(), "message" to MESSAGE.asParam()),
                AgentContext(),
            )
            if (result.success) {
                Log.i(TAG, "Auto-texted an unknown missed caller")
                IncomingEventBus.emit(IncomingEvent.MissedCallAutoTexted(number))
            } else {
                Log.w(TAG, "Failed to auto-text an unknown missed caller: ${result.errorReason}")
            }
        }
    }

    enum class Decision { SEND, OFF, NOT_ELIGIBLE, CONTACT, BLOCKED, ALREADY_TEXTED, DAILY_CAP_REACHED }

    /** Everything that decides whether to text, with no Android calls, so it can be unit-tested. */
    internal fun decide(
        enabled: Boolean,
        number: String,
        isContact: Boolean,
        isBlocked: Boolean,
        history: Map<String, LocalDate>,
        today: LocalDate,
    ): Decision {
        if (!enabled) return Decision.OFF
        val key = normalizeIndianMobile(number) ?: return Decision.NOT_ELIGIBLE
        if (isContact) return Decision.CONTACT
        if (isBlocked) return Decision.BLOCKED
        if (key in history) return Decision.ALREADY_TEXTED
        if (history.values.count { it == today } >= DAILY_CAP) return Decision.DAILY_CAP_REACHED
        return Decision.SEND
    }
}

/**
 * The 10-digit national number when [raw] is an Indian mobile number (+91 / 91 / 0 prefix or
 * none, then 10 digits starting 6–9), else null. Anything else, such as a short code, a 1800/1900
 * service number, a landline, a foreign number or a withheld caller, is never auto-texted.
 */
internal fun normalizeIndianMobile(raw: String): String? {
    if (raw.any { it.isLetter() }) return null
    val digits = raw.filter { it.isDigit() }
    val national = when {
        raw.trim().startsWith("+") -> if (digits.length == 12 && digits.startsWith("91")) digits.substring(2) else return null
        digits.length == 12 && digits.startsWith("91") -> digits.substring(2)
        digits.length == 11 && digits.startsWith("0") -> digits.substring(1)
        digits.length == 10 -> digits
        else -> return null
    }
    return national.takeIf { it.first() in '6'..'9' }
}

/** The on/off setting and the numbers already texted, kept across restarts. */
object AutoTextSettings {
    private const val PREFS = "missed_call_auto_text"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_HISTORY = "texted" // "9876543210=2026-12-04" entries

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun history(context: Context): Map<String, LocalDate> =
        prefs(context).getStringSet(KEY_HISTORY, emptySet()).orEmpty().mapNotNull { entry ->
            val parts = entry.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
            runCatching { parts[0] to LocalDate.parse(parts[1]) }.getOrNull()
        }.toMap()

    fun record(context: Context, number: String, day: LocalDate) {
        val updated = history(context) + (number to day)
        prefs(context).edit().putStringSet(KEY_HISTORY, updated.map { (n, d) -> "$n=$d" }.toSet()).commit()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
