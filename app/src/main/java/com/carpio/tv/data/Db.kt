package com.carpio.tv.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity
data class Playlist(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: String, // "M3U" o "XTREAM"
    val url: String = "",
    val server: String = "",
    val username: String = "",
    val password: String = "",
    val streamFormat: String = "ts", // "ts" o "m3u8"
    val lastUpdated: Long = 0,
    val expDate: Long = 0 // segundos epoch, 0 = desconocida/ilimitada
)

@Entity(indices = [Index("playlistId", "groupName")])
data class Channel(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val groupName: String,
    val name: String,
    val logo: String?,
    val url: String,
    val idx: Int
)

/** Canal fijo: se guarda por nombre y carpeta; al abrirlo se busca el canal actual con ese nombre. */
@Entity
data class Pinned(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val name: String,
    val groupName: String,
    val pos: Int
)

data class Folder(val groupName: String, val count: Int)

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM Playlist ORDER BY name") fun all(): Flow<List<Playlist>>
    @Query("SELECT * FROM Playlist ORDER BY name") suspend fun allOnce(): List<Playlist>
    @Query("SELECT * FROM Playlist WHERE id=:id") suspend fun get(id: Long): Playlist?
    @Insert suspend fun insert(p: Playlist): Long
    @Update suspend fun update(p: Playlist)
    @Query("DELETE FROM Playlist WHERE id=:id") suspend fun delete(id: Long)
}

@Dao
interface ChannelDao {
    @Insert suspend fun insertAll(list: List<Channel>)
    @Query("DELETE FROM Channel WHERE playlistId=:pid") suspend fun clear(pid: Long)
    @Query("SELECT COUNT(*) FROM Channel WHERE playlistId=:pid") suspend fun count(pid: Long): Int
    @Query("SELECT groupName, COUNT(*) AS count FROM Channel WHERE playlistId=:pid GROUP BY groupName ORDER BY MIN(idx)")
    fun folders(pid: Long): Flow<List<Folder>>
    /** Canales con ese nombre: primero los de la carpeta indicada. */
    @Query("SELECT * FROM Channel WHERE playlistId=:pid AND name=:name ORDER BY (groupName = :g) DESC, idx")
    suspend fun byName(pid: Long, name: String, g: String): List<Channel>
    @Query("SELECT * FROM Channel WHERE playlistId=:pid AND groupName=:g ORDER BY idx")
    fun inFolder(pid: Long, g: String): Flow<List<Channel>>
    @Query("SELECT * FROM Channel WHERE playlistId=:pid AND name LIKE '%' || :q || '%' ORDER BY idx LIMIT 500")
    fun search(pid: Long, q: String): Flow<List<Channel>>
    @Query("SELECT * FROM Channel WHERE playlistId=:pid AND groupName=:g AND name LIKE '%' || :q || '%' ORDER BY idx LIMIT 500")
    fun searchIn(pid: Long, g: String, q: String): Flow<List<Channel>>
}

@Dao
interface PinnedDao {
    @Query("SELECT * FROM Pinned WHERE playlistId=:pid ORDER BY pos") fun all(pid: Long): Flow<List<Pinned>>
    @Query("SELECT COALESCE(MAX(pos), 0) + 1 FROM Pinned WHERE playlistId=:pid") suspend fun nextPos(pid: Long): Int
    @Insert suspend fun insert(p: Pinned)
    @Query("DELETE FROM Pinned WHERE playlistId=:pid AND name=:name") suspend fun remove(pid: Long, name: String)
    @Query("DELETE FROM Pinned WHERE playlistId=:pid") suspend fun clear(pid: Long)
}

@Database(entities = [Playlist::class, Channel::class, Pinned::class], version = 2, exportSchema = false)
abstract class AppDb : RoomDatabase() {
    abstract fun playlists(): PlaylistDao
    abstract fun channels(): ChannelDao
    abstract fun pinned(): PinnedDao
    companion object {
        @Volatile private var inst: AppDb? = null
        fun get(c: Context) = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(c, AppDb::class.java, "carpiotv.db").addMigrations(MIGRATION_1_2).build().also { inst = it }
        }
    }
}

/** v1 -> v2: añade la tabla de canales fijos sin tocar listas ni canales. */
val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `Pinned` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`playlistId` INTEGER NOT NULL, `name` TEXT NOT NULL, `groupName` TEXT NOT NULL, `pos` INTEGER NOT NULL)")
    }
}
