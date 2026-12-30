package com.muse.core.noderuntime

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Node 运行时的单例持有者。
 *
 * 职责：
 * 1. 首次启动把 assets/nodejs/worker.cjs 复制到 filesDir/nodejs/（APK 更新后重新复制）
 * 2. 懒启动 NodeRuntime，暴露 isReady / exitCode
 * 3. 插件目录 = filesDir/plugins（由 core:plugin 安装）
 *
 * 生命周期：应用进程存活期间保持 Node 运行；不做自动重启，崩溃由上层根据 exitCode 决定。
 */
@Singleton
class NodeRuntimeHolder @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    @Volatile private var runtime: NodeRuntime? = null

    val isReady: Boolean get() = runtime?.isReady?.value == true
    val exitCode: Int? get() = runtime?.exitCode?.value

    /** 取得（必要时启动）运行时。线程安全。 */
    fun get(): NodeRuntime = runtime ?: synchronized(this) {
        runtime ?: createAndStart().also { runtime = it }
    }

    fun stop() {
        synchronized(this) {
            runtime?.stop()
            runtime = null
        }
    }

    private fun createAndStart(): NodeRuntime {
        val worker = ensureWorker()
        val pluginDir = File(context.filesDir, "plugins").apply { mkdirs() }
        val tmpDir = File(context.filesDir, "nodejs/tmp").apply { mkdirs() }
        return NodeRuntime(
            workerPath = worker.absolutePath,
            pluginDirs = listOf(pluginDir.absolutePath),
            tmpDir = tmpDir.absolutePath,
        ).also { it.start() }
    }

    /** 把 assets/nodejs/ 下的 worker 与兼容层脚本释放到 filesDir/nodejs/；APK 版本变化时覆盖 */
    private fun ensureWorker(): File {
        val dir = File(context.filesDir, "nodejs").apply { mkdirs() }
        val target = File(dir, "worker.cjs")
        val stampFile = File(dir, ".apk-stamp")
        val stamp = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        }.getOrDefault(0L).toString()
        val upToDate = target.exists() && stampFile.exists() && stampFile.readText() == stamp
        if (!upToDate) {
            // worker.cjs 之外的运行时脚本（如 Rhine v2 兼容层 rhine-compat.cjs）一并释放
            val names = context.assets.list("nodejs")?.filter { it.endsWith(".cjs") || it.endsWith(".js") } ?: emptyList()
            (names + "worker.cjs").distinct().forEach { name ->
                context.assets.open("nodejs/$name").use { input ->
                    File(dir, name).outputStream().use { output -> input.copyTo(output) }
                }
            }
            stampFile.writeText(stamp)
        }
        return target
    }
}
