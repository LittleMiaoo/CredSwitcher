package io.github.littlemiaoo.passkeyswitch.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

class ReleaseCheckTest {
    private val url = "https://github.com/example/app/releases/tag/v1.1"

    @Test fun comparesNumericSegmentsAndTreatsMissingSegmentsAsZero() {
        assertEquals(0, compareReleaseVersion("v1.0.0", "1.0"))
        assertEquals(0, compareReleaseVersion("1.0", "1.0.0"))
        assertTrue(requireNotNull(compareReleaseVersion("v1.1", "1.0")) > 0)
        assertTrue(requireNotNull(compareReleaseVersion("1.9", "1.10")) < 0)
        assertTrue(requireNotNull(compareReleaseVersion("1.0.1", "1.0")) > 0)
        assertTrue(requireNotNull(compareReleaseVersion("v99999999999999999999", "1.0")) > 0)
        assertNull(compareReleaseVersion("v1.0-beta", "1.0"))
        assertNull(compareReleaseVersion("v1..1", "1.0"))
        assertNull(compareReleaseVersion("v1.1", "1.0-debug"))
    }

    @Test fun successfulResponsesReturnCurrentOrAvailableUsingTheBuildVersion() {
        assertEquals(UpdateResult.Available("v1.1", url), interpret(ReleaseResponse(200, release = ReleaseFields("v1.1", url))))
        assertEquals(UpdateResult.Current, interpret(ReleaseResponse(200, release = ReleaseFields("v1.0.0", url))))
        assertEquals(UpdateResult.Current, interpret(ReleaseResponse(200, release = ReleaseFields("0.9", url))))
    }

    @Test fun mapsHttpErrorsAndOnlyTreats403AsRateLimitedWithTheRelevantHeader() {
        assertEquals(UpdateResult.NotFound, interpret(ReleaseResponse(404)))
        assertEquals(UpdateResult.RateLimited, interpret(ReleaseResponse(429)))
        assertEquals(UpdateResult.RateLimited, interpret(ReleaseResponse(403, remaining = "0")))
        assertEquals(UpdateResult.RateLimited, interpret(ReleaseResponse(403, retryAfter = "10")))
        assertEquals(UpdateResult.HttpError(403), interpret(ReleaseResponse(403, remaining = "1")))
        assertEquals(UpdateResult.HttpError(503), interpret(ReleaseResponse(503)))
    }

    // DNS 查询可能抛 SecurityException 而不是 IOException
    @Test fun deniedNetworkAccessIsReportedAsOffline() =
        assertEquals(UpdateResult.Offline, interpretReleaseResponse("1.0") { throw SecurityException("Permission denied") })

    @Test fun distinguishesNetworkAndInvalidContentFailures() {
        assertEquals(UpdateResult.Offline, interpretReleaseResponse("1.0") { throw SocketTimeoutException() })
        assertEquals(UpdateResult.InvalidResponse, interpret(ReleaseResponse(200)))
        assertEquals(UpdateResult.InvalidResponse, interpret(ReleaseResponse(200, release = ReleaseFields(null, url))))
        assertEquals(UpdateResult.InvalidResponse, interpret(ReleaseResponse(200, release = ReleaseFields("v1.1", null))))
        assertEquals(UpdateResult.InvalidResponse, interpret(ReleaseResponse(200, release = ReleaseFields("v1.1", "bad-url"))))
        assertEquals(UpdateResult.InvalidVersion, interpret(ReleaseResponse(200, release = ReleaseFields("v1.0-beta", url))))
    }

    private fun interpret(response: ReleaseResponse) = interpretReleaseResponse("1.0") { response }
}
