package com.exaapk.app.ui.thread

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadLinksTest {

    @Test
    fun `web links with a host are opened`() {
        assertTrue(isWebLink("https://exa.ai/search?q=1#top"))
        assertTrue(isWebLink("http://example.com"))
        assertTrue(isWebLink("HTTPS://Example.com/Path"))
        assertTrue(isWebLink("  https://user@example.com:8443/a  "))
    }

    @Test
    fun `other schemes and host-less links are refused`() {
        assertFalse(isWebLink("file:///sdcard/a.pdf"))
        assertFalse(isWebLink("intent://scan/#Intent;scheme=zxing;end"))
        assertFalse(isWebLink("tel:+15551234567"))
        assertFalse(isWebLink("javascript:alert(1)"))
        assertFalse(isWebLink("market://details?id=com.example"))
        assertFalse(isWebLink(""))
        assertFalse(isWebLink("https:///nohost"))
        assertFalse(isWebLink("https:example.com"))
        assertFalse(isWebLink("https://:443/path"))
        assertFalse(isWebLink("exa-citation:1"))
    }
}
