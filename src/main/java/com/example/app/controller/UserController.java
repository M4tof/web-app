package com.example.app.controller;

import com.example.app.dto.UserDtos.*;
import com.example.app.entity.User;
import com.example.app.entity.UserSession;
import com.example.app.repository.UserRecoveryCodeRepository;
import com.example.app.repository.UserRepository;
import com.example.app.repository.UserSessionRepository;
import com.example.app.service.*;
import com.example.app.util.WebUtils;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

// Dashboard, user session

@RestController
public class UserController {

    private final UserRepository userRepository;
    private final UserSessionRepository userSessionRepository;
    private final PasswordService passwordService;
    private final UserLogService userLogService;
    private final UserRecoveryCodeRepository userRecoveryCodeRepository;
    private final TotpService totpService;
    private final CaptchaService captchaService;

    public UserController(UserRepository userRepository,
                          UserSessionRepository userSessionRepository,
                          UserRecoveryCodeRepository userRecoveryCodeRepository,
                          PasswordService passwordService,
                          UserLogService userLogService,
                          TotpService totpService,
                          CaptchaService captchaService) {
        this.userRepository = userRepository;
        this.userSessionRepository = userSessionRepository;
        this.userRecoveryCodeRepository = userRecoveryCodeRepository;
        this.passwordService = passwordService;
        this.userLogService = userLogService;
        this.totpService = totpService;
        this.captchaService = captchaService;
    }

    private final java.util.Map<Long, Pending2fa> pending2faStore = new java.util.concurrent.ConcurrentHashMap<>();
    private record Pending2fa(String secret, java.time.Instant expiresAt) {}
    public record StepUpVerificationRequest(String currentPassword, String captchaId, String captchaAnswer) {}

    private ResponseEntity<String> verifyStepUpAuth(User user, StepUpVerificationRequest request) {
        if (request == null || request.currentPassword() == null || request.captchaId() == null || request.captchaAnswer() == null) {
            return ResponseEntity.badRequest().body("Missing verification data.");
        }

        // 1. Verify Password
        // Adjust the method name 'verifyPassword' to whatever your PasswordService actually uses
        if (!passwordService.verifyPassword(request.currentPassword(), user.getPasswordHash())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid current password.");
        }

        // 2. Verify CAPTCHA
        // Adjust the method name 'verify' to whatever your CaptchaService actually uses
        if (!captchaService.validateCaptcha(request.captchaId(), request.captchaAnswer())) {
            return ResponseEntity.badRequest().body("Invalid CAPTCHA answer.");
        }

        return null; // Returns null if verification is successful
    }

    @GetMapping("/api/me")
    public ResponseEntity<?> getProfile(@CookieValue(name = "SESSIONID", required = false) String sessionToken) {
        if (sessionToken == null || sessionToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("No active session.");
        }

        String sessionHash = passwordService.hashToken(sessionToken);
        Optional<UserSession> sessionOpt = userSessionRepository.findBySessionTokenHash(sessionHash);

        if (sessionOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid session.");
        }

        UserSession session = sessionOpt.get();

        // Check Idle Timeout (15 minutes)
        if (Instant.now().isAfter(session.getLastAccessedAt().plus(15, ChronoUnit.MINUTES))) {
            userSessionRepository.delete(session);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session expired due to inactivity.");
        }

        // Check Absolute Timeout (12 hours)
        if (Instant.now().isAfter(session.getCreatedAt().plus(12, ChronoUnit.HOURS))) {
            userSessionRepository.delete(session);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session expired.");
        }

        session.setLastAccessedAt(Instant.now());
        userSessionRepository.save(session);

        User user = userRepository.findById(session.getUserId()).orElse(null);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("User not found.");
        }

        long remainingCodes = userRecoveryCodeRepository.countByUserIdAndUsedAtIsNull(user.getId());

        return ResponseEntity.ok(new UserProfileResponse(
                user.getEmail(),
                user.getCreatedAt().toString(),
                user.is2faEnabled(),
                remainingCodes,
                user.isAdmin()
        ));
    }

    @GetMapping("/api/user/sessions")
    public ResponseEntity<?> getActiveSessions(@CookieValue(name = "SESSIONID", required = false) String sessionToken) {
        if (sessionToken == null || sessionToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("No active session.");
        }

        String currentHash = passwordService.hashToken(sessionToken);
        Optional<UserSession> currentSessionOpt = userSessionRepository.findBySessionTokenHash(currentHash);
        if (currentSessionOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session invalid or expired.");
        }

        Long userId = currentSessionOpt.get().getUserId();
        List<UserSession> allSessions = userSessionRepository.findAllByUserIdOrderByLastAccessedAtDesc(userId);

        List<SessionResponse> response = allSessions.stream().map(s -> {
            boolean isCurrent = s.getSessionTokenHash().equals(currentHash);
            String cleanDevice = WebUtils.parseUserAgent(s.getUserAgent());
            return new SessionResponse(s.getId(), s.getIpAddress(), cleanDevice, s.getLastAccessedAt().toString(), isCurrent);
        }).toList();

        return ResponseEntity.ok(response);
    }

    @DeleteMapping("/api/user/sessions/{sessionId}")
    public ResponseEntity<String> revokeSession(@PathVariable Long sessionId,
                                                @CookieValue(name = "SESSIONID", required = false) String sessionToken,
                                                HttpServletRequest httpRequest) {
        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        if (sessionToken == null || sessionToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("No active session.");
        }

        String currentHash = passwordService.hashToken(sessionToken);
        Optional<UserSession> currentSessionOpt = userSessionRepository.findBySessionTokenHash(currentHash);
        if (currentSessionOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session invalid or expired.");
        }

        Optional<UserSession> targetSessionOpt = userSessionRepository.findById(sessionId);
        if (targetSessionOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Session not found or already ended.");
        }

        UserSession targetSession = targetSessionOpt.get();

        // IDOR Prevention: Users can only revoke their own sessions
        if (!targetSession.getUserId().equals(currentSessionOpt.get().getUserId())) {
            userLogService.logEvent(currentSessionOpt.get().getUserId(), "UNAUTHORIZED_SESSION_REVOKE", clientIp, userAgent);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Forbidden: Cannot revoke another user's session.");
        }

        userSessionRepository.delete(targetSession);
        userLogService.logEvent(targetSession.getUserId(), "SESSION_REVOKED", clientIp, userAgent);

        // If self-revoked, clear browser cookie
        if (targetSession.getSessionTokenHash().equals(currentHash)) {
            ResponseCookie clearCookie = ResponseCookie.from("SESSIONID", "")
                    .httpOnly(true).secure(true).sameSite("Strict").path("/").maxAge(0).build();

            return ResponseEntity.ok()
                    .header(HttpHeaders.SET_COOKIE, clearCookie.toString())
                    .body("Current session revoked. You have been signed out.");
        }

        return ResponseEntity.ok("Session revoked successfully.");
    }

    // Passive session heartbeat (does NOT refresh the idle timer)
    @GetMapping("/api/session/status")
    public ResponseEntity<?> checkSessionStatus(
            @CookieValue(name = "SESSIONID", required = false) String sessionToken) {

        if (sessionToken == null || sessionToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("No session cookie.");
        }

        String sessionHash = passwordService.hashToken(sessionToken);
        Optional<UserSession> sessionOpt = userSessionRepository.findBySessionTokenHash(sessionHash);

        if (sessionOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session has been revoked or terminated.");
        }

        UserSession session = sessionOpt.get();

        // Check if session passed idle limit (15 min) or absolute limit (12 hours)
        if (Instant.now().isAfter(session.getLastAccessedAt().plus(15, ChronoUnit.MINUTES)) ||
                Instant.now().isAfter(session.getCreatedAt().plus(12, ChronoUnit.HOURS))) {
            userSessionRepository.delete(session);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session expired.");
        }

        // Return OK WITHOUT updating lastAccessedAt
        return ResponseEntity.ok().build();
    }

    public record Enable2faResponse(List<String> recoveryCodes, String message) {}

    @PostMapping("/api/user/2fa/enable")
    public ResponseEntity<?> enable2fa(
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

        User user = userRepository.findById(sessionOpt.get().getUserId()).orElse(null);
        if (user == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("User not found.");

        // 1. Generate 8 random one-time recovery codes (e.g., A1B2-C3D4)
        List<String> plainCodes = new java.util.ArrayList<>();
        userRecoveryCodeRepository.deleteByUserId(user.getId()); // Wipe old codes if any

        java.security.SecureRandom rng = new java.security.SecureRandom();
        for (int i = 0; i < 8; i++) {
            byte[] bytes = new byte[5];
            rng.nextBytes(bytes);
            String rawCode = java.util.HexFormat.of().formatHex(bytes).toUpperCase();
            String formattedCode = rawCode.substring(0, 4) + "-" + rawCode.substring(4, 8);
            plainCodes.add(formattedCode);

            // Hash the code before storing in PostgreSQL
            String codeHash = passwordService.hashToken(formattedCode);
            userRecoveryCodeRepository.save(new com.example.app.entity.UserRecoveryCode(user.getId(), codeHash));
        }

        // 2. Turn 2FA ON for user
        user.set2faEnabled(true);
        userRepository.save(user);

        userLogService.logEvent(user.getId(), "2FA_ENABLED", clientIp, userAgent);
        System.out.println("2FA ACTIVATED for user: " + user.getEmail() + " with 8 recovery codes.");

        return ResponseEntity.ok(new Enable2faResponse(plainCodes, "2FA enabled successfully!"));
    }

    @PostMapping("/api/user/2fa/disable")
    public ResponseEntity<String> disable2fa(
            @RequestBody StepUpVerificationRequest request,
            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
            HttpServletRequest httpRequest) {

        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        if (sessionToken == null || sessionToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("No active session.");
        }

        String sessionHash = passwordService.hashToken(sessionToken);
        Optional<UserSession> sessionOpt = userSessionRepository.findBySessionTokenHash(sessionHash);
        if (sessionOpt.isEmpty()) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session expired.");

        User user = userRepository.findById(sessionOpt.get().getUserId()).orElse(null);
        if (user == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("User not found.");

        ResponseEntity<String> authError = verifyStepUpAuth(user, request);
        if (authError != null) return authError;

        user.set2faEnabled(false);
        user.setTotpSecret(null);
        userRepository.save(user);

        userRecoveryCodeRepository.deleteByUserId(user.getId());
        userLogService.logEvent(user.getId(), "2FA_DISABLED", clientIp, userAgent);

        return ResponseEntity.ok("2FA has been disabled.");
    }

    public record TotpSetupResponse(String secret, String qrCodeImage) {}

    @PostMapping("/api/user/2fa/setup")
    public ResponseEntity<?> initiate2faSetup(
            @RequestBody StepUpVerificationRequest request, // <-- Added Request Body
            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
            HttpServletRequest httpRequest) {

        if (sessionToken == null || sessionToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("No active session.");
        }

        String sessionHash = passwordService.hashToken(sessionToken);
        Optional<UserSession> sessionOpt = userSessionRepository.findBySessionTokenHash(sessionHash);
        if (sessionOpt.isEmpty()) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session expired.");

        User user = userRepository.findById(sessionOpt.get().getUserId()).orElse(null);
        if (user == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("User not found.");

        ResponseEntity<String> authError = verifyStepUpAuth(user, request);
        if (authError != null) return authError;

        // Generate 20-byte Base32 secret and QR code
        String secret = totpService.generateSecret();
        String otpAuthUri = totpService.getOtpAuthUri(secret, user.getEmail());
        String qrCodeBase64 = totpService.generateQrCodeBase64(otpAuthUri);

        // Store as pending for 5 minutes
        pending2faStore.put(user.getId(), new Pending2fa(secret, java.time.Instant.now().plusSeconds(300)));

        return ResponseEntity.ok(new TotpSetupResponse(secret, qrCodeBase64));
    }

    public record Confirm2faRequest(String code) {}
    public record Confirm2faResponse(List<String> recoveryCodes, String message) {}

    @PostMapping("/api/user/2fa/confirm")
    public ResponseEntity<?> confirm2faSetup(
            @RequestBody Confirm2faRequest request,
            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
            HttpServletRequest httpRequest) {

        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        if (sessionToken == null || sessionToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("No active session.");
        }

        String sessionHash = passwordService.hashToken(sessionToken);
        Optional<UserSession> sessionOpt = userSessionRepository.findBySessionTokenHash(sessionHash);
        if (sessionOpt.isEmpty()) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session expired.");

        User user = userRepository.findById(sessionOpt.get().getUserId()).orElse(null);
        if (user == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("User not found.");

        // Retrieve pending secret
        Pending2fa pending = pending2faStore.get(user.getId());
        if (pending == null || java.time.Instant.now().isAfter(pending.expiresAt())) {
            pending2faStore.remove(user.getId());
            return ResponseEntity.badRequest().body("2FA setup session expired. Please start over.");
        }

        // Verify the 6-digit code from the user's phone
        if (!totpService.verifyCode(pending.secret(), request.code())) {
            return ResponseEntity.badRequest().body("Invalid code. Make sure your phone's clock is synced and try again.");
        }

        // --- SUCCESS: Save Secret & Generate Recovery Codes ---
        user.setTotpSecret(pending.secret());
        user.set2faEnabled(true);
        userRepository.save(user);
        pending2faStore.remove(user.getId()); // consumed

        // Generate 8 recovery codes
        userRecoveryCodeRepository.deleteByUserId(user.getId());
        List<String> plainCodes = new java.util.ArrayList<>();
        java.security.SecureRandom rng = new java.security.SecureRandom();

        for (int i = 0; i < 8; i++) {
            byte[] bytes = new byte[5];
            rng.nextBytes(bytes);
            String rawCode = java.util.HexFormat.of().formatHex(bytes).toUpperCase();
            String formattedCode = rawCode.substring(0, 4) + "-" + rawCode.substring(4, 8);
            plainCodes.add(formattedCode);

            String codeHash = passwordService.hashToken(formattedCode);
            userRecoveryCodeRepository.save(new com.example.app.entity.UserRecoveryCode(user.getId(), codeHash));
        }

        userLogService.logEvent(user.getId(), "2FA_ENABLED", clientIp, userAgent);
        System.out.println("2FA FULLY ACTIVATED with TOTP for user: " + user.getEmail());

        return ResponseEntity.ok(new Confirm2faResponse(plainCodes, "2FA successfully activated!"));
    }

}