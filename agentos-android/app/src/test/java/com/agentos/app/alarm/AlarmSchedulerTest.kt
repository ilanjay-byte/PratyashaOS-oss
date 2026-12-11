package com.agentos.app.alarm

import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure Calendar math, no Android framework call — see AlarmScheduler's own kdoc on
 *  [AlarmScheduler.nextTriggerMillis] for why it's exposed for exactly this. Every other real
 *  method on AlarmScheduler/AlarmRingingService/AlarmRingingActivity needs a real
 *  AlarmManager/PendingIntent/SharedPreferences/Service/Activity — no Robolectric in this
 *  project (see build.gradle), so those are verified on real F34 hardware instead, same
 *  precedent JamendoPlaybackService's own Android-API-heavy code already sets. */
class AlarmSchedulerTest {

    @Test
    fun `a future time today resolves to today`() {
        val now = Calendar.getInstance()
        val target = Calendar.getInstance().apply { add(Calendar.MINUTE, 30) }

        val triggerMillis = AlarmScheduler.nextTriggerMillis(target.get(Calendar.HOUR_OF_DAY), target.get(Calendar.MINUTE))

        val resolved = Calendar.getInstance().apply { timeInMillis = triggerMillis }
        assertEquals(now.get(Calendar.DAY_OF_YEAR), resolved.get(Calendar.DAY_OF_YEAR))
        assertTrue(triggerMillis > System.currentTimeMillis())
    }

    @Test
    fun `a time already passed today rolls forward to tomorrow`() {
        val now = Calendar.getInstance()
        val past = Calendar.getInstance().apply { add(Calendar.MINUTE, -5) }

        val triggerMillis = AlarmScheduler.nextTriggerMillis(past.get(Calendar.HOUR_OF_DAY), past.get(Calendar.MINUTE))

        val resolved = Calendar.getInstance().apply { timeInMillis = triggerMillis }
        assertEquals(now.get(Calendar.DAY_OF_YEAR) + 1, resolved.get(Calendar.DAY_OF_YEAR))
        assertTrue(triggerMillis > System.currentTimeMillis())
    }

    @Test
    fun `seconds and milliseconds are always zeroed, not carried from the current moment`() {
        val triggerMillis = AlarmScheduler.nextTriggerMillis(6, 15)
        val resolved = Calendar.getInstance().apply { timeInMillis = triggerMillis }
        assertEquals(6, resolved.get(Calendar.HOUR_OF_DAY))
        assertEquals(15, resolved.get(Calendar.MINUTE))
        assertEquals(0, resolved.get(Calendar.SECOND))
        assertEquals(0, resolved.get(Calendar.MILLISECOND))
    }
}
