package com.example.app.controller;

import com.example.app.entity.User;
import com.example.app.entity.UserLog;
import com.example.app.entity.UserSession;
import com.example.app.repository.UserLogRepository;
import com.example.app.repository.UserRepository;
import com.example.app.repository.UserSessionRepository;
import com.example.app.service.PasswordService;
import com.example.app.service.RateLimitingService;
import com.example.app.service.UserLogService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

@RestController
public class AdminController {

    private final UserRepository userRepository;
    private final UserSessionRepository userSessionRepository;
    private final UserLogRepository userLogRepository;
    private final PasswordService passwordService;
    private final UserLogService userLogService;

    public AdminController(UserRepository userRepository,
                           UserSessionRepository userSessionRepository,
                           UserLogRepository userLogRepository,
                           PasswordService passwordService,
                           UserLogService userLogService) {
        this.userRepository = userRepository;
        this.userSessionRepository = userSessionRepository;
        this.userLogRepository = userLogRepository;
        this.passwordService = passwordService;
        this.userLogService = userLogService;
    }

    public record AdminLogResponse(
            Long id,
            Long userId,
            String userEmail,
            String eventType,
            String ipAddress,
            String userAgent,
            long failedAttempts,
            String createdAt
    ) {}

    /**
     * Strict Server-Side RBAC Guard:
     * Returns the User if authenticated, active, unbanned, and holds ROLE_ADMIN; otherwise null.
     */
    private User verifyAdminAccess(String sessionToken, HttpServletRequest httpRequest) {
        if (sessionToken == null || sessionToken.isBlank()) return null;

        String hash = passwordService.hashToken(sessionToken);
        Optional<UserSession> sessionOpt = userSessionRepository.findBySessionTokenHash(hash);
        if (sessionOpt.isEmpty()) return null;

        UserSession session = sessionOpt.get();
        if (Instant.now().isAfter(session.getLastAccessedAt().plus(15, ChronoUnit.MINUTES)) ||
                Instant.now().isAfter(session.getCreatedAt().plus(12, ChronoUnit.HOURS))) {
            userSessionRepository.delete(session);
            return null;
        }

        User user = userRepository.findById(session.getUserId()).orElse(null);
        if (user == null || !user.isActivated() || user.isBanned()) return null;

        if (!user.isAdmin()) {
            // Log unauthorized escalation attempt!
            String ip = RateLimitingService.getClientIp(httpRequest);
            String ua = httpRequest.getHeader("User-Agent");
            userLogService.logEvent(user.getId(), "UNAUTHORIZED_ADMIN_ACCESS", ip, ua);
            return null;
        }

        session.setLastAccessedAt(Instant.now());
        userSessionRepository.save(session);
        return user;
    }

    // ==============================================================
    // GET FULL SECURITY AUDIT LOGS (FR-22)
    // ==============================================================
    @GetMapping("/api/admin/logs")
    public ResponseEntity<?> getAuditLogs(
            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
            HttpServletRequest httpRequest) {

        User admin = verifyAdminAccess(sessionToken, httpRequest);
        if (admin == null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body("Forbidden: Administrator privileges required.");
        }

        List<UserLog> logs = userLogRepository.findAllByOrderByCreatedAtDesc();

        List<AdminLogResponse> response = logs.stream().map(log -> {
            String email = "Anonymous / System";
            if (log.getUserId() != null) {
                email = userRepository.findById(log.getUserId())
                        .map(User::getEmail)
                        .orElse("Deleted User #" + log.getUserId());
            }

            return new AdminLogResponse(
                    log.getId(),
                    log.getUserId(),
                    email,
                    log.getEventType(),
                    log.getIpAddress(),
                    log.getUserAgent(),
                    log.getFailedAttempts(),
                    log.getCreatedAt().toString()
            );
        }).toList();

        return ResponseEntity.ok(response);
    }
}