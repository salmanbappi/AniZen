// ANZ -->
package anizen.core.downloader.orchestrator

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * On-the-fly AIMD (Additive Increase, Multiplicative Decrease) per-host concurrency
 * controller. Adapts dynamically to observed throttling or transient errors without
 * hardcoding any website or CDN hostnames.
 */
class HostConcurrencyController(
    private val increaseStreakThreshold: Int = DEFAULT_INCREASE_STREAK,
) {
    private data class HostState(
        var limit: Int,
        var successStreak: Int = 0,
    )

    private val states = ConcurrentHashMap<String, HostState>()

    fun effectiveLimit(host: String, baseCap: Int): Int {
        val cap = baseCap.coerceAtLeast(1)
        val normalized = normalizeHost(host) ?: return cap
        val state = states[normalized] ?: return cap
        return synchronized(state) {
            state.limit.coerceIn(1, cap)
        }
    }

    fun recordFailure(host: String, baseCap: Int): Int {
        val cap = baseCap.coerceAtLeast(1)
        val normalized = normalizeHost(host) ?: return 1
        val state = states.computeIfAbsent(normalized) { HostState(limit = cap) }
        return synchronized(state) {
            val current = state.limit.coerceIn(1, cap)
            val next = (current / 2).coerceAtLeast(1)
            state.limit = next
            state.successStreak = 0
            next
        }
    }

    fun recordSuccess(host: String, baseCap: Int): Int {
        val cap = baseCap.coerceAtLeast(1)
        val normalized = normalizeHost(host) ?: return cap
        val state = states.computeIfAbsent(normalized) { HostState(limit = cap) }
        return synchronized(state) {
            val current = state.limit.coerceIn(1, cap)
            if (current >= cap) {
                state.limit = cap
                state.successStreak = 0
                return@synchronized cap
            }
            state.successStreak++
            if (state.successStreak >= increaseStreakThreshold) {
                state.limit = (current + 1).coerceAtMost(cap)
                state.successStreak = 0
            }
            state.limit
        }
    }

    private fun normalizeHost(host: String): String? {
        return host.trim().lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }
    }

    companion object {
        private const val DEFAULT_INCREASE_STREAK = 12
    }
}
// ANZ <--
