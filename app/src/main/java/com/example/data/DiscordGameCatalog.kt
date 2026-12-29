package com.example.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Matches installed Android game names to Discord's public detectable application IDs
 * so Discord renders the official game icon natively on the user's profile card.
 */
class DiscordGameCatalog(context: Context) {

    data class CatalogEntry(
        val id: String,
        val name: String,
        val normalizedName: String,
    )

    private val cacheFile = File(context.cacheDir, CACHE_FILE_NAME)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var entries: List<CatalogEntry> = emptyList()

    @Volatile
    private var loadedFromDisk = false

    suspend fun findApplicationId(gameName: String): CatalogEntry? = withContext(Dispatchers.IO) {
        ensureLoaded()
        val list = entries
        if (list.isEmpty()) return@withContext null

        val target = normalize(gameName)
        if (target.isEmpty()) return@withContext null

        // 1. Exact normalized match
        list.firstOrNull { it.normalizedName == target }?.let { return@withContext it }

        // 2. Match before colon/dash subtitle (e.g., "Mobile Legends: Bang Bang" -> "Mobile Legends")
        val primary = normalize(gameName.substringBefore(':').substringBefore(" - "))
        if (primary.length >= 4) {
            list.firstOrNull { it.normalizedName == primary }?.let { return@withContext it }
        }

        // 3. Built-in aliases for popular Android games whose store title differs slightly on Discord
        val alias = MOBILE_ALIASES.entries.firstOrNull { target.contains(it.key) }?.value
        if (alias != null) {
            list.firstOrNull { it.normalizedName == alias }?.let { return@withContext it }
        }

        // 4. Safe prefix/contains match for longer names
        if (primary.length >= 6) {
            list.firstOrNull {
                it.normalizedName.startsWith(primary) || primary.startsWith(it.normalizedName)
            }?.takeIf { it.normalizedName.length >= 5 }?.let { return@withContext it }
        }
        null
    }

    private fun ensureLoaded() {
        if (!loadedFromDisk) {
            loadedFromDisk = true
            if (cacheFile.exists() && cacheFile.length() > 10L) {
                runCatching {
                    entries = parseCatalog(cacheFile.readText())
                }
            }
        }
        val stale = !cacheFile.exists() ||
            (System.currentTimeMillis() - cacheFile.lastModified()) > CACHE_TTL_MS
        if (entries.isEmpty() || stale) {
            runCatching {
                val request = Request.Builder()
                    .url(DETECTABLE_URL)
                    .header("User-Agent", "SamRPC-Android")
                    .build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return
                    val body = response.body?.string() ?: return
                    val parsed = parseCatalog(body)
                    if (parsed.isNotEmpty()) {
                        entries = parsed
                        cacheFile.writeText(body)
                    }
                }
            }
        }
    }

    private fun parseCatalog(json: String): List<CatalogEntry> {
        val array = JSONArray(json)
        val out = ArrayList<CatalogEntry>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            val name = obj.optString("name").trim()
            if (id.isNotEmpty() && name.isNotEmpty()) {
                out.add(CatalogEntry(id = id, name = name, normalizedName = normalize(name)))
            }
        }
        return out
    }

    private fun normalize(value: String): String {
        return value.lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    companion object {
        private const val DETECTABLE_URL = "https://discord.com/api/v9/applications/detectable"
        private const val CACHE_FILE_NAME = "discord_detectable_games.json"
        private const val CACHE_TTL_MS = 1000L * 60L * 60L * 24L * 7L

        private val MOBILE_ALIASES = mapOf(
            "mobile legends" to "mobile legends bang bang",
            "mlbb" to "mobile legends bang bang",
            "pubg mobile" to "pubg mobile",
            "free fire" to "garena free fire",
            "call of duty mobile" to "call of duty mobile",
            "cod mobile" to "call of duty mobile",
            "genshin impact" to "genshin impact",
            "honkai star rail" to "honkai star rail",
            "zenless zone zero" to "zenless zone zero",
            "wuthering waves" to "wuthering waves",
            "clash of clans" to "clash of clans",
            "clash royale" to "clash royale",
            "brawl stars" to "brawl stars",
            "efootball" to "efootball",
            "wild rift" to "league of legends wild rift",
            "minecraft" to "minecraft",
            "roblox" to "roblox",
            "among us" to "among us",
            "subway surfers" to "subway surfers",
            "stumble guys" to "stumble guys",
        )
    }
}
