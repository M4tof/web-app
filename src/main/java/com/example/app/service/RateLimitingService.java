package com.example.app.service;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class RateLimitingService {

    // 1. Device limit (Specific browser behind the IP)
    private static final int MAX_DEVICE_ATTEMPTS = 5;

    // 2. Global IP threshold (Emergency flood protection for the whole network)
    private static final int MAX_GLOBAL_IP_ATTEMPTS = 25;

    private static final long TIME_WINDOW_SECONDS = 300;   // 5 minutes
    private static final long BLOCK_DURATION_SECONDS = 300; // 5 minutes penalty

    private final Map<String, ClientTracker> trackers = new ConcurrentHashMap<>();

    private static class ClientTracker {
        int attemptCount = 0;
        Instant windowStart = Instant.now();
        Instant blockedUntil = null;
    }

    /**
     * Checks rate limits for both the composite (IP + User-Agent) and the entire IP.
     * @return 0 if allowed; or remaining penalty seconds if blocked.
     */
    public synchronized long checkRateLimit(String action, String ip, String userAgent) {
        return checkRateLimit(action, ip, userAgent, MAX_DEVICE_ATTEMPTS, MAX_GLOBAL_IP_ATTEMPTS);
    }

    public synchronized long checkRateLimit(String action, String ip, String userAgent, int maxDevice, int maxGlobal) {
        Instant now = Instant.now();

        String uaHash = (userAgent != null) ? Integer.toHexString(userAgent.hashCode()) : "unknown";
        String deviceKey = action + "#" + ip + "#" + uaHash;
        String globalIpKey = action + "#GLOBAL#" + ip;

        long deviceBlock = checkBucket(deviceKey, maxDevice, now);
        if (deviceBlock > 0) {
            System.out.println("RATE LIMIT [" + action + " - DEVICE]: Blocked " + deviceKey + " for " + deviceBlock + "s");
            return deviceBlock;
        }

        long globalBlock = checkBucket(globalIpKey, maxGlobal, now);
        if (globalBlock > 0) {
            System.out.println("RATE LIMIT [" + action + " - GLOBAL]: Flood on " + ip + " blocked for " + globalBlock + "s");
            return globalBlock;
        }

        return 0;
    }

    private long checkBucket(String key, int maxAttempts, Instant now) {
        ClientTracker tracker = trackers.computeIfAbsent(key, k -> new ClientTracker());

        // Check active block
        if (tracker.blockedUntil != null) {
            if (now.isBefore(tracker.blockedUntil)) {
                return tracker.blockedUntil.getEpochSecond() - now.getEpochSecond();
            } else {
                tracker.blockedUntil = null;
                tracker.attemptCount = 0;
                tracker.windowStart = now;
            }
        }

        // Reset sliding window
        if (now.isAfter(tracker.windowStart.plusSeconds(TIME_WINDOW_SECONDS))) {
            tracker.attemptCount = 0;
            tracker.windowStart = now;
        }

        tracker.attemptCount++;

        if (tracker.attemptCount > maxAttempts) {
            tracker.blockedUntil = now.plusSeconds(BLOCK_DURATION_SECONDS);
            return BLOCK_DURATION_SECONDS;
        }

        return 0;
    }

    public static String getClientIp(jakarta.servlet.http.HttpServletRequest request) {
        String xfHeader = request.getHeader("X-Forwarded-For");
        if (xfHeader == null || xfHeader.isBlank() || "unknown".equalsIgnoreCase(xfHeader)) {
            return request.getRemoteAddr();
        }
        return xfHeader.split(",")[0].trim();
    }
}