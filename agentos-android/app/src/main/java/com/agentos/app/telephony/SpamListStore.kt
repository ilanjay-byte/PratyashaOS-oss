package com.agentos.app.telephony

import android.content.Context
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.SpamNumberEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Thin wrapper over SpamNumberDao — same shape as PhotoStore. The read side
 *  (CallerIdLookupExecutor, AgentOsCallScreeningService) and write side (BlockNumberExecutor,
 *  IncomingCallListener's ringing-time check) both go through here rather than touching the DAO
 *  directly, which is what makes [normalize] apply everywhere consistently. */
object SpamListStore {
    suspend fun isBlocked(appContext: Context, number: String): Boolean =
        withContext(Dispatchers.IO) {
            AgentDatabase.get(appContext).spamNumberDao().find(normalize(number)) != null
        }

    suspend fun block(appContext: Context, number: String) {
        withContext(Dispatchers.IO) {
            AgentDatabase.get(appContext).spamNumberDao().insert(
                SpamNumberEntity(number = normalize(number), blockedAt = System.currentTimeMillis()),
            )
        }
    }

    // Debug-harness-only (see SpamNumberDao.delete's kdoc) — not a real product capability.
    suspend fun debugUnblock(appContext: Context, number: String) {
        withContext(Dispatchers.IO) {
            AgentDatabase.get(appContext).spamNumberDao().delete(normalize(number))
        }
    }
}

/**
 * `SpamNumberDao.find` is an exact string match, but the two real sources of a number here are
 * formatted differently: `block_number`'s "number" slot is whatever the user said/typed
 * ("+91 98765 43210", dashes, parens, ...), while `AgentOsCallScreeningService.onScreenCall`'s
 * `Call.Details.handle` comes back telecom-normalized ("+919876543210", no separators). Without
 * this, a number blocked one way would silently never match the other and the real block this
 * pairs with ([AgentOsCallScreeningService]) would just not fire — worse than the old
 * flag-only behavior, since a block that looks like it worked (CONFIRM gate fires, row inserted)
 * would then never actually reject anything. Strips everything but digits and a leading `+`.
 *
 * Known remaining gap, not fixed here: this doesn't reconcile a *missing* country code (e.g.
 * "9876543210" vs "+919876543210" for the same real number) — that needs real phone-number
 * parsing (libphonenumber territory), a bigger dependency call than this fix warrants on its
 * own. Users blocking a number in the same format their carrier delivers it in (the common
 * case) are unaffected.
 */
internal fun normalize(number: String): String {
    val trimmed = number.trim()
    val digits = trimmed.filter { it.isDigit() }
    return if (trimmed.startsWith("+")) "+$digits" else digits
}
