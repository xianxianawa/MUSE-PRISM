package com.muse.core.provider.di

import com.muse.core.provider.MusicProvider
import com.muse.core.provider.CredentialStore
import com.muse.core.provider.EncryptedCredentialStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds

@Module
@InstallIn(SingletonComponent::class)
abstract class ProviderModule {

    /** 声明 Multibinding 集合；各 Provider 模块用 @Binds @IntoSet 贡献 */
    @Multibinds
    abstract fun providers(): Set<MusicProvider>

    @Binds
    abstract fun bindCredentialStore(impl: EncryptedCredentialStore): CredentialStore
}
