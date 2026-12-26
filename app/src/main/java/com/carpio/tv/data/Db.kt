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

/** Película o serie del catálogo. kind = "movie" | "series" | "episode" (episodios de listas M3U). */
@Entity(indices = [Index("playlistId", "kind", "category")])
data class Vod(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val kind: String,
    val category: String,
    val name: String,
    val poster: String?,
    val url: String,          // pelis/episodios: enlace; series Xtream: series_id
    val rating: String = "",
    val year: String = "",
    val series: String = "",  // episodios M3U: nombre de la serie
    val season: Int = 0,
    val episode: Int = 0,
    val idx: Int,
    @androidx.room.ColumnInfo(defaultValue = "0") val added: Long = 0   // segundos; 0 = desconocido
)

/** Peli o serie favorita (como los canales fijos, pero del catálogo). */
@Entity(primaryKeys = ["playlistId", "url"])
data class Fav(
    val playlistId: Long,
    val kind: String,        // "movie" o "series"
    val name: String,
    val poster: String?,
    val url: String,         // peli: enlace; serie Xtream: series_id; serie M3U: nombre
    val series: String = "",
    val year: String = "",
    val category: String = "",
    val added: Long = 0
)

@Dao
interface FavDao {
    @Query("SELECT * FROM Fav WHERE playlistId=:pid AND kind=:kind ORDER BY added DESC") fun all(pid: Long, kind: String): Flow<List<Fav>>
    @Query("SELECT * FROM Fav WHERE playlistId=:pid") suspend fun allOnce(pid: Long): List<Fav>
    @Upsert suspend fun put(f: Fav)
    @Query("DELETE FROM Fav WHERE playlistId=:pid AND url=:url") suspend fun remove(pid: Long, url: String)
    @Query("DELETE FROM Fav WHERE playlistId=:pid") suspend fun clear(pid: Long)
}

/** Película o episodio descargado al móvil para verlo sin conexión. */
@Entity
data class Download(
    @PrimaryKey val url: String,   // enlace original (clave del progreso)
    val title: String,
    val poster: String?,
    val seriesKey: String,
    val dmId: Long,
    val path: String,
    val size: Long,
    val created: Long
)

@Dao
interface DownloadDao {
    @Query("SELECT * FROM Download ORDER BY created DESC") fun all(): Flow<List<Download>>
    @Query("SELECT * FROM Download WHERE url=:url") suspend fun get(url: String): Download?
    @Upsert suspend fun put(d: Download)
    @Query("DELETE FROM Download WHERE url=:url") suspend fun remove(url: String)
}

/** Posición guardada y "visto" por enlace de vídeo. */
@Entity
data class Progress(
    @PrimaryKey val url: String,
    val positionMs: Long,
    val durationMs: Long,
    val watched: Boolean,
    val updated: Long,
    val title: String = "",
    val poster: String? = null,
    val seriesKey: String = ""   // si es episodio: identificador de su serie
)

/** Posición especial de "Continuar viendo": capítulo sin empezar que toca ver después del último acabado. */
const val NEXT_UP = 1L

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM Playlist ORDER BY name") fun all(): Flow<List<Playlist>>
    @Query("SELECT * FROM Playlist ORDER BY name") suspend fun allOnce(): List<Playlist>
    @Query("SELECT * FROM Playlist WHERE id=:id") suspend fun get(id: Long): Playlist?
    @Insert suspend fun insert(p: Playlist): Long
    @Update suspend fun update(p: Playlist)
    // Solo la columna que cambia: así no se pisa una edición hecha mientras tanto
    @Query("UPDATE Playlist SET lastUpdated=:t WHERE id=:id") suspend fun setUpdated(id: Long, t: Long)
    @Query("UPDATE Playlist SET expDate=:e WHERE id=:id") suspend fun setExpiry(id: Long, e: Long)
    @Query("DELETE FROM Playlist WHERE id=:id") suspend fun delete(id: Long)
}

@Dao
interface ChannelDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(list: List<Channel>)
    @Query("SELECT id, idx FROM Channel WHERE playlistId=:pid") suspend fun places(pid: Long): List<Place>
    @Query("SELECT * FROM Channel WHERE id IN (:ids)") suspend fun byIds(ids: List<Long>): List<Channel>
    @Query("DELETE FROM Channel WHERE id IN (:ids)") suspend fun deleteIds(ids: List<Long>)
    @Query("DELETE FROM Channel WHERE playlistId=:pid") suspend fun clear(pid: Long)
    @Query("SELECT COUNT(*) FROM Channel WHERE playlistId=:pid") suspend fun count(pid: Long): Int
    @Query("SELECT groupName, COUNT(*) AS count FROM Channel WHERE playlistId=:pid GROUP BY groupName ORDER BY MIN(idx)")
    fun folders(pid: Long): Flow<List<Folder>>
    /** Canales con ese nombre: primero los de la carpeta indicada. */
    @Query("SELECT * FROM Channel WHERE playlistId=:pid AND name=:name ORDER BY (groupName = :g) DESC, idx")
    suspend fun byName(pid: Long, name: String, g: String): List<Channel>
    @Query("SELECT * FROM Channel WHERE playlistId=:pid AND groupName=:g ORDER BY idx")
    fun inFolder(pid: Long, g: String): Flow<List<Channel>>
    @Query("SELECT * FROM Channel WHERE playlistId=:pid AND name GLOB :q ORDER BY idx LIMIT 500")
    fun search(pid: Long, q: String): Flow<List<Channel>>
    @Query("SELECT * FROM Channel WHERE playlistId=:pid AND groupName=:g AND name GLOB :q ORDER BY idx LIMIT 500")
    fun searchIn(pid: Long, g: String, q: String): Flow<List<Channel>>
}

@Dao
interface VodDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(list: List<Vod>)
    @Query("SELECT id, idx FROM Vod WHERE playlistId=:pid AND kind IN (:kinds)") suspend fun places(pid: Long, kinds: List<String>): List<Place>
    @Query("SELECT * FROM Vod WHERE id IN (:ids)") suspend fun byIds(ids: List<Long>): List<Vod>
    @Query("DELETE FROM Vod WHERE id IN (:ids)") suspend fun deleteIds(ids: List<Long>)
    @Query("DELETE FROM Vod WHERE playlistId=:pid AND kind IN (:kinds)") suspend fun clear(pid: Long, kinds: List<String>)
    @Query("SELECT * FROM Vod WHERE playlistId=:pid AND kind=:kind AND url=:url LIMIT 1") suspend fun byUrl(pid: Long, kind: String, url: String): Vod?
    @Query("SELECT COUNT(*) FROM Vod WHERE playlistId=:pid AND kind=:kind") suspend fun count(pid: Long, kind: String): Int
    @Query("SELECT category AS groupName, COUNT(*) AS count FROM Vod WHERE playlistId=:pid AND kind=:kind GROUP BY category ORDER BY MIN(idx)")
    fun categories(pid: Long, kind: String): Flow<List<Folder>>
    @Query("SELECT * FROM Vod WHERE playlistId=:pid AND kind=:kind AND category=:c ORDER BY idx")
    fun inCategory(pid: Long, kind: String, c: String): Flow<List<Vod>>
    @Query("SELECT * FROM Vod WHERE playlistId=:pid AND kind=:kind AND name GLOB :q ORDER BY idx LIMIT 300")
    fun search(pid: Long, kind: String, q: String): Flow<List<Vod>>
    @Query("SELECT * FROM Vod WHERE playlistId=:pid AND kind='episode' AND series=:series ORDER BY season, episode, idx")
    suspend fun episodes(pid: Long, series: String): List<Vod>
    /** Series de listas M3U: una fila por serie (a partir de sus episodios). */
    @Query("SELECT MIN(id) AS id, playlistId, 'series' AS kind, category, series AS name, MIN(poster) AS poster, series AS url, '' AS rating, '' AS year, series, 0 AS season, 0 AS episode, MIN(idx) AS idx, MAX(added) AS added FROM Vod WHERE playlistId=:pid AND kind='episode' AND category=:c GROUP BY series ORDER BY MIN(idx)")
    fun m3uSeriesIn(pid: Long, c: String): Flow<List<Vod>>
    @Query("SELECT MIN(id) AS id, playlistId, 'series' AS kind, category, series AS name, MIN(poster) AS poster, series AS url, '' AS rating, '' AS year, series, 0 AS season, 0 AS episode, MIN(idx) AS idx, MAX(added) AS added FROM Vod WHERE playlistId=:pid AND kind='episode' AND series GLOB :q GROUP BY series ORDER BY MIN(idx) LIMIT 300")
    fun m3uSeriesSearch(pid: Long, q: String): Flow<List<Vod>>
    @Query("SELECT COUNT(*) FROM Vod WHERE playlistId=:pid AND kind=:kind AND added >= :since")
    fun recentCount(pid: Long, kind: String, since: Long): Flow<Int>
    @Query("SELECT COUNT(DISTINCT series) FROM Vod WHERE playlistId=:pid AND kind='episode' AND added >= :since")
    fun m3uSeriesRecentCount(pid: Long, since: Long): Flow<Int>
    @Query("SELECT category AS groupName, COUNT(*) AS count FROM Vod WHERE playlistId=:pid AND kind=:kind AND added >= :since GROUP BY category ORDER BY MIN(idx)")
    fun recentCats(pid: Long, kind: String, since: Long): Flow<List<Folder>>
    @Query("SELECT category AS groupName, COUNT(DISTINCT series) AS count FROM Vod WHERE playlistId=:pid AND kind='episode' AND added >= :since GROUP BY category ORDER BY MIN(idx)")
    fun m3uSeriesRecentCats(pid: Long, since: Long): Flow<List<Folder>>
    @Query("SELECT * FROM Vod WHERE playlistId=:pid AND kind=:kind AND category=:c AND added >= :since ORDER BY added DESC, idx")
    fun recentIn(pid: Long, kind: String, c: String, since: Long): Flow<List<Vod>>
    @Query("SELECT MIN(id) AS id, playlistId, 'series' AS kind, category, series AS name, MIN(poster) AS poster, series AS url, '' AS rating, '' AS year, series, 0 AS season, 0 AS episode, MIN(idx) AS idx, MAX(added) AS added FROM Vod WHERE playlistId=:pid AND kind='episode' AND category=:c AND added >= :since GROUP BY series ORDER BY MAX(added) DESC")
    fun m3uSeriesRecentIn(pid: Long, c: String, since: Long): Flow<List<Vod>>
    @Query("SELECT * FROM Vod WHERE playlistId=:pid AND kind=:kind AND category=:c AND name GLOB :q ORDER BY idx LIMIT 300")
    fun searchIn(pid: Long, kind: String, c: String, q: String): Flow<List<Vod>>
    @Query("SELECT MIN(id) AS id, playlistId, 'series' AS kind, category, series AS name, MIN(poster) AS poster, series AS url, '' AS rating, '' AS year, series, 0 AS season, 0 AS episode, MIN(idx) AS idx, MAX(added) AS added FROM Vod WHERE playlistId=:pid AND kind='episode' AND category=:c AND series GLOB :q GROUP BY series ORDER BY MIN(idx) LIMIT 300")
    fun m3uSeriesSearchIn(pid: Long, c: String, q: String): Flow<List<Vod>>
    @Query("SELECT url, added FROM Vod WHERE playlistId=:pid AND kind IN ('movie','episode')")
    suspend fun addedMap(pid: Long): List<UrlAdded>
}

/** Identificador y posición en la lista de algo ya guardado. */
data class Place(val id: Long, val idx: Int)

data class UrlAdded(val url: String, val added: Long)

@Dao
interface ProgressDao {
    @Query("SELECT * FROM Progress") fun all(): Flow<List<Progress>>
    @Query("SELECT * FROM Progress WHERE url=:url") suspend fun get(url: String): Progress?
    @Upsert suspend fun put(p: Progress)
    @Query("DELETE FROM Progress WHERE url=:url") suspend fun remove(url: String)
    /** Quita una serie entera de "Continuar viendo" (los capítulos ya vistos siguen marcados). */
    @Query("DELETE FROM Progress WHERE seriesKey=:key AND watched=0") suspend fun removeSeries(key: String)
}

@Dao
interface PinnedDao {
    @Query("SELECT * FROM Pinned WHERE playlistId=:pid ORDER BY pos") suspend fun allOnce(pid: Long): List<Pinned>
    @Query("SELECT * FROM Pinned WHERE playlistId=:pid ORDER BY pos") fun all(pid: Long): Flow<List<Pinned>>
    @Query("SELECT COALESCE(MAX(pos), 0) + 1 FROM Pinned WHERE playlistId=:pid") suspend fun nextPos(pid: Long): Int
    @Insert suspend fun insert(p: Pinned)
    @Query("DELETE FROM Pinned WHERE playlistId=:pid AND name=:name") suspend fun remove(pid: Long, name: String)
    @Query("DELETE FROM Pinned WHERE playlistId=:pid") suspend fun clear(pid: Long)
}

@Database(entities = [Playlist::class, Channel::class, Pinned::class, Vod::class, Progress::class, Download::class, Fav::class], version = 5, exportSchema = false)
abstract class AppDb : RoomDatabase() {
    abstract fun playlists(): PlaylistDao
    abstract fun channels(): ChannelDao
    abstract fun pinned(): PinnedDao
    abstract fun vod(): VodDao
    abstract fun progress(): ProgressDao
    abstract fun downloads(): DownloadDao
    abstract fun favs(): FavDao
    companion object {
        @Volatile private var inst: AppDb? = null
        fun get(c: Context) = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(c, AppDb::class.java, "carpiotv.db").addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                // Leer mientras se escribe, también en teles con poca memoria (Android lo quita ahí por defecto)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING).build().also { inst = it }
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

/** v2 -> v3: catálogo de pelis/series y progreso de reproducción. */
val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `Vod` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `playlistId` INTEGER NOT NULL, " +
            "`kind` TEXT NOT NULL, `category` TEXT NOT NULL, `name` TEXT NOT NULL, `poster` TEXT, `url` TEXT NOT NULL, " +
            "`rating` TEXT NOT NULL, `year` TEXT NOT NULL, `series` TEXT NOT NULL, `season` INTEGER NOT NULL, " +
            "`episode` INTEGER NOT NULL, `idx` INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_Vod_playlistId_kind_category` ON `Vod` (`playlistId`, `kind`, `category`)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `Progress` (`url` TEXT NOT NULL, `positionMs` INTEGER NOT NULL, " +
            "`durationMs` INTEGER NOT NULL, `watched` INTEGER NOT NULL, `updated` INTEGER NOT NULL, `title` TEXT NOT NULL, " +
            "`poster` TEXT, `seriesKey` TEXT NOT NULL, PRIMARY KEY(`url`))")
    }
}

/** v3 -> v4: fecha de alta en el catálogo y descargas. */
val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `Vod` ADD COLUMN `added` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE TABLE IF NOT EXISTS `Download` (`url` TEXT NOT NULL, `title` TEXT NOT NULL, `poster` TEXT, " +
            "`seriesKey` TEXT NOT NULL, `dmId` INTEGER NOT NULL, `path` TEXT NOT NULL, `size` INTEGER NOT NULL, " +
            "`created` INTEGER NOT NULL, PRIMARY KEY(`url`))")
    }
}

/** v4 -> v5: favoritas del catálogo. */
val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `Fav` (`playlistId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `name` TEXT NOT NULL, " +
            "`poster` TEXT, `url` TEXT NOT NULL, `series` TEXT NOT NULL, `year` TEXT NOT NULL, `category` TEXT NOT NULL, " +
            "`added` INTEGER NOT NULL, PRIMARY KEY(`playlistId`, `url`))")
    }
}
