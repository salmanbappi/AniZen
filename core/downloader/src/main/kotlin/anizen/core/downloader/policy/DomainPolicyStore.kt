// ANZ -->
package anizen.core.downloader.policy

import okhttp3.Dns
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Optional per-domain overrides and custom DNS resolution (1DM WebsiteSettingsInfo /
 * CustomDNSInfo equivalent). On-the-fly AIMD remains the default for all hosts unless
 * explicitly overridden here.
 */
class DomainPolicyStore(
    private val fallbackDns: Dns = Dns.SYSTEM,
) : Dns {
    private val maxConnectionsByDomain = ConcurrentHashMap<String, Int>()
    private val customDnsRecords = ConcurrentHashMap<String, List<InetAddress>>()

    fun setMaxConnections(domain: String, limit: Int?) {
        val key = domain.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return
        if (limit == null || limit <= 0) {
            maxConnectionsByDomain.remove(key)
        } else {
            maxConnectionsByDomain[key] = limit
        }
    }

    fun getMaxConnectionsOverride(host: String): Int? {
        val normalized = host.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return null
        return maxConnectionsByDomain[normalized] ?: maxConnectionsByDomain.entries
            .firstOrNull { (domain, _) -> normalized.endsWith(".$domain") }
            ?.value
    }

    fun setCustomDns(hostname: String, addresses: List<InetAddress>) {
        val key = hostname.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return
        if (addresses.isEmpty()) {
            customDnsRecords.remove(key)
        } else {
            customDnsRecords[key] = addresses
        }
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val key = hostname.trim().lowercase(Locale.ROOT)
        return customDnsRecords[key] ?: fallbackDns.lookup(hostname)
    }
}
// ANZ <--
