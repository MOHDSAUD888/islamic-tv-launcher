package com.gathin.friendglobe

import com.gathin.friendglobe.location.resilient.BigDataCloudIpClient
import com.gathin.friendglobe.location.resilient.LocationSnapshot
import com.gathin.friendglobe.location.resilient.LocationSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BigDataCloudIpClientTest {

    private var nowMillis = 1_700_000_000_000L

    @Test
    fun parseValidResponseForcesNullAccuracyAndIpSource() {
        val raw = """
            {
              "latitude": 28.6139,
              "longitude": 77.2090,
              "city": "New Delhi",
              "locality": "Central Delhi",
              "countryCode": "IN",
              "localityInfo": { "administrative": [{ "name": "Delhi" }] }
            }
        """.trimIndent()

        val parsed = BigDataCloudIpClient.parseResponse(raw, nowMillis)

        assertNotNull(parsed)
        assertEquals(28.6139, parsed!!.latitude, 0.0)
        assertEquals(77.2090, parsed.longitude, 0.0)
        assertNull(parsed.accuracyMeters)
        assertEquals(LocationSource.IP_ESTIMATE, parsed.source)
        assertEquals(nowMillis, parsed.timestampMillis)
        assertEquals("New Delhi", parsed.city)
        assertEquals("IN", parsed.countryCode)
    }

    @Test
    fun parseFallsBackToLocalityAndHandlesEscapedUnicode() {
        val raw = """
            {
              "latitude": 48.8566,
              "longitude": 2.3522,
              "city": "",
              "locality": "Montmartre \"Paris\" \u00E9",
              "countryCode": "FR"
            }
        """.trimIndent()

        val parsed = BigDataCloudIpClient.parseResponse(raw, nowMillis)

        assertNotNull(parsed)
        assertEquals("Montmartre \"Paris\" \u00E9", parsed!!.city)
        assertEquals("FR", parsed.countryCode)
        assertNull(parsed.accuracyMeters)
    }

    @Test
    fun parseRejectsMissingInvalidOrNestedOnlyCoordinates() {
        val missingLng = """{"latitude": 28.6, "city": "Delhi"}"""
        val stringCoords = """{"latitude": "28.6", "longitude": "77.2"}"""
        val nullCoords = """{"latitude": null, "longitude": 77.2}"""
        val outOfRange = """{"latitude": -91.0, "longitude": 77.2}"""
        val nestedOnly = """
            {
              "city": "Delhi",
              "localityInfo": { "latitude": 28.6, "longitude": 77.2 }
            }
        """.trimIndent()

        assertNull(BigDataCloudIpClient.parseResponse(missingLng, nowMillis))
        assertNull(BigDataCloudIpClient.parseResponse(stringCoords, nowMillis))
        assertNull(BigDataCloudIpClient.parseResponse(nullCoords, nowMillis))
        assertNull(BigDataCloudIpClient.parseResponse(outOfRange, nowMillis))
        assertNull(BigDataCloudIpClient.parseResponse(nestedOnly, nowMillis))
        assertNull(BigDataCloudIpClient.parseResponse("""{"latitude": 28.6, "longitude": 77.2} garbage""", nowMillis))
        assertNull(BigDataCloudIpClient.parseResponse("not-json", nowMillis))
        assertNull(BigDataCloudIpClient.parseResponse("", nowMillis))
    }

    @Test
    fun fetchUsesCacheWithin30MinutesAndCallsEndpointWithoutCoordinatesWhenExpired() = runBlocking {
        var cached: LocationSnapshot? = null
        val requestedUrls = mutableListOf<String>()
        val requestedTimeouts = mutableListOf<Pair<Int, Int>>()

        val client = BigDataCloudIpClient(
            cacheRead = { cached },
            cacheWrite = { cached = it },
            clock = { nowMillis },
            httpGet = { url, connectMs, readMs ->
                requestedUrls.add(url)
                requestedTimeouts.add(connectMs to readMs)
                """{"latitude": 12.9716, "longitude": 77.5946, "city": "Bengaluru", "countryCode": "IN"}"""
            }
        )

        val first = client.fetchEstimate()
        assertNotNull(first)
        assertEquals(1, requestedUrls.size)
        assertEquals(BigDataCloudIpClient.ENDPOINT_URL, requestedUrls[0])
        assertEquals(5_000 to 5_000, requestedTimeouts[0])
        assertNull(first!!.accuracyMeters)

        // Advance 30 minutes exactly -> still cached, no HTTP request.
        nowMillis += BigDataCloudIpClient.DEFAULT_CACHE_AGE_MS
        val second = client.fetchEstimate()
        assertEquals(first, second)
        assertEquals(1, requestedUrls.size)

        // Advance 1 ms past 30 minutes -> single new HTTP request.
        nowMillis += 1L
        val third = client.fetchEstimate()
        assertNotNull(third)
        assertEquals(2, requestedUrls.size)
        assertEquals(nowMillis, third!!.timestampMillis)
    }

    @Test
    fun fetchReturnsNullWithoutRetryOnErrorOrMissingFields() = runBlocking {
        var calls = 0
        var cached: LocationSnapshot? = null

        val failingClient = BigDataCloudIpClient(
            cacheRead = { cached },
            cacheWrite = { cached = it },
            clock = { nowMillis },
            httpGet = { _, _, _ ->
                calls++
                throw java.io.IOException("network down")
            }
        )
        assertNull(failingClient.fetchEstimate())
        assertEquals(1, calls)
        assertNull(cached)

        calls = 0
        val emptyPayloadClient = BigDataCloudIpClient(
            cacheRead = { cached },
            cacheWrite = { cached = it },
            clock = { nowMillis },
            httpGet = { _, _, _ ->
                calls++
                """{"city": "Unknown"}"""
            }
        )
        assertNull(emptyPayloadClient.fetchEstimate())
        assertEquals(1, calls)
        assertNull(cached)
    }

    @Test
    fun fetchNormalizesCorruptedCachedAccuracyToNull() = runBlocking {
        val corrupted = LocationSnapshot(
            latitude = 19.0760,
            longitude = 72.8777,
            accuracyMeters = 1234f,
            source = LocationSource.CACHED,
            timestampMillis = nowMillis - 10_000L,
            city = "Mumbai",
            countryCode = "IN"
        )
        var calls = 0
        val client = BigDataCloudIpClient(
            cacheRead = { corrupted },
            cacheWrite = {},
            clock = { nowMillis },
            httpGet = { _, _, _ ->
                calls++
                null
            }
        )

        val result = client.fetchEstimate()

        assertNotNull(result)
        assertEquals(0, calls)
        assertEquals(LocationSource.IP_ESTIMATE, result!!.source)
        assertNull(result.accuracyMeters)
    }
}
