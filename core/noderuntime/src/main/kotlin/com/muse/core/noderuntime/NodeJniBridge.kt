package com.muse.core.noderuntime

import java.util.concurrent.atomic.AtomicBoolean

/**
 * JNI 入口。native 方法实现在 app/src/main/cpp/native-lib.cpp，
 * 编译进 libmuse-node.so（CMake 在 app 模块）。
 *
 * 线程约定：
 * - [startNodeWithArguments] 阻塞直到 worker 脚本退出，必须在专用线程调用。
 * - [sendMessage] 线程安全，任意线程可调。
 * - [onMessageFromNode] 由 C++ 在 Node 线程回调，只做转发。
 */
object NodeJniBridge {

    private val loaded = AtomicBoolean(false)

    /** 宿主 API 版本，写进 worker 协议握手；插件 manifest.requiresHost 据此校验 */
    const val HOST_API_VERSION = "2.0"

    @Volatile
    var onMessage: ((String) -> Unit)? = null

    fun ensureLoaded() {
        if (loaded.compareAndSet(false, true)) {
            System.loadLibrary("muse-node")
        }
    }

    /** C++ 回调入口：JS 侧 muse_bridge.send(msg) → 这里。签名不可改。 */
    @androidx.annotation.Keep
    @JvmStatic
    fun onMessageFromNode(message: String) {
        onMessage?.invoke(message)
    }

    /** 启动 Node。argv[0] 为 "node"，argv[1] 为脚本绝对路径。返回 Node 退出码。 */
    @androidx.annotation.Keep
    @JvmStatic
    external fun startNodeWithArguments(arguments: Array<String>): Int

    /** 向 Node 投递一条 JSON 消息。 */
    @androidx.annotation.Keep
    @JvmStatic
    external fun sendMessage(message: String)
}
