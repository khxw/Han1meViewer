package com.yenaly.han1meviewer.logic.network.interceptor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CloudflareChallengeDetectorTest {

    @Test
    fun detectsExplicitMitigatedHeader() {
        assertEquals(
            "cf-mitigated=challenge",
            CloudflareChallengeDetector.detect(
                code = 503,
                cfMitigated = "challenge",
                body = "",
            ),
        )
    }

    @Test
    fun detectsLegacyJustAMomentPage() {
        assertEquals(
            "body:just a moment",
            CloudflareChallengeDetector.detect(
                code = 403,
                cfMitigated = null,
                body = "<title>Just a moment...</title>",
            ),
        )
    }

    @Test
    fun detectsNewManagedChallengePage() {
        assertEquals(
            "body:verifying you are human",
            CloudflareChallengeDetector.detect(
                code = 403,
                cfMitigated = null,
                body = "<title>Verifying you are human</title>",
            ),
        )
    }

    @Test
    fun detectsChallengeScriptMarker() {
        assertEquals(
            "body:window._cf_chl_opt",
            CloudflareChallengeDetector.detect(
                code = 503,
                cfMitigated = null,
                body = "<script>window._cf_chl_opt = {}</script>",
            ),
        )
    }

    @Test
    fun doesNotTreatNormalSite403AsChallenge() {
        assertNull(
            CloudflareChallengeDetector.detect(
                code = 403,
                cfMitigated = null,
                body = "<title>Forbidden</title><h1>Access denied</h1>",
            ),
        )
    }

    @Test
    fun doesNotClassifySuccessfulResponseByNameAlone() {
        assertNull(
            CloudflareChallengeDetector.detect(
                code = 200,
                cfMitigated = null,
                body = "<html>Just a moment in the story</html>",
            ),
        )
    }
}
