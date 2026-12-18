package io.codeforge.android.core.ai.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.codeforge.android.core.ai.network.AiHttpClientFactory
import okhttp3.OkHttpClient
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AiModule {
    @Provides
    @Singleton
    fun provideAiOkHttpClient(): OkHttpClient = AiHttpClientFactory.create()
}
