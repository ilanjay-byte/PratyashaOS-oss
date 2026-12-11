package com.agentos.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1 — one real, active medication reminder course,
 * created by SetMedicationScheduleExecutor on a SUGGEST card approval and removed either by
 * DeleteMedicationScheduleExecutor (the plan's required explicit on-device delete control) or by
 * [com.agentos.app.proactive.MedicationScheduleSweep] once [expiresAtMillis] passes. This is
 * genuinely health-adjacent data (a real drug/dose/duration record), which is exactly why an
 * explicit delete exists at all — unlike e.g. ParkingSpotStore, this isn't meant to persist
 * indefinitely once the course is over.
 *
 * [alarmRequestCodes] is a plain comma-joined list of [com.agentos.app.alarm.ScheduledAlarm.requestCode]
 * values (one per computed dose time), not a Room-relation table — same "simple enough that a
 * real schema/TypeConverter would be pure overhead" reasoning [com.agentos.app.alarm.AlarmStore]
 * documents for its own flat-string persistence. Both delete paths need every one of these to
 * cancel the real `AlarmManager` registrations before removing the row, or a dose reminder would
 * keep ringing after the record it belongs to is gone.
 */
@Entity(tableName = "medication_schedule")
data class MedicationScheduleEntity(
    @PrimaryKey val id: String,
    val name: String,
    val dose: String,
    val timesPerDay: Int,
    val durationDays: Int,
    val startedAtMillis: Long,
    val expiresAtMillis: Long,
    val alarmRequestCodes: String,
    val createdAt: Long,
) {
    fun requestCodes(): List<Int> = alarmRequestCodes.split(",").mapNotNull { it.trim().toIntOrNull() }

    companion object {
        fun encodeRequestCodes(codes: List<Int>): String = codes.joinToString(",")
    }
}

@Dao
interface MedicationScheduleDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: MedicationScheduleEntity)

    @Query("SELECT * FROM medication_schedule WHERE id = :id")
    suspend fun get(id: String): MedicationScheduleEntity?

    @Query("SELECT * FROM medication_schedule ORDER BY createdAt DESC")
    suspend fun all(): List<MedicationScheduleEntity>

    @Query("SELECT * FROM medication_schedule WHERE expiresAtMillis <= :now")
    suspend fun allExpired(now: Long): List<MedicationScheduleEntity>

    @Query("DELETE FROM medication_schedule WHERE id = :id")
    suspend fun delete(id: String)
}
