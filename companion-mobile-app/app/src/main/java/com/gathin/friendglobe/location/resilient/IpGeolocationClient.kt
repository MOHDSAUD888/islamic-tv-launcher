package com.gathin.friendglobe.location.resilient

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

interface IpGeolocationClient {
    suspend fun fetchEstimate(): LocationSnapshot?
}

/**
 * BigDataCloud client-side IP geolocation fallback using `HttpURLConnection`
 * (matching the existing app networking style with no extra HTTP library).
 *
 * Calls `GET https://api.bigdatacloud.net/data/reverse-geocode-client?localityLanguage=en`
 * with NO coordinates, a 5 s timeout, a 30-minute cache, and no retry loop.
 */
class BigDataCloudIpClient(
    private val cacheRead: () -> LocationSnapshot?,
    private val cacheWrite: (LocationSnapshot) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val cacheMaxAgeMillis: Long = DEFAULT_CACHE_AGE_MS,
    private val timeoutMillis: Int = TIMEOUT_MS,
    private val httpGet: (url: String, connectTimeoutMs: Int, readTimeoutMs: Int) -> String? = ::defaultHttpGet
) : IpGeolocationClient {

    private val fetchMutex = Mutex()

    override suspend fun fetchEstimate(): LocationSnapshot? = fetchMutex.withLock {
        val nowBefore = clock()
        cachedIfFresh(nowBefore)?.let { return@withLock it }

        val rawBody = withContext(Dispatchers.IO) {
            try {
                httpGet(ENDPOINT_URL, timeoutMillis, timeoutMillis)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                null
            }
        } ?: return@withLock null

        val parsed = parseResponse(rawBody, clock()) ?: return@withLock null
        runCatching { cacheWrite(parsed) }
        parsed
    }

    private fun cachedIfFresh(nowMillis: Long): LocationSnapshot? {
        val cached = runCatching { cacheRead() }.getOrNull() ?: return null
        if (!LocationResolver.hasValidCoordinates(cached.latitude, cached.longitude)) return null
        if (cached.timestampMillis <= 0L) return null
        val ageMillis = nowMillis - cached.timestampMillis
        if (ageMillis !in 0L..cacheMaxAgeMillis) return null
        return cached.copy(
            source = LocationSource.IP_ESTIMATE,
            accuracyMeters = null
        )
    }

    companion object {
        const val ENDPOINT_URL =
            "https://api.bigdatacloud.net/data/reverse-geocode-client?localityLanguage=en"
        const val TIMEOUT_MS = 5_000
        const val DEFAULT_CACHE_AGE_MS = LocationResolver.DEFAULT_MAX_IP_AGE_MS
        private const val MAX_RESPONSE_BYTES = 64 * 1024

        internal fun parseResponse(rawJson: String, nowMillis: Long): LocationSnapshot? {
            if (rawJson.isBlank()) return null
            val fields = parseTopLevelJsonObject(rawJson) ?: return null
            val lat = fields["latitude"] as? Double ?: return null
            val lng = fields["longitude"] as? Double ?: return null
            if (!LocationResolver.hasValidCoordinates(lat, lng)) return null

            val city = (fields["city"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                ?: (fields["locality"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val countryCode = (fields["countryCode"] as? String)?.trim()?.takeIf { it.isNotEmpty() }

            return LocationSnapshot(
                latitude = lat,
                longitude = lng,
                accuracyMeters = null,
                source = LocationSource.IP_ESTIMATE,
                timestampMillis = nowMillis,
                city = city,
                countryCode = countryCode
            )
        }

        private fun defaultHttpGet(
            url: String,
            connectTimeoutMs: Int,
            readTimeoutMs: Int
        ): String? {
            val conn = (URL(url).openConnection() as? HttpURLConnection) ?: return null
            conn.apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                useCaches = false
                setRequestProperty("Accept", "application/json")
            }
            return try {
                if (conn.responseCode !in 200..299) return null
                readLimitedUtf8(conn.inputStream, MAX_RESPONSE_BYTES)
            } finally {
                conn.disconnect()
            }
        }

        private fun readLimitedUtf8(input: java.io.InputStream, maxBytes: Int): String? {
            input.use { stream ->
                val buffer = ByteArray(4 * 1024)
                val out = ByteArrayOutputStream()
                var total = 0
                while (true) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) return null
                    out.write(buffer, 0, read)
                }
                return out.toString(Charsets.UTF_8.name())
            }
        }

        /**
         * Minimal pure-Kotlin top-level JSON object parser so response parsing can be unit-tested
         * in plain JUnit without Android's stubbed `org.json` package.
         *
         * Only retains top-level numeric (`Double`) and string (`String`) values; nested objects
         * and arrays are skipped so nested keys cannot shadow missing top-level coordinates.
         */
        private fun parseTopLevelJsonObject(raw: String): Map<String, Any>? {
            val parser = TopLevelJsonParser(raw)
            return parser.parseRootObject()
        }

        private class TopLevelJsonParser(private val s: String) {
            private var i = 0

            fun parseRootObject(): Map<String, Any>? {
                val obj = parseObject() ?: return null
                skipWs()
                return if (i == s.length) obj else null
            }

            private fun parseObject(): Map<String, Any>? {
                skipWs()
                if (!consume('{')) return null
                val out = HashMap<String, Any>()
                skipWs()
                if (consume('}')) return out

                while (true) {
                    skipWs()
                    val key = parseString() ?: return null
                    skipWs()
                    if (!consume(':')) return null
                    skipWs()
                    val value = parseTopLevelValue() ?: return null
                    if (value is Double || value is String) {
                        out[key] = value
                    }
                    skipWs()
                    when {
                        consume(',') -> continue
                        consume('}') -> return out
                        else -> return null
                    }
                }
            }

            private fun parseTopLevelValue(): Any? {
                if (i >= s.length) return null
                return when (s[i]) {
                    '"' -> parseString()
                    '{' -> if (skipComposite('{', '}')) Skipped else null
                    '[' -> if (skipComposite('[', ']')) Skipped else null
                    't' -> if (consumeLiteral("true")) Skipped else null
                    'f' -> if (consumeLiteral("false")) Skipped else null
                    'n' -> if (consumeLiteral("null")) Skipped else null
                    '-', in '0'..'9' -> parseNumber()
                    else -> null
                }
            }

            private fun parseString(): String? {
                if (!consume('"')) return null
                val sb = StringBuilder()
                while (i < s.length) {
                    val ch = s[i++]
                    when (ch) {
                        '"' -> return sb.toString()
                        '\\' -> {
                            if (i >= s.length) return null
                            when (val esc = s[i++]) {
                                '"', '\\', '/' -> sb.append(esc)
                                'b' -> sb.append('\b')
                                'f' -> sb.append('\u000C')
                                'n' -> sb.append('\n')
                                'r' -> sb.append('\r')
                                't' -> sb.append('\t')
                                'u' -> {
                                    if (i + 4 > s.length) return null
                                    val hex = s.substring(i, i + 4)
                                    val code = hex.toIntOrNull(16) ?: return null
                                    sb.append(code.toChar())
                                    i += 4
                                }
                                else -> return null
                            }
                        }
                        else -> if (ch.code < 0x20) return null else sb.append(ch)
                    }
                }
                return null
            }

            private fun parseNumber(): Double? {
                val start = i
                if (i < s.length && s[i] == '-') i++
                if (i >= s.length || !s[i].isDigit()) return null
                if (s[i] == '0') {
                    i++
                } else {
                    while (i < s.length && s[i].isDigit()) i++
                }
                if (i < s.length && s[i] == '.') {
                    i++
                    if (i >= s.length || !s[i].isDigit()) return null
                    while (i < s.length && s[i].isDigit()) i++
                }
                if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                    i++
                    if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                    if (i >= s.length || !s[i].isDigit()) return null
                    while (i < s.length && s[i].isDigit()) i++
                }
                return s.substring(start, i).toDoubleOrNull()?.takeIf { it.isFinite() }
            }

            private fun skipComposite(open: Char, close: Char): Boolean {
                if (!consume(open)) return false
                var depth = 1
                while (i < s.length && depth > 0) {
                    val ch = s[i]
                    when (ch) {
                        '"' -> if (parseString() == null) return false
                        open -> {
                            depth++
                            i++
                        }
                        close -> {
                            depth--
                            i++
                        }
                        else -> i++
                    }
                }
                return depth == 0
            }

            private fun consumeLiteral(literal: String): Boolean {
                if (!s.startsWith(literal, i)) return false
                i += literal.length
                return true
            }

            private fun consume(ch: Char): Boolean {
                if (i < s.length && s[i] == ch) {
                    i++
                    return true
                }
                return false
            }

            private fun skipWs() {
                while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\r' || s[i] == '\n')) {
                    i++
                }
            }

            private data object Skipped
        }
    }
}
