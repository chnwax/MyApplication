package com.example.animelist.di

import android.content.Context
import com.example.animelist.AnimeDao
import com.example.animelist.AnimeDatabase
import com.example.animelist.TierSeparatorDao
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
    fun provideDatabase(@ApplicationContext context: Context): AnimeDatabase =
        AnimeDatabase.getInstance(context)

    @Provides
    fun provideAnimeDao(db: AnimeDatabase): AnimeDao = db.animeDao()

    @Provides
    fun provideTierSeparatorDao(db: AnimeDatabase): TierSeparatorDao = db.tierSeparatorDao()
}
