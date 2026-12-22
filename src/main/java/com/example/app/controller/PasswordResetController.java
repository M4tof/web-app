package com.example.app.controller;

import com.example.app.dto.AuthDtos.*;
import com.example.app.entity.User;
import com.example.app.entity.UserPasswordHistory;
import com.example.app.entity.UserSession;
import com.example.app.repository.UserPasswordHistoryRepository;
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
import java.util.List;
import java.util.Optional;

// Password forgot, dashboard-change, change,

@RestController
public class PasswordResetController {

    private final UserRepository userRepository;
    private final UserSessionRepository userSessionRepository;
    private final UserPasswordHistoryRepository userPasswordHistoryRepository; // 1. Injected
    private final CaptchaService captchaService;
    private final PasswordService passwordService;
    private final RateLimitingService rateLimitingService;
    private final UserLogService userLogService;
    private final EmailService emailService;

    public PasswordResetController(UserRepository userRepository,
                                   UserSessionRepository userSessionRepository,
                                   UserPasswordHistoryRepository userPasswordHistoryRepository,
                                   CaptchaService captchaService,
                                   PasswordService passwordService,
                                   RateLimitingService rateLimitingService,
                                   UserLogService userLogService,
                                   EmailService emailService) {
        this.userRepository = userRepository;
        this.userSessionRepository = userSessionRepository;
        this.userPasswordHistoryRepository = userPasswordHistoryRepository;
        this.captchaService = captchaService;
        this.passwordService = passwordService;
        this.rateLimitingService = rateLimitingService;
        this.userLogService = userLogService;
        this.emailService = emailService;
    }

    @org.springframework.beans.factory.annotation.Value("${app.base-url:}")
    private String configuredBaseUrl;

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

        String resetUrl = WebUtils.getBaseUrl(httpRequest, configuredBaseUrl) + "/reset/reset.html?token=" + rawResetToken + "&email=" + user.getEmail();
//        System.out.println("PASSWORD RESET LINK -> " + resetUrl);
        emailService.sendPasswordResetEmail(user.getEmail(), resetUrl);

        return ResponseEntity.ok("If your email is registered, a password reset link has been sent.");
    }

    // come from password forgot
    @PostMapping("/api/password-reset/complete")
    public ResponseEntity<String> handlePasswordResetComplete(
            @RequestBody PasswordResetCompleteRequest request,
            HttpServletRequest httpRequest) {

        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        if (request.token() == null || request.token().isBlank() || request.email() == null || request.newPassword() == null) {
            return ResponseEntity.badRequest().body("Missing required parameters.");
        }

        String pwdError = com.example.app.util.ValidationUtils.validatePasswordComplexity(request.newPassword());
        if (pwdError != null) {
            return ResponseEntity.badRequest().body(pwdError);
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

        // ==============================================================
        // PASSWORD HISTORY POLICY: Reject Current + Last 2 Passwords
        // ==============================================================
        String newPassword = request.newPassword();

        // Check 1: Cannot match the CURRENT password
        if (passwordService.verifyPassword(newPassword, user.getPasswordHash())) {
            userLogService.logEvent(user.getId(), "RESET_FAILED_SAME_PASSWORD", clientIp, userAgent);
            return ResponseEntity.badRequest().body("New password cannot be the same as your current password.");
        }

        // Check 2: Cannot match either of the LAST 2 previous passwords
        List<UserPasswordHistory> recentHistory = userPasswordHistoryRepository.findTop2ByUserIdOrderByCreatedAtDesc(user.getId());
        for (UserPasswordHistory history : recentHistory) {
            if (passwordService.verifyPassword(newPassword, history.getPasswordHash())) {
                userLogService.logEvent(user.getId(), "RESET_FAILED_PREVIOUS_PASSWORD", clientIp, userAgent);
                return ResponseEntity.badRequest().body("New password cannot be one of your last 2 previous passwords.");
            }
        }

        // ==============================================================
        // ARCHIVE & PRUNE PASSWORD HISTORY
        // ==============================================================
        // 1. Move the current password into history before overwriting
        userPasswordHistoryRepository.save(new UserPasswordHistory(user.getId(), user.getPasswordHash()));

        // 2. Prune old history: ensure we only retain at most 2 historical hashes for this user
        List<UserPasswordHistory> allHistory = userPasswordHistoryRepository.findAllByUserIdOrderByCreatedAtAsc(user.getId());
        if (allHistory.size() > 2) {
            List<UserPasswordHistory> toDelete = allHistory.subList(0, allHistory.size() - 2);
            userPasswordHistoryRepository.deleteAll(toDelete);
        }

        // 3. Hash new password and update user
        String newPasswordHash = passwordService.hashPassword(newPassword);
        user.setPasswordHash(newPasswordHash);
        user.setResetTokenHash(null);
        user.setResetExpiresAt(null);
        user.setFailedLoginAttempts(0);
        user.setLockedUntil(null);
        userRepository.save(user);

        // 4. Invalidate all existing sessions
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


        if (request.currentPassword() == null ||
                request.currentPassword().getBytes(StandardCharsets.UTF_8).length > 256 ||
                !passwordService.verifyPassword(request.currentPassword(), user.getPasswordHash())) {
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