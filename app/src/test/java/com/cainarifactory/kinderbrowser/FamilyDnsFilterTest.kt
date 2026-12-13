package com.cainarifactory.kinderbrowser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilyDnsFilterTest {
    @Test
    fun blocksDangerousInstallersAndScripts() {
        listOf(
            "https://example.org/app.apk",
            "https://example.org/archive.XAPK?token=1",
            "https://example.org/setup.exe#download",
            "https://example.org/package.msi",
            "https://example.org/run.bat",
            "https://example.org/script.sh"
        ).forEach { assertTrue("Expected dangerous download: $it", FamilyDnsFilter.isDangerousDownload(it)) }
    }

    @Test
    fun allowsOrdinaryWebDocuments() {
        listOf(
            "https://example.org/",
            "https://example.org/page.html",
            "https://example.org/image.png?download=app.apk",
            "https://example.org/app.apk.txt"
        ).forEach { assertFalse("Unexpectedly blocked: $it", FamilyDnsFilter.isDangerousDownload(it)) }
    }

    @Test
    fun familyResolversUseHttpsDoHEndpoints() {
        DnsProvider.entries.filter { it != DnsProvider.NONE }.forEach { provider ->
            assertTrue(provider.dohUrl.startsWith("https://"))
            assertTrue(provider.dohUrl.endsWith("/dns-query"))
        }
        assertTrue(DnsProvider.NONE.dohUrl.isEmpty())
    }
}
