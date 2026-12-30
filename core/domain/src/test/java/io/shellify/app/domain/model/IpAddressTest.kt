package io.shellify.app.domain.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IpAddressTest {

    @Test
    fun `recognizes IPv4 and IPv6 literals`() {
        listOf("192.168.1.5", "[::1]", "2001:db8::1").forEach {
            assertTrue("$it should be an IP address", IpAddress.isIpAddress(it))
        }
    }

    @Test
    fun `rejects hostnames and malformed IPv4 literals`() {
        listOf("example.com", "256.1.1.1", "192.168.01.5", "1.2.3").forEach {
            assertFalse("$it should not be an IP address", IpAddress.isIpAddress(it))
        }
    }
}
