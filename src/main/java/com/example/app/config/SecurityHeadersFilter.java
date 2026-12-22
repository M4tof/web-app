package com.example.app.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
public class SecurityHeadersFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String method = request.getMethod();
        if ("POST".equals(method) || "PUT".equals(method) || "DELETE".equals(method) || "PATCH".equals(method)) {
            String origin = request.getHeader("Origin");
            String host = request.getHeader("Host");

            // If browser sent an Origin header, it MUST match our Host
            if (origin != null && host != null) {
                String cleanOrigin = origin.replaceFirst("^https?://", "");
                if (!cleanOrigin.equalsIgnoreCase(host)) {
                    System.out.println("SECURITY ALERT: CSRF Origin Mismatch! Origin=" + origin + " vs Host=" + host);
                    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    response.setContentType("text/plain");
                    response.getWriter().write("Forbidden: CSRF Origin Mismatch");
                    return;
                }
            }
        }

        // 1. HSTS: Force browsers to strictly use HTTPS for 1 year (prevents SSL-stripping)
        response.setHeader("Strict-Transport-Security", "max-age=31536000; includeSubDomains");

        // 2. Anti-Clickjacking: Forbid any external site from embedding our pages in an <iframe>
        response.setHeader("X-Frame-Options", "DENY");

        // 3. Anti-MIME Sniffing: Stop browsers from guessing content types or executing uploads as scripts
        response.setHeader("X-Content-Type-Options", "nosniff");

        // 4. Referrer Policy: Protect sensitive tokens in URLs (?token=...) from leaking to external sites
        response.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");

        // 5. Permissions Policy: Explicitly lock down unused hardware APIs
        response.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");

        // 6. Content Security Policy (CSP):
        // - Only load resources from our own origin ('self')
        // - Allow 'data:' in img-src for our Base64 CAPTCHAs, QR Codes, and FileReader previews
        // - Block object/embed plugins (object-src 'none') and framing (frame-ancestors 'none')
        response.setHeader("Content-Security-Policy",
                "default-src 'self'; " +
                        "script-src 'self' 'unsafe-inline'; " +
                        "style-src 'self' 'unsafe-inline'; " +
                        "img-src 'self' data:; " +
                        "font-src 'self'; " +
                        "connect-src 'self'; " +
                        "object-src 'none'; " +
                        "frame-ancestors 'none'; " +
                        "base-uri 'self'; " +
                        "form-action 'self';"
        );

        filterChain.doFilter(request, response);
    }
}