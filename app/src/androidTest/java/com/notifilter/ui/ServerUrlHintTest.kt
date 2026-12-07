package com.notifilter.ui

import android.security.NetworkSecurityPolicy
import com.notifilter.ui.settings.needsCleartextHint
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerUrlHintTest {
    private fun assertHint(vararg urls: String) = urls.forEach { assertTrue(it, needsCleartextHint(it)) }

    private fun assertNoHint(vararg urls: String) = urls.forEach { assertFalse(it, needsCleartextHint(it)) }

    @Test
    fun plainHttpOutsideTailscaleGetsTheHint() = assertHint(
        "http://192.168.1.10:8080",
        "http://100.64.0.1:8080",
        "http://server.example.com",
        "http://pc",
        "  HTTP://Server.Example.com/v1 ",
        "http://pc.ts.net.example.com",
        "http://evilts.net",
        "http://pc.ts.net@example.com",
    )

    @Test
    fun magicDnsNamesMayUsePlainHttp() = assertNoHint(
        "http://pc.tail1234.ts.net:8080",
        "http://PC.Tail1234.TS.NET:8080/v1/",
        "http://pc.tail1234.ts.net.",
    )

    @Test
    fun httpsAndUnfinishedInputAreLeftAlone() = assertNoHint(
        "https://server.example.com",
        "https://192.168.1.10:8080",
        "server.example.com",
        "",
        "http://",
    )

    @Test
    fun platformAllowsCleartextOnlyForTsNet() {
        val policy = NetworkSecurityPolicy.getInstance()
        assertTrue(policy.isCleartextTrafficPermitted("pc.tail1234.ts.net"))
        assertFalse(policy.isCleartextTrafficPermitted("server.example.com"))
        assertFalse(policy.isCleartextTrafficPermitted("192.168.1.10"))
        assertFalse(policy.isCleartextTrafficPermitted)
    }
}
