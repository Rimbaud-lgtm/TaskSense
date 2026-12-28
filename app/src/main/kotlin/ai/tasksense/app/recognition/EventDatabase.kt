package ai.tasksense.app.recognition

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import ai.tasksense.app.reminder.*

@Entity(tableName="source_observations")
data class StoredObservation(@PrimaryKey val id:String,val sourcePackage:String,val sourceKind:String,
    val originalAt:Long,val receivedAt:Long,val timezone:String,val revision:Int,val fieldShape:String)
@Entity(tableName="recognition_candidates",foreignKeys=[
    ForeignKey(entity=StoredObservation::class,parentColumns=["id"],childColumns=["observationId"],onDelete=ForeignKey.CASCADE)
],indices=[Index("observationId"),Index("sourceKind"),Index("createdAt")])
data class StoredCandidate(@PrimaryKey val id:String,val observationId:String,val sourceKind:String,
    val classification:String,val reviewState:String,val createdAt:Long,val cipherPayload:ByteArray,
    @ColumnInfo(defaultValue="0")val revision:Int=0)
@Entity(tableName="canonical_entities",indices=[Index(value=["candidateId"],unique=true)])
data class StoredCanonicalEntity(@PrimaryKey val id:String,val candidateId:String,val type:String,
    val createdAt:Long,val cipherPayload:ByteArray,
    @ColumnInfo(defaultValue="'ACTIVE'")val state:String="ACTIVE",
    @ColumnInfo(defaultValue="0")val revision:Int=0,
    val fusionPayload:ByteArray?=null,val mergedInto:String?=null)
@Entity(tableName="review_history",foreignKeys=[
    ForeignKey(entity=StoredCandidate::class,parentColumns=["id"],childColumns=["candidateId"],onDelete=ForeignKey.CASCADE)
],indices=[Index("candidateId")])
data class StoredReview(@PrimaryKey val id:String,val candidateId:String,val action:String,
    val createdAt:Long,val cipherPayload:ByteArray)
@Entity(tableName="entity_links",foreignKeys=[
    ForeignKey(entity=StoredCanonicalEntity::class,parentColumns=["id"],childColumns=["entityId"]),
    ForeignKey(entity=StoredCandidate::class,parentColumns=["id"],childColumns=["candidateId"])
],indices=[Index("entityId"),Index("candidateId"),Index(value=["entityId","candidateId","candidateVersion"],unique=true)])
data class StoredEntityLink(@PrimaryKey val id:String,val entityId:String,val candidateId:String,
    val candidateVersion:Int,val relation:String,val reviewState:String,val active:Boolean,
    val createdAt:Long,val cipherPayload:ByteArray)
@Entity(tableName="entity_history",foreignKeys=[
    ForeignKey(entity=StoredCanonicalEntity::class,parentColumns=["id"],childColumns=["entityId"])
],indices=[Index("entityId"),Index("operationId")])
data class StoredEntityHistory(@PrimaryKey val id:String,val operationId:String,val entityId:String,
    val action:String,val revisionBefore:Int,val revisionAfter:Int,val createdAt:Long,
    val rolledBack:Boolean,val cipherPayload:ByteArray)
@Entity(tableName="entity_relations",foreignKeys=[
    ForeignKey(entity=StoredCanonicalEntity::class,parentColumns=["id"],childColumns=["orderId"]),
    ForeignKey(entity=StoredCanonicalEntity::class,parentColumns=["id"],childColumns=["parcelId"])
],indices=[Index("orderId"),Index("parcelId"),Index(value=["orderId","parcelId"],unique=true)])
data class StoredEntityRelation(@PrimaryKey val id:String,val orderId:String,val parcelId:String,
    val active:Boolean,val basis:String,val cipherPayload:ByteArray)
data class CandidateCount(val classification:String,val reviewState:String,val count:Int)
@Dao
interface EventDao {
    @Query("SELECT c.id FROM recognition_candidates c JOIN source_observations o ON o.id=c.observationId WHERE c.sourceKind=:kind AND o.sourcePackage=:source")
    suspend fun candidateIdsForSource(kind:String,source:String):List<String>
    @Query("SELECT c.classification,c.reviewState,COUNT(*) AS count FROM recognition_candidates c JOIN source_observations o ON o.id=c.observationId WHERE c.sourceKind='SYSTEM_NOTIFICATION' AND o.sourcePackage=:source GROUP BY c.classification,c.reviewState")
    suspend fun diagnosticCandidateCounts(source:String):List<CandidateCount>
    @Query("SELECT * FROM recognition_candidates ORDER BY createdAt DESC")fun observeCandidates():Flow<List<StoredCandidate>>
    @Query("SELECT * FROM canonical_entities ORDER BY createdAt DESC")fun observeEntities():Flow<List<StoredCanonicalEntity>>
    @Query("SELECT * FROM entity_links ORDER BY createdAt")fun observeLinks():Flow<List<StoredEntityLink>>
    @Query("SELECT * FROM entity_relations")fun observeRelations():Flow<List<StoredEntityRelation>>
    @Query("SELECT * FROM recognition_candidates WHERE id=:id")suspend fun candidate(id:String):StoredCandidate?
    @Query("SELECT * FROM review_history WHERE candidateId=:id ORDER BY createdAt")suspend fun history(id:String):List<StoredReview>
    @Query("SELECT COUNT(*) FROM canonical_entities WHERE state IN ('ACTIVE','CANCELLED','CONFLICT')")suspend fun canonicalCount():Int
    @Query("SELECT * FROM canonical_entities WHERE candidateId=:id")suspend fun canonicalFor(id:String):StoredCanonicalEntity?
    @Query("SELECT * FROM canonical_entities WHERE id=:id")suspend fun canonical(id:String):StoredCanonicalEntity?
    @Query("SELECT * FROM canonical_entities")suspend fun allCanonical():List<StoredCanonicalEntity>
    @Query("SELECT * FROM entity_links ORDER BY createdAt, rowid")suspend fun allLinks():List<StoredEntityLink>
    @Query("SELECT * FROM entity_links WHERE candidateId=:id")suspend fun candidateLinks(id:String):List<StoredEntityLink>
    @Query("SELECT * FROM entity_links WHERE id=:id")suspend fun link(id:String):StoredEntityLink?
    @Query("SELECT * FROM entity_history WHERE entityId=:id ORDER BY createdAt DESC, rowid DESC")suspend fun entityHistory(id:String):List<StoredEntityHistory>
    @Query("SELECT * FROM entity_history WHERE operationId=:id")suspend fun operationHistory(id:String):List<StoredEntityHistory>
    @Query("SELECT * FROM entity_relations")suspend fun allRelations():List<StoredEntityRelation>
    @Upsert suspend fun saveObservation(row:StoredObservation)
    @Upsert suspend fun saveCandidate(row:StoredCandidate)
    @Upsert suspend fun saveCanonical(row:StoredCanonicalEntity)
    @Upsert suspend fun saveLink(row:StoredEntityLink)
    @Upsert suspend fun saveRelation(row:StoredEntityRelation)
    @Insert suspend fun appendHistory(row:StoredReview)
    @Insert suspend fun appendEntityHistory(row:StoredEntityHistory)
    @Query("UPDATE entity_history SET rolledBack=1 WHERE operationId=:id")suspend fun markRolledBack(id:String)
    @Query("DELETE FROM canonical_entities WHERE candidateId=:id")suspend fun removeCanonical(id:String)
    @Query("DELETE FROM recognition_candidates WHERE id=:id")suspend fun removeCandidate(id:String)
    @Query("DELETE FROM source_observations WHERE id=:id")suspend fun removeObservation(id:String)
    @Query("DELETE FROM recognition_candidates WHERE reviewState != 'CONFIRMED' AND createdAt < :cutoff AND id NOT IN (SELECT candidateId FROM entity_links)")
    suspend fun expireUnconfirmed(cutoff:Long)
    @Query("DELETE FROM recognition_candidates WHERE sourceKind='SYSTEM_NOTIFICATION' AND reviewState='PENDING' AND id NOT IN (SELECT candidateId FROM entity_links)")
    suspend fun removeRealPending()
    @Query("DELETE FROM entity_links WHERE candidateId IN (SELECT id FROM recognition_candidates WHERE sourceKind='SYSTEM_NOTIFICATION' AND reviewState='PENDING') AND candidateId NOT IN (SELECT candidateId FROM entity_links WHERE active=1 OR reviewState IN ('USER_APPROVED','AUTO_APPROVED','DETACHED'))")
    suspend fun removeUnreviewedRealLinks()
    @Query("DELETE FROM entity_relations")suspend fun clearRelations()
    @Query("DELETE FROM entity_history")suspend fun clearEntityHistory()
    @Query("DELETE FROM entity_links")suspend fun clearLinks()
    @Query("DELETE FROM canonical_entities")suspend fun clearCanonical()
    @Query("DELETE FROM review_history")suspend fun clearHistory()
    @Query("DELETE FROM recognition_candidates")suspend fun clearCandidates()
    @Query("DELETE FROM source_observations")suspend fun clearObservations()
    @Query("DELETE FROM source_observations WHERE id NOT IN (SELECT observationId FROM recognition_candidates)")suspend fun removeOrphanObservations()
}
@Database(entities=[StoredObservation::class,StoredCandidate::class,StoredCanonicalEntity::class,StoredReview::class,
    StoredEntityLink::class,StoredEntityHistory::class,StoredEntityRelation::class,
    StoredReminder::class,StoredReminderSetting::class,StoredReminderReceipt::class],version=3,exportSchema=true)
abstract class EventDatabase:RoomDatabase(){abstract fun events():EventDao;abstract fun reminders():ReminderDao}

object EventMigrations {
    val FROM_2_TO_3=object:Migration(2,3){
        override fun migrate(db:SupportSQLiteDatabase){
            db.execSQL("CREATE TABLE IF NOT EXISTS reminder_plans (id TEXT NOT NULL PRIMARY KEY, entityId TEXT NOT NULL, status TEXT NOT NULL, fireAt INTEGER NOT NULL, occurrenceKey TEXT NOT NULL, cipherPayload BLOB NOT NULL)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_reminder_plans_entityId ON reminder_plans(entityId)")
            db.execSQL("CREATE TABLE IF NOT EXISTS reminder_settings (id TEXT NOT NULL PRIMARY KEY, cipherPayload BLOB NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS reminder_receipts (id TEXT NOT NULL PRIMARY KEY, claimedAt INTEGER NOT NULL)")
        }
    }
    val FROM_1_TO_2=object:Migration(1,2){
        override fun migrate(db:SupportSQLiteDatabase){
            db.execSQL("ALTER TABLE recognition_candidates ADD COLUMN revision INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE canonical_entities ADD COLUMN state TEXT NOT NULL DEFAULT 'ACTIVE'")
            db.execSQL("ALTER TABLE canonical_entities ADD COLUMN revision INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE canonical_entities ADD COLUMN fusionPayload BLOB")
            db.execSQL("ALTER TABLE canonical_entities ADD COLUMN mergedInto TEXT")
            db.execSQL("CREATE TABLE IF NOT EXISTS entity_links (id TEXT NOT NULL PRIMARY KEY, entityId TEXT NOT NULL, candidateId TEXT NOT NULL, candidateVersion INTEGER NOT NULL, relation TEXT NOT NULL, reviewState TEXT NOT NULL, active INTEGER NOT NULL, createdAt INTEGER NOT NULL, cipherPayload BLOB NOT NULL, FOREIGN KEY(entityId) REFERENCES canonical_entities(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(candidateId) REFERENCES recognition_candidates(id) ON UPDATE NO ACTION ON DELETE NO ACTION)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_entity_links_entityId ON entity_links(entityId)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_entity_links_candidateId ON entity_links(candidateId)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_entity_links_entityId_candidateId_candidateVersion ON entity_links(entityId,candidateId,candidateVersion)")
            db.execSQL("CREATE TABLE IF NOT EXISTS entity_history (id TEXT NOT NULL PRIMARY KEY, operationId TEXT NOT NULL, entityId TEXT NOT NULL, action TEXT NOT NULL, revisionBefore INTEGER NOT NULL, revisionAfter INTEGER NOT NULL, createdAt INTEGER NOT NULL, rolledBack INTEGER NOT NULL, cipherPayload BLOB NOT NULL, FOREIGN KEY(entityId) REFERENCES canonical_entities(id) ON UPDATE NO ACTION ON DELETE NO ACTION)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_entity_history_entityId ON entity_history(entityId)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_entity_history_operationId ON entity_history(operationId)")
            db.execSQL("CREATE TABLE IF NOT EXISTS entity_relations (id TEXT NOT NULL PRIMARY KEY, orderId TEXT NOT NULL, parcelId TEXT NOT NULL, active INTEGER NOT NULL, basis TEXT NOT NULL, cipherPayload BLOB NOT NULL, FOREIGN KEY(orderId) REFERENCES canonical_entities(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(parcelId) REFERENCES canonical_entities(id) ON UPDATE NO ACTION ON DELETE NO ACTION)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_entity_relations_orderId ON entity_relations(orderId)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_entity_relations_parcelId ON entity_relations(parcelId)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_entity_relations_orderId_parcelId ON entity_relations(orderId,parcelId)")
        }
    }
}
