package com.mamercast.protocol

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class CastEndpoint(
    val host: String,
    val port: Int,
    val name: String,
)

/**
 * Reusable QR code URI contract shared by Android TV, Android Sender, and future iOS Sender.
 * Format: mamercast://connect?host=192.168.1.10&port=19500&name=MamerCast-TV
 */
object CastQrPayload {
    const val SCHEME = "mamercast"
    const val AUTHORITY = "connect"

    fun encode(host: String, port: Int, name: String): String {
        val encodedHost = URLEncoder.encode(host.trim(), StandardCharsets.UTF_8.name())
        val encodedName = URLEncoder.encode(name.trim(), StandardCharsets.UTF_8.name())
        return "$SCHEME://$AUTHORITY?host=$encodedHost&port=$port&name=$encodedName"
    }

    fun parse(raw: String): CastEndpoint? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals(SCHEME, ignoreCase = true) ||
            !uri.host.equals(AUTHORITY, ignoreCase = true)
        ) {
            return null
        }

        val query = uri.rawQuery ?: return null
        val params = query.split("&")
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null
                else {
                    val key = URLDecoder.decode(part.substring(0, idx), StandardCharsets.UTF_8.name())
                    val value = URLDecoder.decode(part.substring(idx + 1), StandardCharsets.UTF_8.name())
                    key to value
                }
            }
            .toMap()

        val host = params["host"]?.trim().orEmpty()
        val port = params["port"]?.toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) return null

        val name = params["name"]?.trim().takeIf { !it.isNullOrEmpty() } ?: host
        return CastEndpoint(host = host, port = port, name = name)
    }
}
