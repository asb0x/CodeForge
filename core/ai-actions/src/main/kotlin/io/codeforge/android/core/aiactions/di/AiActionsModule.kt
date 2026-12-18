package io.codeforge.android.core.aiactions.di

import android.content.Context
import androidx.room.Room
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.codeforge.android.core.aiactions.chat.AiChatDatabase
import io.codeforge.android.core.aiactions.chat.ChatHistoryStore
import io.codeforge.android.core.aiactions.chat.RoomChatHistoryStore
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AiActionsDatabaseModule {
    @Provides
    @Singleton
    fun provideAiChatDatabase(
        @ApplicationContext context: Context,
    ): AiChatDatabase = Room.databaseBuilder(
        context,
        AiChatDatabase::class.java,
        "codeforge_ai_chat.db",
    )
        .fallbackToDestructiveMigration(dropAllTables = true)
        .build()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AiActionsBindingsModule {
    @Binds
    @Singleton
    abstract fun bindChatHistoryStore(impl: RoomChatHistoryStore): ChatHistoryStore
}
