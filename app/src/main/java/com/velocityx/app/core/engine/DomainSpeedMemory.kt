package com.velocityx.app.core.engine

import android.content.Context
import com.velocityx.app.core.model.EngineMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

data class DomainSpeedProfile(
    val host: String,
    val optimalConnections: Int,
    val bestSpeedBps: Long,
    val acceptsRanges: Boolean,
    val sampleCount: Int,
    val lastUpdatedMs: Long
)

/**
 * Remembers each host/CDN's best-performing connection count and peak speed
 * so repeat downloads start at the proven sweet-spot immediately.
 */
class DomainSpeedMemory(
    context: Context? = null
) {
    private val prefs = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _profiles = MutableStateFlow<List<DomainSpeedProfile>>(loadProfiles())
    val profiles: StateFlow<List<DomainSpeedProfile>> = _profiles.asStateFlow()

    fun extractHost(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return runCatching {
            URI(url.trim()).host?.lowercase()?.removePrefix("www.")
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    fun recommendedConnections(url: String?, mode: EngineMode): Int? {
        if (mode == EngineMode.SINGLE) return 1
        val host = extractHost(url) ?: return null
        val profile = _profiles.value.firstOrNull { it.host == host } ?: return null
        if (!profile.acceptsRanges) return 1
        return profile.optimalConnections.coerceIn(1, mode.maxCap)
    }

    fun recordResult(
        url: String?,
        connectionsUsed: Int,
        peakSpeedBps: Long,
        acceptsRanges: Boolean
    ) {
        val host = extractHost(url) ?: return
        if (peakSpeedBps <= 0L) return
        val current = _profiles.value.toMutableList()
        val idx = current.indexOfFirst { it.host == host }
        val now = System.currentTimeMillis()
        val next = if (idx >= 0) {
            val prev = current[idx]
            val better = peakSpeedBps >= prev.bestSpeedBps
            prev.copy(
                optimalConnections = if (better) connectionsUsed.coerceIn(1, 64) else prev.optimalConnections,
                bestSpeedBps = maxOf(prev.bestSpeedBps, peakSpeedBps),
                acceptsRanges = acceptsRanges,
                sampleCount = prev.sampleCount + 1,
                lastUpdatedMs = now
            )
        } else {
            DomainSpeedProfile(
                host = host,
                optimalConnections = connectionsUsed.coerceIn(1, 64),
                bestSpeedBps = peakSpeedBps,
                acceptsRanges = acceptsRanges,
                sampleCount = 1,
                lastUpdatedMs = now
            )
        }
        if (idx >= 0) current[idx] = next else current.add(0, next)
        val trimmed = current.sortedByDescending { it.lastUpdatedMs }.take(40)
        _profiles.value = trimmed
        persistProfiles(trimmed)
    }

    fun clearAll() {
        _profiles.value = emptyList()
        prefs?.edit()?.remove(KEY_PROFILES)?.apply()
    }

    private fun loadProfiles(): List<DomainSpeedProfile> {
        val raw = prefs?.getString(KEY_PROFILES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val host = o.optString("host").trim()
                    if (host.isEmpty()) continue
                    add(
                        DomainSpeedProfile(
                            host = host,
                            optimalConnections = o.optInt("optimalConnections", 16).coerceIn(1, 64),
                            bestSpeedBps = o.optLong("bestSpeedBps", 0L),
                            acceptsRanges = o.optBoolean("acceptsRanges", true),
                            sampleCount = o.optInt("sampleCount", 1),
                            lastUpdatedMs = o.optLong("lastUpdatedMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun persistProfiles(list: List<DomainSpeedProfile>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(
                JSONObject()
                    .put("host", p.host)
                    .put("optimalConnections", p.optimalConnections)
                    .put("bestSpeedBps", p.bestSpeedBps)
                    .put("acceptsRanges", p.acceptsRanges)
                    .put("sampleCount", p.sampleCount)
                    .put("lastUpdatedMs", p.lastUpdatedMs)
            )
        }
        prefs?.edit()?.putString(KEY_PROFILES, arr.toString())?.apply()
    }

    companion object {
        private const val PREFS_NAME = "velocityx_domain_speed_memory"
        private const val KEY_PROFILES = "profiles_json"
    }
}
