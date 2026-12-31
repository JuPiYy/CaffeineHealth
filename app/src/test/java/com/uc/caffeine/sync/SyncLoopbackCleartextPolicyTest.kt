package com.uc.caffeine.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Regression coverage for the loopback cleartext policy: the sync client accepts plain HTTP
 * only for [SyncHttpClient.LOOPBACK_HOSTS], and the OS-level policy must permit cleartext to
 * exactly those hosts in debug builds (emulator alias 10.0.2.2 included) while release builds
 * keep the platform default of denying all cleartext traffic.
 *
 * Reads the checked-in XML/manifests like ServingUnitsTest reads src/main/assets, so the
 * client allowlist and the debug network security config cannot drift apart silently.
 */
class SyncLoopbackCleartextPolicyTest {

    private fun parseXml(path: String) =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(path))

    private fun Element.attr(name: String): String? =
        if (hasAttribute(name)) getAttribute(name) else null

    private fun Element.androidAttr(name: String): String? = attr("android:$name")

    private fun applicationElement(path: String): Element =
        parseXml(path).getElementsByTagName("application").item(0) as Element

    @Test
    fun debugConfigPermitsCleartextForExactlyTheClientLoopbackHosts() {
        val root = parseXml("src/debug/res/xml/network_security_config.xml").documentElement
        assertEquals("network-security-config", root.tagName)

        // Non-loopback traffic keeps cleartext denied even in debug builds.
        val baseConfigs = root.getElementsByTagName("base-config")
        assertEquals(1, baseConfigs.length)
        assertEquals("false", (baseConfigs.item(0) as Element).attr("cleartextTrafficPermitted"))

        // Exactly one domain-config opens cleartext, and only for the client's loopback set.
        val permitting = mutableListOf<Element>()
        val domainConfigs = root.getElementsByTagName("domain-config")
        for (i in 0 until domainConfigs.length) {
            val config = domainConfigs.item(i) as Element
            if (config.attr("cleartextTrafficPermitted") == "true") permitting += config
        }
        assertEquals("expected exactly one cleartext-permitting domain-config", 1, permitting.size)

        val domains = permitting[0].getElementsByTagName("domain")
        val hosts = mutableSetOf<String>()
        for (i in 0 until domains.length) {
            val domain = domains.item(i) as Element
            assertEquals("false", domain.attr("includeSubdomains"))
            hosts += domain.textContent.trim().lowercase()
        }
        assertEquals(SyncHttpClient.LOOPBACK_HOSTS, hosts)
    }

    @Test
    fun debugManifestScopesTheConfigToDebugBuilds() {
        val app = applicationElement("src/debug/AndroidManifest.xml")
        assertEquals("@xml/network_security_config", app.androidAttr("networkSecurityConfig"))
        assertFalse(app.hasAttribute("android:usesCleartextTraffic"))
    }

    @Test
    fun sharedManifestsKeepPlatformDefaultCleartextDeny() {
        // No usesCleartextTraffic and no networkSecurityConfig in the manifests every variant
        // shares: release builds therefore keep the targetSdk >= 28 default that denies all
        // cleartext traffic, for loopback and non-loopback hosts alike.
        for (manifest in listOf("src/main/AndroidManifest.xml", "src/play/AndroidManifest.xml")) {
            val app = applicationElement(manifest)
            assertFalse("$manifest must not set usesCleartextTraffic",
                app.hasAttribute("android:usesCleartextTraffic"))
            assertFalse("$manifest must not reference a network security config",
                app.hasAttribute("android:networkSecurityConfig"))
        }
    }
}
