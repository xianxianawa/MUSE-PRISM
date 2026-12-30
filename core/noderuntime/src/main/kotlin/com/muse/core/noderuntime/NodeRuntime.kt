package com.muse.core.noderuntime

import android.util.Log
import com.muse.core.model.ProviderError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Node 运行时的 Kotlin 侧管理器：线程生命周期、请求路由、超时。
 *
 * 消息流：
 * ```
 * NodeBridge.call() ──► NodeRuntime.request() ──► NodeJniBridge.sendMessage(json)
 *                                                        │ (uv_async)
 * worker.cjs ──► muse_bridge.send(json) ──► C++ OnMessageFromNode ──► NodeJniBridge.onMessage
 *                                                                        │
 *                     CompletableDeferred.complete(json) ◄───────────────┘
 * ```
 * 单一 Node 实例承载所有插件；一个插件卡死不会阻塞其他插件的请求（worker 内部按插件隔离），
 * 但 Node 进程本身崩溃会让全部插件失效，由 [exitCode] 暴露给上层决定是否重启。
 */
class NodeRuntime(
    private val workerPath: String,
    private val pluginDirs: List<String>,
    private val tmpDir: String,
    private val defaultTimeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val logSink: ((String) -> Unit)? = { Log.d(TAG, it) },
) {
    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val _exitCode = MutableStateFlow<Int?>(null)
    val exitCode: StateFlow<Int?> = _exitCode.asStateFlow()

    private val nextId = AtomicLong(1)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<NodeProtocol.RawResponse>>()

    /** worker 主动推送的事件（event 非空），如 login 进度、替代音源提示 */
    private val _events = MutableStateFlow<NodeProtocol.RawResponse?>(null)
    val events: StateFlow<NodeProtocol.RawResponse?> = _events.asStateFlow()

    @Volatile private var nodeThread: Thread? = null
    @Volatile private var started = false

    fun start() {
        synchronized(this) {
            if (started) return
            started = true
        }
        NodeJniBridge.ensureLoaded()
        NodeJniBridge.onMessage = ::onLine
        val args = arrayOf(
            "node",
            workerPath,
            "--plugins", pluginDirs.joinToString(PATH_SEP),
            "--host-api", NodeJniBridge.HOST_API_VERSION,
            "--tmpdir", tmpDir,
        )
        nodeThread = Thread({
            try {
                val rc = NodeJniBridge.startNodeWithArguments(args)
                _exitCode.value = rc
            } catch (t: Throwable) {
                Log.e(TAG, "node thread crashed", t)
                _exitCode.value = -1
            } finally {
                _isReady.value = false
                failAllPending()
            }
        }, "muse-node").also { it.start() }
        logSink?.invoke("node runtime start requested")
    }

    /** 请求 worker 退出。Node 没有外部强杀 API，依赖 worker 响应 __exit。 */
    fun stop() {
        _isReady.value = false
        failAllPending()
        runCatching {
            NodeJniBridge.sendMessage(NodeProtocol.request(nextId.getAndIncrement(), "", OP_EXIT, JsonObject(emptyMap())))
        }
    }

    suspend fun ping(): Boolean =
        send("", NodeProtocol.OP_PING, JsonObject(emptyMap()), defaultTimeoutMs, null).isSuccess

    suspend fun plugins(): Result<NodeProtocol.RawResponse> =
        send("", NodeProtocol.OP_PLUGINS, JsonObject(emptyMap()), defaultTimeoutMs, null)

    /** 让 worker 重新扫描插件目录并加载（安装 / 更新 / 启用插件后调用，无需重启 App） */
    suspend fun reloadPlugins(): Boolean =
        send("", OP_RELOAD, JsonObject(emptyMap()), defaultTimeoutMs, null).isSuccess

    suspend fun request(
        provider: String,
        op: String,
        args: JsonObject,
        credentials: JsonObject? = null,
        timeoutMs: Long = defaultTimeoutMs,
    ): Result<NodeProtocol.RawResponse> = send(provider, op, args, timeoutMs, credentials)

    private suspend fun send(
        provider: String,
        op: String,
        args: JsonObject,
        timeoutMs: Long,
        credentials: JsonObject?,
    ): Result<NodeProtocol.RawResponse> {
        if (!_isReady.value) return Result.failure(ProviderError.Unsupported("Node 运行时未就绪"))
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<NodeProtocol.RawResponse>()
        pending[id] = deferred
        return try {
            val wire = NodeProtocol.request(id, provider, op, args, credentials)
            if (traceWire) logSink?.invoke("-> ${DefaultNodeBridge.redact(wire).take(300)}")
            NodeJniBridge.sendMessage(wire)
            val resp = withTimeoutOrNull(timeoutMs) { deferred.await() }
            if (resp == null) Result.failure(ProviderError.Timeout()) else Result.success(resp)
        } finally {
            pending.remove(id)
        }
    }

    private fun onLine(line: String) {
        if (traceWire) logSink?.invoke("<- ${DefaultNodeBridge.redact(line).take(300)}")
        val resp = NodeProtocol.parseResponse(line).getOrElse {
            logSink?.invoke("bad line: ${it.message}")
            return
        }
        when {
            // worker 启动握手：{ event: "ready", data: { nodeVersion, plugins: [...] } }
            resp.event == EVENT_READY -> {
                _isReady.value = true
                logSink?.invoke("worker ready: ${resp.data}")
            }
            resp.event != null -> {
                _events.value = resp
                logSink?.invoke("event ${resp.event}")
            }
            else -> {
                val d = pending[resp.id]
                if (d != null) {
                    d.complete(resp)
                } else {
                    logSink?.invoke("unrouted id=${resp.id} pending=${pending.keys()}")
                }
            }
        }
    }

    private fun failAllPending() {
        val err = NodeProtocol.RawResponse(-1, false, null, NODE_EXITED, null, null)
        pending.values.forEach { it.complete(err) }
        pending.clear()
    }

    companion object {
        private const val TAG = "MUSE-NODE"
        /** 协议级日志开关（调试用；凭据已脱敏）。BuildConfig.DEBUG 下由 app 打开 */
        @Volatile var traceWire: Boolean = false
        const val DEFAULT_TIMEOUT_MS = 15_000L
        const val PATH_SEP = ";"
        const val EVENT_READY = "ready"
        const val OP_EXIT = "__exit"
        const val OP_RELOAD = "__reload"
        private val NODE_EXITED = kotlinx.serialization.json.buildJsonObject {
            put("code", "PLUGIN_NOT_FOUND")
            put("message", "Node 运行时已退出")
        }
    }
}
