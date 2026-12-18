package io.codeforge.android.core.context.di

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.codeforge.android.core.context.retrieval.AiEmbeddingClient
import io.codeforge.android.core.context.retrieval.HttpAiEmbeddingClient
import io.codeforge.android.core.context.store.AiContextDatabase
import io.codeforge.android.core.context.store.ContextIndexStore
import io.codeforge.android.core.context.store.RoomContextIndexStore
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object ContextDatabaseModule {
    @Provides
    @Singleton
    fun provideAiContextDatabase(
        @ApplicationContext context: Context,
    ): AiContextDatabase = Room.databaseBuilder(
        context,
        AiContextDatabase::class.java,
        "codeforge_ai_context.db",
    )
        .addCallback(
            object : RoomDatabase.Callback() {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    AiContextDatabase.ensureFtsTable(db)
                }

                override fun onOpen(db: SupportSQLiteDatabase) {
                    AiContextDatabase.ensureFtsTable(db)
                }
            },
        )
        .fallbackToDestructiveMigration(dropAllTables = true)
        .build()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ContextBindingsModule {
    @Binds
    @Singleton
    abstract fun bindContextIndexStore(impl: RoomContextIndexStore): ContextIndexStore

    @Binds
    @Singleton
    abstract fun bindAiEmbeddingClient(impl: HttpAiEmbeddingClient): AiEmbeddingClient
}
