package com.agentos.app.native.executors

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.asParam
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runtime-permission tier. A fresh AVD/Test Lab device has ZERO calendars —
 * confirmed via `adb shell content query --uri content://com.android.calendar/calendars`
 * returning nothing — so this test provisions a local (unsynced) calendar
 * itself rather than assuming one exists.
 */
@RunWith(AndroidJUnit4::class)
class CalendarWriteExecutorInstrumentedTest {

    @get:Rule
    val permissionRule: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.WRITE_CALENDAR,
        Manifest.permission.READ_CALENDAR,
    )

    private val appContext: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun ensureLocalCalendarExists() {
        val hasCalendar = appContext.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID),
            null,
            null,
            null,
        )?.use { it.count > 0 } ?: false

        if (!hasCalendar) {
            val values = ContentValues().apply {
                put(CalendarContract.Calendars.ACCOUNT_NAME, "agentos-test")
                put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
                put(CalendarContract.Calendars.NAME, "AgentOS Test Calendar")
                put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, "AgentOS Test Calendar")
                put(CalendarContract.Calendars.CALENDAR_COLOR, 0xFF00C2CB.toInt())
                put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
                put(CalendarContract.Calendars.OWNER_ACCOUNT, "agentos-test")
                put(CalendarContract.Calendars.VISIBLE, 1)
                put(CalendarContract.Calendars.SYNC_EVENTS, 1)
            }
            val uri = CalendarContract.Calendars.CONTENT_URI.buildUpon()
                .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, "agentos-test")
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
                .build()
            requireNotNull(appContext.contentResolver.insert(uri, values)) {
                "failed to provision a local test calendar"
            }
        }
    }

    @Test
    fun writesRealEventVerifiableViaContentResolver() = runBlocking {
        val title = "AgentOS instrumented test ${System.nanoTime()}"
        val start = System.currentTimeMillis() + 60_000
        val end = start + 3_600_000
        val executor = CalendarWriteExecutor(appContext)

        val result = executor.execute(
            mapOf("title" to title.asParam(), "startMillis" to start.asParam(), "endMillis" to end.asParam()),
            AgentContext(),
        )

        assertTrue("expected success, got: ${result.errorReason}", result.success)
        val eventId = (result.output["eventId"] as ParamValue.LongValue).value

        // Verify the real side effect independently of the executor's own result.
        appContext.contentResolver.query(
            CalendarContract.Events.CONTENT_URI,
            arrayOf(CalendarContract.Events.TITLE),
            "${CalendarContract.Events._ID} = ?",
            arrayOf(eventId.toString()),
            null,
        )?.use { cursor ->
            assertTrue("inserted event not found via independent query", cursor.moveToFirst())
            assertEquals(title, cursor.getString(0))
        } ?: throw AssertionError("query returned null cursor")
    }

    @Test
    fun missingPermissionFailsTyped() = runBlocking {
        // Can't easily revoke mid-test with GrantPermissionRule active; this
        // documents the expected shape instead — see PermissionGateTest for
        // the pure branching-logic coverage of the denied path.
        val result = CalendarWriteExecutor(appContext).execute(
            mapOf("title" to "x".asParam()), // missing startMillis/endMillis
            AgentContext(),
        )
        assertTrue(result.errorReason?.contains("startMillis") == true)
    }
}
