package com.velocityx.app.core.browser

import java.net.URI

/**
 * Lightweight, zero-dependency domain blocker for the built-in browser.
 * Blocks common ad, tracker, and pop-up hosts with per-site allowlist support.
 */
object AdBlocker {

    private val blockedDomains: Set<String> = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "googletagservices.com",
        "pagead2.googlesyndication.com",
        "adnxs.com",
        "adsrvr.org",
        "advertising.com",
        "adform.net",
        "admob.com",
        "adcolony.com",
        "applovin.com",
        "unityads.unity3d.com",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "exoclick.com",
        "juicyads.com",
        "trafficjunky.net",
        "clickadu.com",
        "adsterra.com",
        "highperformanceformat.com",
        "hilltopads.net",
        "taboola.com",
        "outbrain.com",
        "mgid.com",
        "revcontent.com",
        "criteo.com",
        "criteo.net",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "casalemedia.com",
        "indexexchange.com",
        "bidswitch.net",
        "sharethrough.com",
        "triplelift.com",
        "smartadserver.com",
        "scorecardresearch.com",
        "quantserve.com",
        "moatads.com",
        "iasds01.com",
        "doubleverify.com",
        "hotjar.com",
        "crazyegg.com",
        "mouseflow.com",
        "mixpanel.com",
        "amplitude.com",
        "segment.io",
        "branch.io",
        "adjust.com",
        "appsflyer.com",
        "onesignal.com",
        "pushwoosh.com",
        "2mdn.net",
        "serving-sys.com",
        "media.net",
        "yieldmo.com",
        "zergnet.com"
    )

    private val blockedSubstrings: List<String> = listOf(
        "pagead/",
        "/ads/js/",
        "/adserver/",
        "pixel.facebook.com",
        "connect.facebook.net/signals",
        "analytics.tiktok.com"
    )

    fun extractHost(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return runCatching {
            URI(url.trim()).host?.lowercase()?.removePrefix("www.")
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    fun isSiteAllowlisted(pageUrl: String?, allowlist: Set<String>): Boolean {
        val host = extractHost(pageUrl) ?: return false
        return allowlist.any { allowed ->
            val clean = allowed.lowercase().removePrefix("www.")
            host == clean || host.endsWith(".$clean")
        }
    }

    fun shouldBlock(
        requestUrl: String?,
        pageUrl: String?,
        globalEnabled: Boolean,
        allowlist: Set<String>
    ): Boolean {
        if (!globalEnabled || requestUrl.isNullOrBlank()) return false
        if (isSiteAllowlisted(pageUrl, allowlist)) return false

        val lower = requestUrl.lowercase()
        val reqHost = extractHost(requestUrl) ?: return false
        if (matchesHost(reqHost)) return true
        return blockedSubstrings.any { lower.contains(it) }
    }

    private fun matchesHost(host: String): Boolean {
        var current = host
        while (true) {
            if (current in blockedDomains) return true
            val dot = current.indexOf('.')
            if (dot == -1) return false
            current = current.substring(dot + 1)
            if (!current.contains('.')) return false
        }
    }
}
