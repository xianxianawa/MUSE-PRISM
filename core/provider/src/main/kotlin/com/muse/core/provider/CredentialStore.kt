package com.muse.core.provider

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 凭据保险箱：基于 EncryptedSharedPreferences（AES256-GCM，密钥在 Android Keystore）。
 *
 * 规范：
 * - 只存凭据（cookie/token/refresh token），不存其他任何数据
 * - key 格式 "providerId:field"，每个 Provider 隔离
 * - 不写日志、不导出、不随备份（见 Manifest 的 fullBackupContent 排除）
 */
interface CredentialStore {
    fun put(providerId: String, field: String, value: String)
    fun get(providerId: String, field: String): String?
    /** 该 Provider 的全部凭据字段（Rhine v2 插件用不透明 cookie 罐，需要整体透传） */
    fun all(providerId: String): Map<String, String>
    fun remove(providerId: String, field: String)
    fun clearProvider(providerId: String)
    fun has(providerId: String): Boolean
    val changeVersion: StateFlow<Int>
}

@Singleton
class EncryptedCredentialStore @Inject constructor(
    @ApplicationContext private val context: Context,
) : CredentialStore {

    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "muse_credentials",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    private val _changeVersion = MutableStateFlow(0)
    override val changeVersion: StateFlow<Int> = _changeVersion

    private fun key(providerId: String, field: String) = "$providerId:$field"

    override fun put(providerId: String, field: String, value: String) {
        prefs.edit().putString(key(providerId, field), value).apply()
        _changeVersion.value++
    }

    override fun get(providerId: String, field: String): String? = prefs.getString(key(providerId, field), null)

    override fun all(providerId: String): Map<String, String> {
        val prefix = "$providerId:"
        return prefs.all.entries
            .filter { it.key.startsWith(prefix) && it.value is String }
            .associate { it.key.removePrefix(prefix) to (it.value as String) }
    }

    override fun remove(providerId: String, field: String) {
        prefs.edit().remove(key(providerId, field)).apply()
        _changeVersion.value++
    }

    override fun clearProvider(providerId: String) {
        val prefix = "$providerId:"
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith(prefix) }.forEach { editor.remove(it) }
        editor.apply()
        _changeVersion.value++
    }

    override fun has(providerId: String): Boolean =
        prefs.all.keys.any { it.startsWith("$providerId:") }

    companion object {
        const val FIELD_COOKIE = "cookie"
        const val FIELD_TOKEN = "token"
        const val FIELD_REFRESH = "refresh"
        const val FIELD_UID = "uid"
        const val FIELD_NICKNAME = "nickname"
    }
}
