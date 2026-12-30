package com.muse.core.database

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import com.muse.core.database.dao.MetadataDao
import com.muse.core.database.dao.LyricsDao
import com.muse.core.database.dao.PlaylistDao
import com.muse.core.database.dao.SongDao
import com.muse.core.database.dao.UserDataDao
import com.muse.core.database.entity.AlbumEntity
import com.muse.core.database.entity.ArtistEntity
import com.muse.core.database.entity.LikedSongEntity
import com.muse.core.database.entity.LyricsCacheEntity
import com.muse.core.database.entity.PlayHistoryEntity
import com.muse.core.database.entity.PlayQueueEntity
import com.muse.core.database.entity.PlaylistEntity
import com.muse.core.database.entity.PlaylistTrackEntity
import com.muse.core.database.entity.SearchHistoryEntity
import com.muse.core.database.entity.SongEntity

@Database(
    entities = [
        SongEntity::class,
        AlbumEntity::class,
        ArtistEntity::class,
        PlaylistEntity::class,
        PlaylistTrackEntity::class,
        PlayHistoryEntity::class,
        LikedSongEntity::class,
        PlayQueueEntity::class,
        SearchHistoryEntity::class,
        LyricsCacheEntity::class,
    ],
    version = 3,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
    ],
)
abstract class MuseDatabase : RoomDatabase() {
    abstract fun songDao(): SongDao
    abstract fun metadataDao(): MetadataDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun userDataDao(): UserDataDao
    abstract fun lyricsDao(): LyricsDao

    companion object {
        const val NAME = "muse.db"
    }
}
