package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "vms")
data class VmEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val profileId: String,
    val archName: String,
    val machineType: String,
    val cpuModel: String,
    val ramMb: Int,
    val cpuCores: Int,
    val diskSizeGb: Int,
    val diskPath: String,
    val diskCreated: Boolean = false,
    val diskInterface: String,
    val networkDevice: String,
    val videoDevice: String,
    val audioDevice: String,
    val firmware: String,
    val tpmEnabled: Boolean = false,
    val isoUri: String? = null,
    val isoDisplayName: String? = null,
    val isoSizeBytes: Long = 0L,
    val isoSha256: String? = null,
    val isoStatus: String = "UNCHECKED",
    val floppyUri: String? = null,
    val floppyDisplayName: String? = null,
    val bootMode: String = "INSTALLER",
    val vncPort: Int = 5900,
    val state: String = "STOPPED", // STOPPED, STARTING, RUNNING, ERROR
    val lastError: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val lastBootAt: Long? = null
)

@Entity(tableName = "snapshots")
data class SnapshotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vmId: Long,
    val name: String,
    val description: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "logs")
data class LogEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vmId: Long? = null,
    val level: String, // INFO, WARN, ERROR, QEMU
    val tag: String,
    val message: String,
    val timestamp: Long = System.currentTimeMillis()
)

@Dao
interface VmDao {
    @Query("SELECT * FROM vms ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<VmEntity>>

    @Query("SELECT * FROM vms WHERE id = :id")
    fun observeById(id: Long): Flow<VmEntity?>

    @Query("SELECT * FROM vms WHERE id = :id")
    suspend fun getById(id: Long): VmEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(vm: VmEntity): Long

    @Update
    suspend fun update(vm: VmEntity)

    @Query("DELETE FROM vms WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE vms SET state = :state, lastError = :error WHERE id = :id")
    suspend fun updateState(id: Long, state: String, error: String?)
}

@Dao
interface SnapshotDao {
    @Query("SELECT * FROM snapshots WHERE vmId = :vmId ORDER BY createdAt DESC")
    fun observeForVm(vmId: Long): Flow<List<SnapshotEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(snapshot: SnapshotEntity): Long

    @Query("DELETE FROM snapshots WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM snapshots WHERE vmId = :vmId")
    suspend fun deleteForVm(vmId: Long)
}

@Dao
interface LogDao {
    @Query("SELECT * FROM logs ORDER BY timestamp DESC LIMIT 500")
    fun observeRecent(): Flow<List<LogEntryEntity>>

    @Query("SELECT * FROM logs WHERE vmId = :vmId ORDER BY timestamp DESC LIMIT 300")
    fun observeForVm(vmId: Long): Flow<List<LogEntryEntity>>

    @Query("SELECT * FROM logs ORDER BY timestamp ASC")
    suspend fun getAllChronological(): List<LogEntryEntity>

    @Insert
    suspend fun insert(entry: LogEntryEntity)

    @Query("DELETE FROM logs")
    suspend fun clearAll()
}

@Database(
    entities = [VmEntity::class, SnapshotEntity::class, LogEntryEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AioOsDatabase : RoomDatabase() {
    abstract fun vmDao(): VmDao
    abstract fun snapshotDao(): SnapshotDao
    abstract fun logDao(): LogDao

    companion object {
        @Volatile
        private var INSTANCE: AioOsDatabase? = null

        fun getInstance(context: Context): AioOsDatabase {
            return INSTANCE ?: synchronized(this) {
                Room.databaseBuilder(
                    context.applicationContext,
                    AioOsDatabase::class.java,
                    "aio_os.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
