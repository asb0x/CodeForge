package io.codeforge.android.core.common.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.common.DefaultCodeForgeDispatchers
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DispatchersModule {
    @Binds
    @Singleton
    abstract fun bindDispatchers(impl: DefaultCodeForgeDispatchers): CodeForgeDispatchers
}
