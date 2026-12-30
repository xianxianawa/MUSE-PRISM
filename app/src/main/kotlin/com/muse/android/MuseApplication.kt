package com.muse.android

import android.app.Application
import com.muse.android.bundled.BundledPluginInstaller
import com.muse.core.plugin.PluginRegistry
import com.muse.core.provider.ProviderRegistry
import com.muse.core.provider.node.NodeProviderManager
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class MuseApplication : Application() {

    @Inject lateinit var providerRegistry: ProviderRegistry
    @Inject lateinit var nodeProviderManager: NodeProviderManager
    @Inject lateinit var pluginRegistry: PluginRegistry
    @Inject lateinit var bundledPluginInstaller: BundledPluginInstaller

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        com.muse.core.noderuntime.NodeRuntime.traceWire = BuildConfig.DEBUG
        // Provider 初始化在后台进行，不阻塞启动；失败由 Registry 内部隔离
        appScope.launch {
            providerRegistry.initialize()
            // 随 APK 打包的官方插件（塞壬 / 网易云 / QQ 音乐 / 酷狗）：首次启动自动安装
            runCatching { bundledPluginInstaller.ensureInstalled() }
            // 内置 Provider 就绪后，再同步已安装的 Node 插件
            nodeProviderManager.start()
        }
    }
}
