package com.muse.core.plugin

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * `.museplugin` 包内 `manifest.json` 的 schema（ADR-014，字段对齐 Rhine manifest v2 的子集）。
 *
 * 必填：schemaVersion / apiVersion / id / version / requiresHost / entry
 * 可选：capabilities / login / credentials / quality / lyrics / display（UI 读取）
 */
@Serializable
data class PluginManifest(
    val schemaVersion: Int = 1,
    val apiVersion: String,
    val id: String,
    val version: String,
    /** 宿主 API 范围，如 ">=1.0 <2.0" */
    val requiresHost: String = ">=1.0",
    /** 客户端版本范围（Rhine v2 字段；MUSE 不校验，只保留） */
    val requiresClient: String? = null,
    val kind: String = "third-party",
    val publisher: String? = null,
    val license: String? = null,
    val entry: PluginEntry,
    val files: List<PluginFile> = emptyList(),
    val display: PluginDisplay? = null,
    /** 直接透传给 UI / NodeProvider 的能力声明，与 Rhine manifest.capabilities 同形 */
    val capabilities: JsonObject? = null,
    val login: JsonElement? = null,
    val credentials: JsonObject? = null,
    val quality: JsonElement? = null,
    val lyrics: JsonElement? = null,
    val media: JsonElement? = null,
    /** 运行时元数据（Rhine v2）：hosting / mobileBundled / env（$dataDir 占位）等 */
    val runtime: JsonObject? = null,
    /** operation 白名单（Rhine v2；由插件自己校验） */
    val operations: JsonObject? = null,
    /** 资料库栏位 / 喜欢模型 / 歌单编辑规则（Rhine v2） */
    val library: JsonObject? = null,
) {
    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        /** id 规则与 Rhine 一致：小写字母数字和连字符，1–40 字符 */
        val ID_PATTERN = Regex("^[a-z0-9-]{1,40}$")
        val VERSION_PATTERN = Regex("^[0-9]+\\.[0-9]+\\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\\+[0-9A-Za-z.-]+)?$")

        /** 是否 Rhine v2 契约插件（manifest 2.x）：需要运行时兼容层与更宽泛的凭据透传 */
        fun isRhineV2(m: PluginManifest): Boolean =
            m.schemaVersion >= 2 || m.apiVersion.startsWith("2")

        /** Rhine v2 `runtime.platforms`（如 ["windows","macos","linux","android"]）；未声明返回 null */
        fun runtimePlatforms(m: PluginManifest): List<String>? =
            (m.runtime?.get("platforms") as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                ?.takeIf { it.isNotEmpty() }
    }
}

@Serializable
data class PluginEntry(
    val file: String,
    val sha256: String,
    val size: Long,
)

@Serializable
data class PluginFile(
    val path: String,
    val sha256: String,
    val size: Long,
)

@Serializable
data class PluginDisplay(
    val name: String? = null,
    val detail: String? = null,
    val order: Int? = null,
)

/**
 * `requiresHost` 的简化解析：支持 `>=X.Y`、`>=X.Y <M.N`、`>=X.Y <M` 三种写法。
 * 只比较 major.minor。
 */
object HostVersionRange {
    private val TOKEN = Regex("""(>=|<=|>|<|=)\s*(\d+)(?:\.(\d+))?""")

    fun matches(range: String, host: String): Boolean {
        val h = parse(host) ?: return false
        val hc = h.first * 1000 + h.second
        var tokens = 0
        for (m in TOKEN.findAll(range)) {
            tokens++
            val op = m.groupValues[1]
            val v = parse("${m.groupValues[2]}.${m.groupValues[3].ifEmpty { "0" }}") ?: continue
            val vc = v.first * 1000 + v.second
            val ok = when (op) {
                ">=" -> hc >= vc
                ">" -> hc > vc
                "<=" -> hc <= vc
                "<" -> hc < vc
                "=" -> hc == vc
                else -> true
            }
            if (!ok) return false
        }
        // 没有任何可识别的约束视为不兼容（防止 ">=abc" 之类蒙混过关）
        return tokens > 0
    }

    private fun parse(s: String): Pair<Int, Int>? {
        val parts = s.trim().split('.')
        if (parts.isEmpty() || parts.size > 2) return null
        val major = parts[0].toIntOrNull() ?: return null
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return major to minor
    }
}
