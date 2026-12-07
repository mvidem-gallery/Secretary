package com.notifilter.ui.settings

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * True for a plain `http://` server URL that the platform will refuse: `res/xml/network_security_config.xml` allows
 * cleartext only under `ts.net` (Tailscale MagicDNS). Keep the two in step. Input without a scheme is sent as https.
 */
fun needsCleartextHint(raw: String): Boolean {
    val url = raw.trim().toHttpUrlOrNull() ?: return false
    return !url.isHttps && !url.host.removeSuffix(".").endsWith(".ts.net")
}
