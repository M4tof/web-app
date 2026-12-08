package com.example.app.controller;

import com.example.app.dto.AuthDtos.*;
import com.example.app.entity.User;
import com.example.app.entity.UserSession;
import com.example.app.repository.UserRepository;
import com.example.app.repository.UserSessionRepository;
import com.example.app.service.*;
import com.example.app.util.WebUtils;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

// Password forgot, dashboard-change, change,

@RestController
public class PasswordResetController {

    private final UserRepository userRepository;
    private final UserSessionRepository userSessionRepository;
    private final CaptchaService captchaService;
    private final PasswordService passwordService;
    private final RateLimitingService rateLimitingService;
    private final UserLogService userLogService;

    public PasswordResetController(UserRepository userRepository,
                                   UserSessionRepository userSessionRepository,
                                   CaptchaService captchaService,
                                   PasswordService passwordService,
                                   RateLimitingService rateLimitingService,
                                   UserLogService userLogService) {
        this.userRepository = userRepository;
        this.userSessionRepository = userSessionRepository;
        this.captchaService = captchaService;
        this.passwordService = passwordService;
        this.rateLimitingService = rateLimitingService;
        this.userLogService = userLogService;
    }

    // forgot password
    @PostMapping("/api/password-reset/request")
    public ResponseEntity<String> handlePasswordResetRequest(@RequestBody PasswordResetRequest request, HttpServletRequest httpRequest) {
        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        long blockedSeconds = rateLimitingService.checkRateLimit("RESET", clientIp, userAgent);
        if (blockedSeconds > 0) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(blockedSeconds))
                    .body("Too many reset attempts. Please wait " + blockedSeconds + " seconds.");
        }

        if (!captchaService.validateCaptcha(request.captchaId(), request.captchaAnswer())) {
            return ResponseEntity.badRequest().body("Captcha verification failed. Please try again.");
        }

        if (request.email() == null || request.email().isBlank()) {
            return ResponseEntity.badRequest().body("Email is required.");
        }

        String email = request.email().trim().toLowerCase();
        Optional<User> userOpt = userRepository.findByEmail(email);

        if (userOpt.isEmpty()) {
            userLogService.logEvent(null, "RESET_REQUEST_UNKNOWN", clientIp, userAgent);
            return ResponseEntity.ok("If your email is registered, a password reset link has been sent.");
        }

        User user = userOpt.get();
        String rawResetToken = passwordService.generateSecureToken();
        user.setResetTokenHash(passwordService.hashToken(rawResetToken));
        user.setResetExpiresAt(Instant.now().plus(15, ChronoUnit.MINUTES));
        userRepository.save(user);

        userLogService.logEvent(user.getId(), "PASSWORD_RESET_REQUESTED", clientIp, userAgent);

        String resetUrl = WebUtils.getBaseUrl(httpRequest) + "/reset/reset.html?token=" + rawResetToken + "&email=" + user.getEmail();
        System.out.println("PASSWORD RESET LINK -> " + resetUrl);

        return ResponseEntity.ok("If your email is registered, a password reset link has been sent.");
    }

    // come from password forgot
    @PostMapping("/api/password-reset/complete")
    public ResponseEntity<String> handlePasswordResetComplete(@RequestBody PasswordResetCompleteRequest request, HttpServletRequest httpRequest) {
        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        if (request.token() == null || request.token().isBlank() || request.email() == null || request.newPassword() == null) {
            return ResponseEntity.badRequest().body("Missing required parameters.");
        }

        if (request.newPassword().getBytes(StandardCharsets.UTF_8).length > 256) {
            return ResponseEntity.badRequest().body("Password exceeds maximum allowed length of 256 bytes.");
        }

        String hashedToken = passwordService.hashToken(request.token().trim());
        Optional<User> userOpt = userRepository.findByEmailAndResetTokenHash(request.email().trim().toLowerCase(), hashedToken);

        if (userOpt.isEmpty()) {
            userLogService.logEvent(null, "RESET_FAILED_INVALID_TOKEN", clientIp, userAgent);
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Reset link is invalid or has already been used.");
        }

        User user = userOpt.get();

        if (user.getResetExpiresAt() != null && Instant.now().isAfter(user.getResetExpiresAt())) {
            userLogService.logEvent(user.getId(), "RESET_FAILED_EXPIRED", clientIp, userAgent);
            return ResponseEntity.status(HttpStatus.GONE).body("Reset link has expired. Please request a new one.");
        }

        if (passwordService.verifyPassword(request.newPassword(), user.getPasswordHash())) {
            userLogService.logEvent(user.getId(), "RESET_FAILED_SAME", clientIp, userAgent);
            return ResponseEntity.badRequest().body("New password cannot be the same as your current password.");
        }

        user.setPasswordHash(passwordService.hashPassword(request.newPassword()));
        user.setResetTokenHash(null);
        user.setResetExpiresAt(null);
        user.setFailedLoginAttempts(0);
        user.setLockedUntil(null);
        userRepository.save(user);

        // Security: Purge all sessions upon password reset
        userSessionRepository.deleteByUserId(user.getId());
        userLogService.logEvent(user.getId(), "PASSWORD_RESET_SUCCESS", clientIp, userAgent);

        return ResponseEntity.ok("Password updated successfully! Please log in.");
    }

    // Step-Up Authentication from Dashboard
    @PostMapping("/api/user/request-reset")
    public ResponseEntity<String> handleSelfPasswordReset(@RequestBody SelfPasswordResetRequest request,
                                                          @CookieValue(name = "SESSIONID", required = false) String sessionToken,
                                                          HttpServletRequest httpRequest) {
        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        if (sessionToken == null || sessionToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("No active session.");
        }

        String sessionHash = passwordService.hashToken(sessionToken);
        Optional<UserSession> sessionOpt = userSessionRepository.findBySessionTokenHash(sessionHash);
        if (sessionOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session invalid or expired.");
        }

        UserSession session = sessionOpt.get();
        User user = userRepository.findById(session.getUserId()).orElse(null);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("User not found.");
        }

        if (!captchaService.validateCaptcha(request.captchaId(), request.captchaAnswer())) {
            return ResponseEntity.badRequest().body("Captcha verification failed. Please try again.");
        }

        if (request.currentPassword() == null || !passwordService.verifyPassword(request.currentPassword(), user.getPasswordHash())) {
            userLogService.logEvent(user.getId(), "PWD_CHANGE_WRONG_PASSWORD", clientIp, userAgent);
            return ResponseEntity.badRequest().body("Incorrect current password.");
        }

        String rawResetToken = passwordService.generateSecureToken();
        user.setResetTokenHash(passwordService.hashToken(rawResetToken));
        user.setResetExpiresAt(Instant.now().plus(15, ChronoUnit.MINUTES));
        userRepository.save(user);

        userLogService.logEvent(user.getId(), "PASSWORD_RESET_REQUESTED", clientIp, userAgent);

        return ResponseEntity.ok("/reset/reset.html?token=" + rawResetToken + "&email=" + user.getEmail());
    }
}