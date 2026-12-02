package de.swovo.opendesk.core.net

import de.swovo.opendesk.core.instance.InstanceUrl
import okhttp3.Dns
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * Name resolution for fetches the app makes on a message's say-so (an image, an attachment's storage link, each redirect): a
 * lookup that returns any private, loopback, link-local, unique-local, unspecified, shared-address, multicast or IPv4-mapped
 * address fails as a whole, so a public-looking name cannot point the app at the local network. The instance's own host
 * ([exempt]) is the one that may be private (a self-hosted server on a LAN).
 */
class PublicOnlyDns(private val delegate: Dns = Dns.SYSTEM, private val exempt: () -> Set<String> = { emptySet() }) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val found = delegate.lookup(hostname)
        if (hostname.lowercase().trimEnd('.') in exempt()) return found
        if (found.isEmpty() || found.any { InstanceUrl.isNonPublicHost(it.hostAddress ?: return@any true) }) throw UnknownHostException("not a public address")
        return found
    }
}
