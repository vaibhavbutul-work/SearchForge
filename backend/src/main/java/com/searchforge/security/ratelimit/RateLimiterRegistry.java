package com.searchforge.security.ratelimit;

import com.searchforge.security.SecurityProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry and lifecycle manager for per-client TokenBucket rate limiters.
 *
 * Partitions buckets across request tiers (Search vs Admin) and client IPs.
 * Includes defensive capacity bounds to prevent memory leaks from high cardinality client IPs.
 */
@Component
public class RateLimiterRegistry {

    private static final Logger log = LoggerFactory.getLogger(RateLimiterRegistry.class);
    private static final int MAX_REGISTRY_ENTRIES = 10_000;

    public enum Tier {
        SEARCH,
        ADMIN
    }

    private final SecurityProperties properties;
    private final Map<String, TokenBucketEntry> buckets = new ConcurrentHashMap<>();

    private record TokenBucketEntry(TokenBucket bucket, long lastAccessNanos) {}

    private final TrustedProxyMatcher trustedProxyMatcher;

    public RateLimiterRegistry(SecurityProperties properties) {
        this.properties = properties;
        this.trustedProxyMatcher = new TrustedProxyMatcher(properties.getRateLimit().getTrustedProxies());
    }

    /**
     * Retrieves or instantiates the TokenBucket for a specific client IP and endpoint tier.
     *
     * @param clientIp Client IP address.
     * @param tier     Target API tier (SEARCH or ADMIN).
     * @return Active TokenBucket instance.
     */
    public TokenBucket getBucket(String clientIp, Tier tier) {
        String key = tier.name() + ":" + clientIp;
        long now = System.nanoTime();

        // Prevent unbounded memory growth under distributed scanning attacks
        if (buckets.size() > MAX_REGISTRY_ENTRIES) {
            pruneStaleBuckets();
        }

        TokenBucketEntry entry = buckets.compute(key, (k, existing) -> {
            if (existing != null) {
                return new TokenBucketEntry(existing.bucket(), now);
            }
            TokenBucket newBucket = createBucketForTier(tier);
            return new TokenBucketEntry(newBucket, now);
        });

        return entry.bucket();
    }

    /**
     * Resolves the client IP address used as the rate-limiting key.
     *
     * Forwarding headers are client-controllable, so they are honored only when the direct peer
     * ({@code getRemoteAddr()}) is a configured trusted proxy. The X-Forwarded-For chain is then
     * walked right-to-left, skipping trusted proxy hops: the first untrusted address is the address
     * our own proxy actually observed. Taking the leftmost entry would let any client spoof an
     * arbitrary IP per request and bypass rate limiting entirely.
     */
    public String resolveClientIp(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }

        String remoteAddr = request.getRemoteAddr();
        String peer = (remoteAddr != null && !remoteAddr.isBlank()) ? remoteAddr.trim() : "unknown";

        if (!trustedProxyMatcher.isTrusted(peer)) {
            return peer;
        }

        String xForwardedFor = request.getHeader("X-Forwarded-For");
        if (xForwardedFor != null && !xForwardedFor.isBlank()) {
            String[] hops = xForwardedFor.split(",");
            String lastValid = null;
            for (int i = hops.length - 1; i >= 0; i--) {
                String hop = TrustedProxyMatcher.normalize(hops[i]);
                if (hop == null) {
                    // Unparseable entry: stop walking; never trust what lies to its left
                    break;
                }
                lastValid = hop;
                if (!trustedProxyMatcher.isTrusted(hop)) {
                    return hop;
                }
            }
            if (lastValid != null) {
                // Every hop was a trusted proxy (e.g. internal traffic); use the outermost one
                return lastValid;
            }
        }

        String xRealIp = TrustedProxyMatcher.normalize(request.getHeader("X-Real-IP"));
        if (xRealIp != null) {
            return xRealIp;
        }

        return peer;
    }

    private TokenBucket createBucketForTier(Tier tier) {
        SecurityProperties.RateLimitSecurity config = properties.getRateLimit();
        long burst;
        double refillPerSecond;

        if (tier == Tier.ADMIN) {
            burst = config.getAdminBurstCapacity();
            refillPerSecond = config.getAdminRequestsPerMinute() / 60.0;
        } else {
            burst = config.getSearchBurstCapacity();
            refillPerSecond = config.getSearchRequestsPerMinute() / 60.0;
        }

        return new TokenBucket(burst, refillPerSecond);
    }

    private synchronized void pruneStaleBuckets() {
        if (buckets.size() <= MAX_REGISTRY_ENTRIES) {
            return;
        }
        log.debug("RateLimiterRegistry size ({}) exceeded threshold. Pruning inactive buckets.", buckets.size());
        long cutoff = System.nanoTime() - (15L * 60 * 1_000_000_000L); // 15 minutes inactive
        buckets.entrySet().removeIf(entry -> entry.getValue().lastAccessNanos() < cutoff);

        // A flood of distinct clients within the idle window would otherwise defeat the cap entirely.
        // Evict least-recently-used buckets down to 90% capacity so pruning is amortized, not per-request.
        if (buckets.size() > MAX_REGISTRY_ENTRIES) {
            int target = (int) (MAX_REGISTRY_ENTRIES * 0.9);
            int toRemove = buckets.size() - target;
            buckets.entrySet().stream()
                    .sorted(java.util.Comparator.comparingLong(e -> e.getValue().lastAccessNanos()))
                    .limit(toRemove)
                    .map(Map.Entry::getKey)
                    .toList()
                    .forEach(buckets::remove);
            log.warn("RateLimiterRegistry evicted {} least-recently-used buckets to enforce capacity bound", toRemove);
        }
    }

    /**
     * Clears all registered buckets (useful in test setups).
     */
    public void reset() {
        buckets.clear();
    }

    public int size() {
        return buckets.size();
    }
}
