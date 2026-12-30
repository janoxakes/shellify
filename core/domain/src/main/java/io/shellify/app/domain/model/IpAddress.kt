package io.shellify.app.domain.model

import java.net.Inet6Address
import java.net.InetAddress

object IpAddress {

    fun isIpAddress(host: String): Boolean {
        val address = host.removePrefix("[").removeSuffix("]")
        if (isIpv4Address(address)) return true
        if (':' !in address || '%' in address) return false
        return runCatching { InetAddress.getByName(address) is Inet6Address }.getOrDefault(false)
    }

    private fun isIpv4Address(address: String): Boolean {
        val octets = address.split('.')
        return octets.size == 4 && octets.all { octet ->
            octet.isNotEmpty() &&
                (octet == "0" || octet.first() != '0') &&
                octet.toIntOrNull()?.let { it in 0..255 } == true
        }
    }
}
