package com.muse.core.noderuntime.di

import com.muse.core.noderuntime.NodeRuntime
import com.muse.core.noderuntime.NodeRuntimeHolder
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NodeRuntimeModule {

    /** 全局唯一 NodeRuntime；首次注入即启动 Node */
    @Provides
    @Singleton
    fun provideNodeRuntime(holder: NodeRuntimeHolder): NodeRuntime = holder.get()
}
