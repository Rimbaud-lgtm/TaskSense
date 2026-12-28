package ai.tasksense.app.reminder

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName="reminder_plans",indices=[Index("entityId")])
data class StoredReminder(@PrimaryKey val id:String,val entityId:String,val status:String,
    val fireAt:Long,val occurrenceKey:String,val cipherPayload:ByteArray)
@Entity(tableName="reminder_settings")
data class StoredReminderSetting(@PrimaryKey val id:String,val cipherPayload:ByteArray)
@Entity(tableName="reminder_receipts")
data class StoredReminderReceipt(@PrimaryKey val id:String,val claimedAt:Long)
@Dao interface ReminderDao {
    @Query("SELECT * FROM reminder_plans ORDER BY fireAt")fun observe():Flow<List<StoredReminder>>
    @Query("SELECT * FROM reminder_plans")suspend fun all():List<StoredReminder>
    @Query("SELECT * FROM reminder_plans WHERE id=:id")suspend fun find(id:String):StoredReminder?
    @Upsert suspend fun save(row:StoredReminder)
    @Query("SELECT * FROM reminder_settings WHERE id=:id")suspend fun setting(id:String):StoredReminderSetting?
    @Query("SELECT * FROM reminder_settings")fun observeSettings():Flow<List<StoredReminderSetting>>
    @Upsert suspend fun saveSetting(row:StoredReminderSetting)
    @Query("DELETE FROM reminder_settings WHERE id=:id")suspend fun removeSetting(id:String)
    @Query("SELECT * FROM reminder_receipts WHERE id=:id")suspend fun receipt(id:String):StoredReminderReceipt?
    @Insert(onConflict=OnConflictStrategy.IGNORE)suspend fun claim(row:StoredReminderReceipt):Long
    @Query("DELETE FROM reminder_receipts WHERE id=:id")suspend fun release(id:String)
    @Query("SELECT MAX(claimedAt) FROM reminder_receipts")suspend fun lastClaimedAt():Long?
    @Query("DELETE FROM reminder_plans")suspend fun clearPlans()
    @Query("DELETE FROM reminder_settings")suspend fun clearSettings()
    @Query("DELETE FROM reminder_receipts")suspend fun clearReceipts()
}
