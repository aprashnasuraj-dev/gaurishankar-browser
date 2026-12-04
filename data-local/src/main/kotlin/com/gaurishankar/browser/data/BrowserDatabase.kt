package com.gaurishankar.browser.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import com.gaurishankar.browser.model.AutoplayPolicy
import com.gaurishankar.browser.model.EvidenceNote
import com.gaurishankar.browser.model.LoadMode
import com.gaurishankar.browser.model.PermissionDecision
import com.gaurishankar.browser.model.SitePolicy
import com.gaurishankar.browser.model.SnapshotPolicy
import com.gaurishankar.browser.model.TabKind
import com.gaurishankar.browser.model.TabState
import com.gaurishankar.browser.security.AuthenticatedEncryption
import com.gaurishankar.browser.security.EncryptedPayload
import com.gaurishankar.browser.security.KeyProvider
import org.json.JSONObject

@Entity(tableName = "tabs")
data class TabEntity(
    @PrimaryKey val id: String,
    val url: String,
    val title: String,
    val kind: String,
    val loading: Boolean,
    val progress: Int,
    val mode: String,
    val spaceId: String?,
    val lastAccessedEpochMs: Long,
    val sessionStateRef: String?,
    val position: Int,
)

@Entity(tableName = "site_policies")
data class SitePolicyEntity(
    @PrimaryKey val origin: String,
    val modeOverride: String?,
    val autoplayPolicy: String,
    val trackerException: Boolean,
    val snapshotPolicy: String,
    val permissionsJson: String,
)

@Entity(tableName = "evidence_notes")
data class EvidenceNoteEntity(
    @PrimaryKey val id: String,
    val accessedAtEpochMs: Long,
    val algorithm: String,
    val keyAlias: String,
    val nonce: ByteArray,
    val ciphertext: ByteArray,
)

@Dao
interface TabDao {
    @Query("SELECT * FROM tabs ORDER BY position ASC") fun list(): List<TabEntity>
    @Query("SELECT * FROM tabs WHERE id = :id LIMIT 1") fun get(id: String): TabEntity?
    @Upsert fun upsert(entity: TabEntity)
    @Upsert fun upsertAll(entities: List<TabEntity>)
    @Query("DELETE FROM tabs WHERE id = :id") fun deleteById(id: String): Int
    @Query("DELETE FROM tabs") fun deleteAll()
}

@Dao
interface SitePolicyDao {
    @Query("SELECT * FROM site_policies ORDER BY origin ASC") fun list(): List<SitePolicyEntity>
    @Query("SELECT * FROM site_policies WHERE origin = :origin LIMIT 1") fun get(origin: String): SitePolicyEntity?
    @Upsert fun upsert(entity: SitePolicyEntity)
    @Query("DELETE FROM site_policies WHERE origin = :origin") fun deleteByOrigin(origin: String): Int
}

@Dao
interface EvidenceNoteDao {
    @Query("SELECT * FROM evidence_notes ORDER BY accessedAtEpochMs DESC") fun list(): List<EvidenceNoteEntity>
    @Query("SELECT * FROM evidence_notes WHERE id = :id LIMIT 1") fun get(id: String): EvidenceNoteEntity?
    @Upsert fun upsert(entity: EvidenceNoteEntity)
    @Query("DELETE FROM evidence_notes WHERE id = :id") fun deleteById(id: String): Int
}

@Database(
    entities = [TabEntity::class, SitePolicyEntity::class, EvidenceNoteEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class GaurishankarDatabase : RoomDatabase() {
    abstract fun tabDao(): TabDao
    abstract fun sitePolicyDao(): SitePolicyDao
    abstract fun evidenceNoteDao(): EvidenceNoteDao

    companion object {
        fun open(context: Context, name: String = "gaurishankar-browser.db"): GaurishankarDatabase =
            Room.databaseBuilder(context.applicationContext, GaurishankarDatabase::class.java, name)
                .build()
    }
}

class RoomTabRepository(private val database: GaurishankarDatabase) {
    fun list(): List<TabState> = database.tabDao().list().map(TabEntity::toModel)
    fun get(id: String): TabState? = database.tabDao().get(id)?.toModel()

    /** Private tabs are process/session-only and are never persisted across restart. */
    fun put(tab: TabState, position: Int) {
        if (tab.kind == TabKind.PRIVATE) {
            database.tabDao().deleteById(tab.id)
            return
        }
        database.tabDao().upsert(tab.toEntity(position))
    }

    fun delete(id: String): Boolean = database.tabDao().deleteById(id) > 0

    fun replaceAll(tabs: List<TabState>) = database.runInTransaction {
        database.tabDao().deleteAll()
        database.tabDao().upsertAll(
            tabs.asSequence()
                .filter { it.kind != TabKind.PRIVATE }
                .mapIndexed { index, tab -> tab.toEntity(index) }
                .toList()
        )
    }
}

class RoomSitePolicyRepository(private val database: GaurishankarDatabase) {
    fun list(): List<SitePolicy> = database.sitePolicyDao().list().map(SitePolicyEntity::toModel)
    fun get(origin: String): SitePolicy? = database.sitePolicyDao().get(origin)?.toModel()
    fun put(policy: SitePolicy) = database.sitePolicyDao().upsert(policy.toEntity())
    fun delete(origin: String): Boolean = database.sitePolicyDao().deleteByOrigin(origin) > 0
}

/**
 * Evidence-note user content is authenticated-encrypted before it reaches Room.
 * The primary key and access timestamp remain queryable so callers can address and order records.
 */
class RoomEvidenceNoteRepository(
    private val database: GaurishankarDatabase,
    private val keyProvider: KeyProvider,
    private val encryption: AuthenticatedEncryption,
) {
    private val noteKeyAlias: String by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        keyProvider.getOrCreateKeyAlias(NOTE_KEY_PURPOSE)
    }

    fun list(): List<EvidenceNote> = database.evidenceNoteDao().list().map(::decrypt)
    fun get(id: String): EvidenceNote? = database.evidenceNoteDao().get(id)?.let(::decrypt)

    fun put(note: EvidenceNote) {
        val encoded = EvidenceNoteCodec.encode(note)
        val payload = encryption.encrypt(noteKeyAlias, encoded, noteAad(note.id))
        require(payload.keyAlias == noteKeyAlias) { "Evidence-note encryption used an unexpected key" }
        require(payload.nonce.size in 12..32) { "Invalid evidence-note nonce" }
        require(payload.ciphertext.size in MIN_CIPHERTEXT_BYTES..MAX_CIPHERTEXT_BYTES) {
            "Encrypted evidence note exceeds storage bounds"
        }
        database.evidenceNoteDao().upsert(
            EvidenceNoteEntity(
                id = note.id,
                accessedAtEpochMs = note.accessedAtEpochMs,
                algorithm = payload.algorithm,
                keyAlias = payload.keyAlias,
                nonce = payload.nonce.copyOf(),
                ciphertext = payload.ciphertext.copyOf(),
            )
        )
    }

    fun delete(id: String): Boolean = database.evidenceNoteDao().deleteById(id) > 0

    private fun decrypt(entity: EvidenceNoteEntity): EvidenceNote {
        require(entity.keyAlias == noteKeyAlias) { "Unexpected evidence-note key alias" }
        require(entity.algorithm.length in 1..MAX_ALGORITHM_CHARS) { "Invalid evidence-note algorithm metadata" }
        require(entity.nonce.size in 12..32) { "Invalid evidence-note nonce" }
        require(entity.ciphertext.size in MIN_CIPHERTEXT_BYTES..MAX_CIPHERTEXT_BYTES) {
            "Encrypted evidence note exceeds storage bounds"
        }
        val cleartext = encryption.decrypt(
            EncryptedPayload(
                algorithm = entity.algorithm,
                keyAlias = entity.keyAlias,
                nonce = entity.nonce.copyOf(),
                ciphertext = entity.ciphertext.copyOf(),
                associatedData = noteAad(entity.id),
            )
        )
        return EvidenceNoteCodec.decode(cleartext, entity.id)
    }

    private fun noteAad(id: String): ByteArray = "evidence-note-v1:$id".toByteArray(Charsets.UTF_8)

    companion object {
        private const val NOTE_KEY_PURPOSE = "evidence-notes-v1"
        private const val MIN_CIPHERTEXT_BYTES = 16
        private const val MAX_CIPHERTEXT_BYTES = 16 * 1024 * 1024 + 16
        private const val MAX_ALGORITHM_CHARS = 128
    }
}

private fun TabState.toEntity(position: Int) = TabEntity(
    id, url, title, kind.name, loading, progress, mode.name, spaceId,
    lastAccessedEpochMs, sessionStateRef, position,
)

private fun TabEntity.toModel() = TabState(
    id = id,
    url = url,
    title = title,
    kind = enumOr(TabKind.NORMAL, kind),
    loading = loading,
    progress = progress.coerceIn(0, 100),
    mode = enumOr(LoadMode.BALANCED, mode),
    spaceId = spaceId,
    lastAccessedEpochMs = lastAccessedEpochMs,
    sessionStateRef = sessionStateRef,
)

private fun SitePolicy.toEntity() = SitePolicyEntity(
    origin = origin,
    modeOverride = modeOverride?.name,
    autoplayPolicy = autoplayPolicy.name,
    trackerException = trackerException,
    snapshotPolicy = snapshotPolicy.name,
    permissionsJson = JSONObject().also { json ->
        permissionDecisions.forEach { (key, value) -> json.put(key, value.name) }
    }.toString(),
)

private fun SitePolicyEntity.toModel(): SitePolicy {
    val decisions = linkedMapOf<String, PermissionDecision>()
    runCatching { JSONObject(permissionsJson) }.getOrNull()?.let { json ->
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            decisions[key] = enumOr(PermissionDecision.ASK, json.optString(key))
        }
    }
    return SitePolicy(
        origin = origin,
        modeOverride = modeOverride?.let { enumOr(LoadMode.BALANCED, it) },
        autoplayPolicy = enumOr(AutoplayPolicy.BLOCK, autoplayPolicy),
        trackerException = trackerException,
        snapshotPolicy = enumOr(SnapshotPolicy.ALLOW, snapshotPolicy),
        permissionDecisions = decisions,
    )
}

private inline fun <reified T : Enum<T>> enumOr(fallback: T, value: String): T =
    runCatching { enumValueOf<T>(value) }.getOrDefault(fallback)
