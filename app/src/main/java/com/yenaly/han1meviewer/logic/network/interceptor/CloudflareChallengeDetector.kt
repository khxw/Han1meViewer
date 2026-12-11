package com.yenaly.han1meviewer.logic.network.interceptor

import java.util.Locale

internal object CloudflareChallengeDetector {

    private val challengeStatusCodes = setOf(403, 429, 503)

    private val challengeBodyMarkers = listOf(
        "just a moment",
        "verifying you are human",
        "enable javascript and cookies to continue",
        "checking your browser before accessing",
        "challenge-platform",
        "window._cf_chl_opt",
        "_cf_chl_opt",
        "cf-chl-",
        "cf-browser-verification",
    )

    fun mayContainChallengeBody(code: Int): Boolean = code in challengeStatusCodes

    /**
     * @return 命中的挑战特征；若不是 Cloudflare challenge，则返回 null。
     */
    fun detect(
        code: Int,
        cfMitigated: String?,
        body: String,
    ): String? {
        if (cfMitigated.equals("challenge", ignoreCase = true)) {
            return "cf-mitigated=challenge"
        }
        if (code !in challengeStatusCodes) return null

        val normalizedBody = body.lowercase(Locale.ROOT)
        val marker = challengeBodyMarkers.firstOrNull(normalizedBody::contains) ?: return null
        return "body:$marker"
    }
}
