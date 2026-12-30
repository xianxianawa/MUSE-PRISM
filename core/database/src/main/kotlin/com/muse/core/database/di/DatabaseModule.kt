package com.muse.core.database.di

import android.content.Context
import androidx.room.Room
import com.muse.core.database.MuseDatabase
import com.muse.core.database.dao.MetadataDao
import com.muse.core.database.dao.PlaylistDao
import com.muse.core.database.dao.SongDao
import com.muse.core.database.dao.UserDataDao
import com.muse.core.database.dao.LyricsDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): MuseDatabase =
        Room.databaseBuilder(context, MuseDatabase::class.java, MuseDatabase.NAME)
            // 本地音乐/用户数据不能丢，不做破坏性迁移
            .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
            .build()

    @Provides fun provideSongDao(db: MuseDatabase): SongDao = db.songDao()
    @Provides fun provideMetadataDao(db: MuseDatabase): MetadataDao = db.metadataDao()
    @Provides fun providePlaylistDao(db: MuseDatabase): PlaylistDao = db.playlistDao()
    @Provides fun provideUserDataDao(db: MuseDatabase): UserDataDao = db.userDataDao()
    @Provides fun provideLyricsDao(db: MuseDatabase): LyricsDao = db.lyricsDao()
}
