package io.github.codemastervy.hatv

import java.net.URLEncoder

object Urls {
    private val BASE = Regex("""^(https?)://(?:[^/?#@]*@)?(\[[0-9a-f:.]+]|[^/?#:@\[\]\s]+)(?::(\d{1,5}))?(?:[/?#].*)?$""", RegexOption.IGNORE_CASE)

    /**
     * Just scheme, host and port, from whatever was typed or pasted: "192.168.1.5" becomes
     * "http://192.168.1.5:8123" and a dashboard's full address loses its path.
     */
    fun normalizeBase(url: String): String {
        val u = url.trim()
        if (u.isEmpty()) return ""
        val typed = if ("://" in u) u else {
            val hasPort = Regex(""":\d{1,5}(?:[/?#].*)?$""").containsMatchIn(u)
            val end = u.indexOfFirst { it in "/?#" }.let { if (it < 0) u.length else it }
            "http://" + if (hasPort) u else u.substring(0, end) + ":8123"
        }
        val (scheme, host, port) = BASE.find(typed)?.destructured ?: return u.trimEnd('/')
        return scheme.lowercase() + "://" + host.lowercase() + if (port.isEmpty()) "" else ":$port"
    }

    fun sameOrigin(a: String?, b: String): Boolean {
        fun parts(url: String) = BASE.find(url.trim())?.destructured?.let { (scheme, host, port) ->
            Triple(scheme.lowercase(), host.lowercase(), port.toIntOrNull() ?: if (scheme.equals("https", true)) 443 else 80)
        }
        val origin = parts(a ?: return false) ?: return false
        return origin == parts(b)
    }

    fun join(base: String, path: String): String {
        val p = path.trim()
        return when {
            p.isEmpty() -> base
            p.startsWith("/") -> base + p
            else -> "$base/$p"
        }
    }

    fun webSocket(base: String): String {
        val b = normalizeBase(base)
        val ws = when {
            b.startsWith("https://", ignoreCase = true) -> "wss://" + b.substring(8)
            b.startsWith("http://", ignoreCase = true) -> "ws://" + b.substring(7)
            else -> b
        }
        return "$ws/api/websocket"
    }

    fun cameraStream(base: String, entityId: String, accessToken: String): String =
        "$base/api/camera_proxy_stream/$entityId?token=" + URLEncoder.encode(accessToken, "UTF-8")

    fun isLoginPage(url: String?): Boolean = url?.contains("/auth/authorize") == true

    fun host(url: String): String? = BASE.find(url.trim())?.groupValues?.get(2)

    fun isValidBase(url: String): Boolean {
        val u = url.trim().lowercase()
        return (u.startsWith("http://") || u.startsWith("https://")) && host(url) != null
    }

    fun isCleartext(url: String): Boolean = url.trim().lowercase().startsWith("http://")
}

object EntityIds {
    private val ID = Regex("""[a-z0-9_]+\.[a-z0-9_]+""")
    fun split(text: String): List<String> = text.split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    fun isValid(id: String): Boolean = ID.matches(id)
}
