package com.example.app.util;

import jakarta.servlet.http.HttpServletRequest;

public final class WebUtils {

    private WebUtils() {}

    /**
     * Resolves the base URL for emails.
     * Uses the configured APP_BASE_URL if set; otherwise falls back to dynamic request inspection.
     */
    public static String getBaseUrl(HttpServletRequest request, String configuredBaseUrl) {
        // Priority: Use the explicit production base URL if defined
        if (configuredBaseUrl != null && !configuredBaseUrl.isBlank()) {
            return configuredBaseUrl.trim().replaceAll("/+$", ""); // strip trailing slash
        }

        // Fallback: Dynamic inspection from incoming request
        String scheme = request.getScheme();
        String serverName = request.getServerName();
        int serverPort = request.getServerPort();

        if ((scheme.equals("http") && serverPort == 80) || (scheme.equals("https") && serverPort == 443)) {
            return scheme + "://" + serverName;
        }
        return scheme + "://" + serverName + ":" + serverPort;
    }

    public static String parseUserAgent(String ua) {
        if (ua == null || ua.isBlank()) return "Unknown Device";

        String browser = "Browser";
        if (ua.contains("Firefox")) browser = "Firefox";
        else if (ua.contains("Edg")) browser = "Edge";
        else if (ua.contains("Chrome")) browser = "Chrome";
        else if (ua.contains("Safari")) browser = "Safari";

        String os = "Device";
        if (ua.contains("Linux")) os = "Linux";
        else if (ua.contains("Windows")) os = "Windows";
        else if (ua.contains("Mac")) os = "macOS";
        else if (ua.contains("Android")) os = "Android";
        else if (ua.contains("iPhone") || ua.contains("iPad")) os = "iOS";

        return browser + " on " + os;
    }
}