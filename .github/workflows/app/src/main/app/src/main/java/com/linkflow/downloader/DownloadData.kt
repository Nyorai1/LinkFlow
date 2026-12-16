package com.linkflow.downloader

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "downloads")
data class DownloadItem(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val url: String,
    val filename: String,
    val status: String = "QUEUED",
    val progress: Int = 0,
    val downloaded: Long = 0,
    val total: Long = -1,
    val savedUri: String? = null,
    val error: String? = null
)

@Dao
interface DownloadDao {

    @Query("SELECT * FROM downloads ORDER BY id DESC")
    fun observeAll(): Flow<List<DownloadItem>>

    @Insert
    suspend fun insert(item: DownloadItem): Long

    @Query("UPDATE downloads SET status=:status, error=:error WHERE id=:id")
    suspend fun setStatus(
        id: Long,
        status: String,
        error: String? = null
    )

    @Query("""
        UPDATE downloads
        SET progress=:progress,
        downloaded=:downloaded,
        total=:total
        WHERE id=:id
    """)
    suspend fun setProgress(
        id: Long,
        progress: Int,
        downloaded: Long,
        total: Long
    )

    @Query("""
        UPDATE downloads
        SET status='COMPLETED',
        progress=100,
        savedUri=:uri,
        error=NULL
        WHERE id=:id
    """)
    suspend fun complete(id: Long, uri: String)

    @Query("SELECT * FROM downloads WHERE id=:id")
    suspend fun get(id: Long): DownloadItem?

    @Query("DELETE FROM downloads WHERE id=:id")
    suspend fun delete(id: Long)
}

@Database(
    entities = [DownloadItem::class],
    version = 1,
    exportSchema = false
)
abstract class DownloadDb : RoomDatabase() {

    abstract fun dao(): DownloadDao

    companion object {
        @Volatile
        private var INSTANCE: DownloadDb? = null

        fun get(context: Context): DownloadDb {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    DownloadDb::class.java,
                    "linkflow.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}

