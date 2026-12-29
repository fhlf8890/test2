package com.example.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.model.ActivityKind
import com.example.model.RpcConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Lightweight local preference store with Android Keystore AES-GCM encryption for the user token.
 * Avoids heavy Room/crypto library dependencies to keep APK size minimal.
 */
class RpcPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(readConfig())
    val config: StateFlow<RpcConfig> = _config.asStateFlow()

    fun getToken(): String? {
        val encodedCipher = prefs.getString(KEY_TOKEN_CIPHER, null) ?: return null
        val encodedIv = prefs.getString(KEY_TOKEN_IV, null) ?: return null
        return try {
            val iv = Base64.decode(encodedIv, Base64.NO_WRAP)
            val cipherBytes = Base64.decode(encodedCipher, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8).takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    fun saveToken(rawToken: String): Boolean {
        val cleaned = rawToken
            .replace("\r", "")
            .replace("\n", "")
            .trim()
            .removePrefix("Bearer ")
            .removePrefix("bearer ")
            .removePrefix("Bot ")
            .removePrefix("bot ")
            .trim()
            .trim('"', '\'')
        if (cleaned.isEmpty()) return false
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val encrypted = cipher.doFinal(cleaned.toByteArray(StandardCharsets.UTF_8))
            val encodedCipher = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            val encodedIv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            prefs.edit()
                .putString(KEY_TOKEN_CIPHER, encodedCipher)
                .putString(KEY_TOKEN_IV, encodedIv)
                .apply()
            _config.value = readConfig()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun clearToken() {
        prefs.edit()
            .remove(KEY_TOKEN_CIPHER)
            .remove(KEY_TOKEN_IV)
            .apply()
        _config.value = readConfig()
    }

    fun updatePresence(
        activityName: String = _config.value.activityName,
        customStatus: String = _config.value.customStatus,
        subline: String = _config.value.subline,
        activityKind: ActivityKind = _config.value.activityKind,
        showElapsedTimer: Boolean = _config.value.showElapsedTimer,
        syncCustomBubble: Boolean = _config.value.syncCustomBubble,
        autoDetectGames: Boolean = _config.value.autoDetectGames,
    ) {
        val safeName = activityName.take(64)
        val safeStatus = customStatus.take(RpcConfig.MAX_STATUS_LENGTH)
        val safeSubline = subline.take(RpcConfig.MAX_STATUS_LENGTH)
        prefs.edit()
            .putString(KEY_ACTIVITY_NAME, safeName)
            .putString(KEY_CUSTOM_STATUS, safeStatus)
            .putString(KEY_SUBLINE, safeSubline)
            .putInt(KEY_ACTIVITY_TYPE, activityKind.discordType)
            .putBoolean(KEY_SHOW_TIMER, showElapsedTimer)
            .putBoolean(KEY_SYNC_BUBBLE, syncCustomBubble)
            .putBoolean(KEY_AUTO_DETECT_GAMES, autoDetectGames)
            .apply()
        _config.value = readConfig()
    }

    fun toggleCustomGamePackage(packageName: String) {
        val current = _config.value.customGamePackages.toMutableSet()
        if (!current.add(packageName)) {
            current.remove(packageName)
        }
        prefs.edit()
            .putStringSet(KEY_CUSTOM_GAME_PACKAGES, current)
            .apply()
        _config.value = readConfig()
    }

    fun setPinnedGame(packageName: String?, displayName: String?) {
        val editor = prefs.edit()
        if (packageName.isNullOrBlank() || displayName.isNullOrBlank()) {
            editor.remove(KEY_PINNED_GAME_PKG).remove(KEY_PINNED_GAME_NAME)
        } else {
            editor.putString(KEY_PINNED_GAME_PKG, packageName)
                .putString(KEY_PINNED_GAME_NAME, displayName)
        }
        editor.apply()
        _config.value = readConfig()
    }

    fun addPreset(message: String) {
        val trimmed = message.trim().take(RpcConfig.MAX_STATUS_LENGTH)
        if (trimmed.isEmpty()) return
        val current = _config.value.presets.toMutableList()
        if (current.none { it.equals(trimmed, ignoreCase = true) }) {
            current.add(0, trimmed)
            persistPresets(current.take(12))
        }
    }

    fun removePreset(message: String) {
        val updated = _config.value.presets.filterNot { it == message }
        persistPresets(updated)
    }

    private fun persistPresets(list: List<String>) {
        val array = JSONArray()
        list.forEach { array.put(it) }
        prefs.edit()
            .putString(KEY_PRESETS, array.toString())
            .apply()
        _config.value = readConfig()
    }

    private fun readConfig(): RpcConfig {
        val presets = readPresets()
        val hasToken = !prefs.getString(KEY_TOKEN_CIPHER, null).isNullOrEmpty() &&
            !prefs.getString(KEY_TOKEN_IV, null).isNullOrEmpty()
        val customGames = prefs.getStringSet(KEY_CUSTOM_GAME_PACKAGES, null)
            ?.toSet()
            ?: emptySet()
        return RpcConfig(
            activityName = prefs.getString(KEY_ACTIVITY_NAME, RpcConfig.DEFAULT_ACTIVITY_NAME)
                ?: RpcConfig.DEFAULT_ACTIVITY_NAME,
            customStatus = prefs.getString(KEY_CUSTOM_STATUS, "") ?: "",
            subline = prefs.getString(KEY_SUBLINE, "") ?: "",
            activityKind = ActivityKind.fromDiscordType(
                prefs.getInt(KEY_ACTIVITY_TYPE, ActivityKind.PLAYING.discordType)
            ),
            showElapsedTimer = prefs.getBoolean(KEY_SHOW_TIMER, true),
            syncCustomBubble = prefs.getBoolean(KEY_SYNC_BUBBLE, true),
            autoDetectGames = prefs.getBoolean(KEY_AUTO_DETECT_GAMES, true),
            customGamePackages = customGames,
            pinnedGamePackage = prefs.getString(KEY_PINNED_GAME_PKG, null),
            pinnedGameName = prefs.getString(KEY_PINNED_GAME_NAME, null),
            presets = presets,
            hasToken = hasToken,
        )
    }

    private fun readPresets(): List<String> {
        val raw = prefs.getString(KEY_PRESETS, null) ?: return RpcConfig.DEFAULT_PRESETS
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val value = array.optString(i).trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
        } catch (_: Exception) {
            RpcConfig.DEFAULT_PRESETS
        }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val PREFS_NAME = "samrpc_prefs"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "samrpc_token_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        private const val KEY_TOKEN_CIPHER = "token_cipher"
        private const val KEY_TOKEN_IV = "token_iv"
        private const val KEY_ACTIVITY_NAME = "activity_name"
        private const val KEY_CUSTOM_STATUS = "custom_status"
        private const val KEY_SUBLINE = "subline"
        private const val KEY_ACTIVITY_TYPE = "activity_type"
        private const val KEY_SHOW_TIMER = "show_elapsed_timer"
        private const val KEY_SYNC_BUBBLE = "sync_custom_bubble"
        private const val KEY_AUTO_DETECT_GAMES = "auto_detect_games"
        private const val KEY_CUSTOM_GAME_PACKAGES = "custom_game_packages"
        private const val KEY_PINNED_GAME_PKG = "pinned_game_pkg"
        private const val KEY_PINNED_GAME_NAME = "pinned_game_name"
        private const val KEY_PRESETS = "status_presets"
    }
}
