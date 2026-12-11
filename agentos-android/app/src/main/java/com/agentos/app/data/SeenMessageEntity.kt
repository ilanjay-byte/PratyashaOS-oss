package com.agentos.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * A purely local "AgentOS considers this message cleared" record, keyed by the real
 * content://sms row id. Exists because marking a message read in the real SMS provider
 * (ContentResolver.update ... READ=1) is restricted by Android to whichever app currently
 * holds the default-SMS-app role — AgentOS doesn't (see MarkMessagesReadExecutor), so this
 * table is what makes message_log_query(filter="unread")'s "Clear all" action actually work
 * from the user's point of view even when the real provider write is denied. Same purely-local,
 * grows-only-via-one-real-tool shape as [SpamNumberEntity].
 */
@Entity(tableName = "seen_message")
data class SeenMessageEntity(
    @PrimaryKey val smsId: Long,
    val clearedAt: Long,
)

@Dao
interface SeenMessageDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<SeenMessageEntity>)

    @Query("SELECT smsId FROM seen_message")
    suspend fun allIds(): List<Long>
}
