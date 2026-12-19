package com.smhasnan.openvpn.config

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Bounded HTTPS-only subscription downloader.
 *
 * Redirects, URL credentials, IP-literal hosts and non-public DNS results are
 * rejected. No cookies, ambient credentials, or persisted response cache are used.
 */
object SubscriptionFetcher {
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val USER_AGENT = "VANTIS-Subscription-Importer"

    suspend fun fetch(rawUrl: String): String = withContext(Dispatchers.IO) {
        val uri = validateUrl(rawUrl)
        val host = checkNotNull(uri.host)
        val addresses = InetAddress.getAllByName(host)
        require(addresses.isNotEmpty() && addresses.all(::isPublicAddress)) {
            "Subscription host resolves to a non-public network address."
        }

        val connection = (URL(uri.toASCIIString()).openConnection() as? HttpURLConnection)
            ?: throw IllegalArgumentException("Unsupported subscription connection.")
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.useCaches = false
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", "text/plain, application/octet-stream")
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Cache-Control", "no-store")
            connection.connect()

            val status = connection.responseCode
            require(status in 200..299) {
                if (status in 300..399) "Subscription redirects are not accepted."
                else "Subscription server returned HTTP $status."
            }
            val declaredLength = connection.getHeaderFieldLong("Content-Length", -1L)
            require(declaredLength <= ImportFilePolicy.MAX_FILE_BYTES) {
                "The subscription file is too large."
            }

            val bytes = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= ImportFilePolicy.MAX_FILE_BYTES) {
                        "The subscription file is too large."
                    }
                    bytes.write(buffer, 0, count)
                }
            }
            val decoded = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes.toByteArray()))
                .toString()
            require(decoded.isNotBlank()) { "The subscription response is empty." }
            decoded
        } finally {
            connection.disconnect()
        }
    }

    internal fun validateUrl(rawUrl: String): URI {
        require(rawUrl.length <= 4096) { "Subscription URL is too long." }
        val uri = try {
            URI(rawUrl.trim())
        } catch (_: Exception) {
            throw IllegalArgumentException("Subscription URL is malformed.")
        }
        require(uri.scheme.equals("https", ignoreCase = true)) {
            "Subscription URLs must use HTTPS."
        }
        require(uri.rawUserInfo.isNullOrEmpty()) {
            "Subscription URLs must not contain embedded credentials."
        }
        require(uri.host.isNullOrBlank().not()) { "Subscription URL has no valid host." }
        require(uri.port == -1 || uri.port in 1..65535) { "Subscription URL port is invalid." }
        require(uri.rawFragment.isNullOrEmpty()) { "Subscription URL fragments are not accepted." }
        require(!isIpLiteral(uri.host)) { "Subscription URL must use a DNS hostname, not an IP literal." }
        return uri
    }

    private fun isIpLiteral(host: String): Boolean =
        host.startsWith("[") || host.matches(Regex("(?i)(?:[0-9]{1,3}\\.){3}[0-9]{1,3}")) ||
            host.contains(':')

    private fun isPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress ||
            address.isLinkLocalAddress || address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) return false

        val bytes = address.address.map { it.toInt() and 0xff }
        if (bytes.size == 4) {
            val a = bytes[0]
            val b = bytes[1]
            val c = bytes[2]
            return when {
                a == 0 || a == 10 || a == 127 || a >= 224 -> false
                a == 100 && b in 64..127 -> false
                a == 169 && b == 254 -> false
                a == 172 && b in 16..31 -> false
                a == 192 && b == 168 -> false
                a == 192 && b == 0 && c == 0 -> false
                a == 192 && b == 0 && c == 2 -> false
                a == 198 && b in 18..19 -> false
                a == 198 && b == 51 && c == 100 -> false
                a == 203 && b == 0 && c == 113 -> false
                else -> true
            }
        }

        // Only globally allocated unicast IPv6 (2000::/3) is accepted.
        if (bytes.size == 16 && (bytes[0] and 0xe0) != 0x20) return false
        // Documentation prefix 2001:db8::/32 is not globally routable.
        if (bytes.size == 16 && bytes[0] == 0x20 && bytes[1] == 0x01 &&
            bytes[2] == 0x0d && bytes[3] == 0xb8
        ) return false
        return bytes.size == 16
    }
}
