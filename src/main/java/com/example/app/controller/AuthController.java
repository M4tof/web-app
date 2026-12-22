package com.example.app.controller;

import com.example.app.dto.AuthDtos.*;
import com.example.app.entity.User;
import com.example.app.entity.UserRecoveryCode;
import com.example.app.entity.UserSession;
import com.example.app.repository.UserRecoveryCodeRepository;
import com.example.app.repository.UserRepository;
import com.example.app.repository.UserSessionRepository;
import com.example.app.service.*;
import com.example.app.util.ValidationUtils;
import com.example.app.util.WebUtils;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@RestController
public class AuthController {

    private final UserRepository userRepository;
    private final UserSessionRepository userSessionRepository;
    private final CaptchaService captchaService;
    private final PasswordService passwordService;
    private final EmailVerificationService emailVerificationService;
    private final RateLimitingService rateLimitingService;
    private final UserLogService userLogService;
    private final EmailService emailService;
    private final UserRecoveryCodeRepository userRecoveryCodeRepository;
    private final TotpService totpService;

    private final Map<String, TempLogin> temp2faStore = new ConcurrentHashMap<>();

    private static class TempLogin {
        final Long userId;
        final Instant expiresAt;
        int failedAttempts = 0;

        TempLogin(Long userId, Instant expiresAt) {
            this.userId = userId;
            this.expiresAt = expiresAt;
        }
    }

    private static final String DUMMY_HASH = "$argon2id$v=19$m=65536,t=3,p=1$c29tZXNhbHQxMjM0NTY3OA$98765432101234567890123456789012";

    @Value("${app.base-url:}")
    private String configuredBaseUrl;

    public AuthController(UserRepository userRepository,
                          UserSessionRepository userSessionRepository,
                          CaptchaService captchaService,
                          PasswordService passwordService,
                          EmailVerificationService emailVerificationService,
                          RateLimitingService rateLimitingService,
                          UserLogService userLogService,
                          EmailService emailService,
                          UserRecoveryCodeRepository userRecoveryCodeRepository,
                          TotpService totpService) {
        this.userRepository = userRepository;
        this.userSessionRepository = userSessionRepository;
        this.captchaService = captchaService;
        this.passwordService = passwordService;
        this.emailVerificationService = emailVerificationService;
        this.rateLimitingService = rateLimitingService;
        this.userLogService = userLogService;
        this.emailService = emailService;
        this.userRecoveryCodeRepository = userRecoveryCodeRepository;
        this.totpService = totpService;
    }

    @GetMapping("/api/captcha")
    public CaptchaService.CaptchaResponse getCaptcha() {
        return captchaService.generateCaptcha();
    }

    // ==============================================================
    // REGISTRATION
    // ==============================================================
    @PostMapping("/api/register")
    public ResponseEntity<String> handleRegistration(@RequestBody RegisterRequest request, HttpServletRequest httpRequest) {
        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        long blockedSeconds = rateLimitingService.checkRateLimit("REGISTER", clientIp, userAgent);
        if (blockedSeconds > 0) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(blockedSeconds))
                    .body("Too many registration attempts. Please wait " + blockedSeconds + " seconds.");
        }

        // Silent drop for honeypot
        if (request.nickname() != null && !request.nickname().isBlank()) {
            System.out.println("HONEYPOT TRIGGERED from IP: " + clientIp);
            return ResponseEntity.ok("Registration successful! Check your email to activate your account.");
        }

        // Server-side parity checks (Email format & Password complexity)
        String emailError = ValidationUtils.validateEmail(request.email());
        if (emailError != null) {
            return ResponseEntity.badRequest().body(emailError);
        }

        String pwdError = ValidationUtils.validatePasswordComplexity(request.password());
        if (pwdError != null) {
            return ResponseEntity.badRequest().body(pwdError);
        }

        if (!captchaService.validateCaptcha(request.captchaId(), request.captchaAnswer())) {
            return ResponseEntity.badRequest().body("Captcha verification failed. Please try again.");
        }

        if (!emailVerificationService.hasValidMxRecord(request.email())) {
            return ResponseEntity.badRequest().body("Invalid email: Domain does not accept mail (no MX record).");
        }

        String hashedPassword = passwordService.hashPassword(request.password());
        String rawToken = passwordService.generateSecureToken();
        String hashedToken = passwordService.hashToken(rawToken);

        User newUser = new User(request.email().toLowerCase().trim(), hashedPassword, hashedToken);

        try {
            User savedUser = userRepository.saveAndFlush(newUser);
            userLogService.logEvent(savedUser.getId(), "REGISTRATION_SUCCESS", clientIp, userAgent);

            String activationUrl = WebUtils.getBaseUrl(httpRequest, configuredBaseUrl) + "/activate/activate.html?token=" + rawToken + "&email=" + savedUser.getEmail();
            emailService.sendActivationEmail(savedUser.getEmail(), activationUrl);

            return ResponseEntity.ok("Registration successful! Check your email to activate your account.");
        } catch (DataIntegrityViolationException ex) {
            userLogService.logEvent(null, "DUPLICATE_REG_ATTEMPT", clientIp, userAgent);
            return ResponseEntity.ok("Registration successful! Check your email to activate your account.");
        }
    }

    // ==============================================================
    // ACTIVATION & RESEND
    // ==============================================================
    @GetMapping("/activate")
    public ResponseEntity<String> handleActivation(@RequestParam("token") String token, @RequestParam("email") String email, HttpServletRequest httpRequest) {
        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        long blockedSeconds = rateLimitingService.checkRateLimit("ACTIVATE", clientIp, userAgent, 20, 60);
        if (blockedSeconds > 0) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(blockedSeconds))
                    .body("Too many activation attempts. Please wait " + blockedSeconds + " seconds.");
        }

        if (token == null || token.isBlank() || email == null || email.isBlank()) {
            return ResponseEntity.badRequest().body("Missing token or email parameter.");
        }

        String hashedToken = passwordService.hashToken(token.trim());
        Optional<User> userOpt = userRepository.findByEmailAndActivationTokenHash(email.trim().toLowerCase(), hashedToken);

        if (userOpt.isEmpty()) {
            userLogService.logEvent(null, "ACTIVATION_INVALID_TOKEN", clientIp, userAgent);
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Invalid activation link or account is already active.");
        }

        User user = userOpt.get();

        if (user.getActivationExpiresAt() != null && Instant.now().isAfter(user.getActivationExpiresAt())) {
            userLogService.logEvent(user.getId(), "ACTIVATION_EXPIRED_TOKEN", clientIp, userAgent);
            return ResponseEntity.status(HttpStatus.GONE).body("Activation link has expired.");
        }

        user.setActivated(true);
        user.setActivationTokenHash(null);
        user.setActivationExpiresAt(null);
        userRepository.save(user);

        userLogService.logEvent(user.getId(), "ACTIVATION_SUCCESS", clientIp, userAgent);
        return ResponseEntity.ok("Account successfully activated! Proceed to Login.");
    }

    @PostMapping("/activate/resend")
    public ResponseEntity<String> handleResendActivation(@RequestBody ResendRequest request, HttpServletRequest httpRequest) {
        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        long blockedSeconds = rateLimitingService.checkRateLimit("RESEND", clientIp, userAgent);
        if (blockedSeconds > 0) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(blockedSeconds))
                    .body("Too many resend requests. Please wait " + blockedSeconds + " seconds.");
        }

        if (request.email() == null || request.email().isBlank()) {
            return ResponseEntity.badRequest().body("Email parameter is missing.");
        }

        Optional<User> userOpt = userRepository.findByEmail(request.email().trim().toLowerCase());
        if (userOpt.isPresent() && !userOpt.get().isActivated()) {
            User user = userOpt.get();
            String rawToken = passwordService.generateSecureToken();
            user.setActivationTokenHash(passwordService.hashToken(rawToken));
            user.setActivationExpiresAt(Instant.now().plus(24, ChronoUnit.HOURS));
            userRepository.save(user);

            userLogService.logEvent(user.getId(), "ACTIVATION_TOKEN_RESENT", clientIp, userAgent);
            String activationUrl = WebUtils.getBaseUrl(httpRequest, configuredBaseUrl) + "/activate/activate.html?token=" + rawToken + "&email=" + user.getEmail();
            emailService.sendActivationEmail(user.getEmail(), activationUrl);
        }

        return ResponseEntity.ok("A new activation link has been sent to your email!");
    }

    // ==============================================================
    // LOGIN & 2FA GATE
    // ==============================================================
    @PostMapping("/api/login")
    public ResponseEntity<?> handleLogin(@RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        long blockedSeconds = rateLimitingService.checkRateLimit("LOGIN", clientIp, userAgent);
        if (blockedSeconds > 0) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(blockedSeconds))
                    .body("Too many attempts. Please wait " + blockedSeconds + " seconds.");
        }

        if (request.email() == null || request.email().isBlank() || request.password() == null) {
            return ResponseEntity.badRequest().body("Email and password are required.");
        }

        // Prevent Argon2id CPU/Memory DoS and DB overflow on scripted logins
        if (request.email().trim().length() > 254 ||
                request.password().getBytes(StandardCharsets.UTF_8).length > 256) {
            return ResponseEntity.badRequest().body("Credentials exceed maximum allowed length.");
        }

        Optional<User> userOpt = userRepository.findByEmail(request.email().trim().toLowerCase());

        if (userOpt.isEmpty()) {
            passwordService.verifyPassword(request.password(), DUMMY_HASH);
            userLogService.logEvent(null, "LOGIN_FAILED", clientIp, userAgent);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid email or password.");
        }

        User user = userOpt.get();

        if (!user.isActivated()) {
            userLogService.logEvent(user.getId(), "LOGIN_UNACTIVATED", clientIp, userAgent);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Please activate your account via email before logging in.");
        }

        if (user.isBanned()) {
            userLogService.logEvent(user.getId(), "LOGIN_BANNED", clientIp, userAgent);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Your account has been permanently banned.");
        }

        if (user.getLockedUntil() != null && Instant.now().isBefore(user.getLockedUntil())) {
            userLogService.logEvent(user.getId(), "LOGIN_LOCKED", clientIp, userAgent);
            return ResponseEntity.status(HttpStatus.LOCKED).body("Account locked due to excessive failed attempts. Please try again later.");
        }

        if (!passwordService.verifyPassword(request.password(), user.getPasswordHash())) {
            int attempts = user.getFailedLoginAttempts() + 1;
            user.setFailedLoginAttempts(attempts);

            if (attempts >= 5) {
                user.setLockedUntil(Instant.now().plus(15, ChronoUnit.MINUTES));
                userRepository.save(user);
                userLogService.logEvent(user.getId(), "ACCOUNT_LOCKED", clientIp, userAgent);
                return ResponseEntity.status(HttpStatus.LOCKED).body("Account locked for 15 minutes due to 5 failed attempts.");
            } else {
                userRepository.save(user);
                userLogService.logEvent(user.getId(), "LOGIN_FAILED", clientIp, userAgent);
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid email or password.");
            }
        }

        // Password verified! Reset lockout counters
        user.setFailedLoginAttempts(0);
        user.setLockedUntil(null);
        userRepository.save(user);

        // --- 2FA INTERCEPTION GATE (Checked BEFORE minting any session!) ---
        if (user.is2faEnabled()) {
            String tempToken = passwordService.generateSecureToken();
            temp2faStore.put(tempToken, new TempLogin(user.getId(), Instant.now().plusSeconds(120)));
            System.out.println("2FA REQUIRED: Handoff token generated for User ID #" + user.getId());

            return ResponseEntity.ok(new LoginResponse(true, tempToken, "2FA verification required."));
        }

        // Standard 1-Step Login (2FA Disabled) -> Mint session & set cookie
        return issueAuthenticatedSession(user, clientIp, userAgent, "LOGIN_SUCCESS", "Login successful!");
    }

    @PostMapping("/api/login/2fa")
    public ResponseEntity<?> handle2faLogin(
            @RequestBody Verify2faLoginRequest request,
            HttpServletRequest httpRequest) {

        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        // 1. Rate Limit 2FA guesses
        long blockedSeconds = rateLimitingService.checkRateLimit("2FA_LOGIN", clientIp, userAgent);
        if (blockedSeconds > 0) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(blockedSeconds))
                    .body("Too many 2FA attempts. Please wait " + blockedSeconds + " seconds.");
        }

        if (request.tempToken() == null || request.code() == null || request.code().isBlank()) {
            return ResponseEntity.badRequest().body("Token and security code are required.");
        }

        // 2. Verify temporary 2-minute handoff token
        TempLogin tempLogin = temp2faStore.get(request.tempToken());
        if (tempLogin == null || Instant.now().isAfter(tempLogin.expiresAt)) {
            temp2faStore.remove(request.tempToken());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("2FA session expired. Please sign in again.");
        }

        Long userId = tempLogin.userId;
        User user = userRepository.findById(userId).orElse(null);

        if (user == null || user.isBanned() || !user.isActivated()) {
            temp2faStore.remove(request.tempToken());
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Account is unavailable or banned.");
        }

        String inputCode = request.code().trim();
        boolean isValid = false;
        boolean usedRecovery = false;

        // Check 1: TOTP Authenticator Code (6-digit)
        if (!request.isRecoveryCode() && inputCode.length() == 6 && inputCode.matches("\\d{6}")) {
            if (user.getTotpSecret() != null && totpService.verifyCode(user.getTotpSecret(), inputCode)) {
                isValid = true;
            }
        }

        // Check 2: Emergency Recovery Code Fallback
        if (!isValid) {
            String formattedRecovery = inputCode.toUpperCase();
            String codeHash = passwordService.hashToken(formattedRecovery);

            Optional<UserRecoveryCode> recoveryOpt =
                    userRecoveryCodeRepository.findByUserIdAndCodeHashAndUsedAtIsNull(userId, codeHash);

            if (recoveryOpt.isPresent()) {
                UserRecoveryCode recovery = recoveryOpt.get();
                recovery.setUsedAt(Instant.now());
                userRecoveryCodeRepository.save(recovery);

                isValid = true;
                usedRecovery = true;
            }
        }

        // Result Evaluation
        if (!isValid) {
            tempLogin.failedAttempts++;
            userLogService.logEvent(userId, "2FA_FAILED", clientIp, userAgent);

            // Destroy handoff token after 3 wrong guesses to prevent brute-forcing
            if (tempLogin.failedAttempts >= 3) {
                temp2faStore.remove(request.tempToken());
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body("Too many failed 2FA attempts. Session invalidated—please sign in again.");
            }
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid 6-digit code or recovery code.");
        }

        // Success -> Consume handoff token and issue real session!
        temp2faStore.remove(request.tempToken());

        String event = usedRecovery ? "2FA_RECOVERY_LOGIN" : "LOGIN_SUCCESS";
        String msg = "2FA verified! Login successful.";
        return issueAuthenticatedSession(user, clientIp, userAgent, event, msg);
    }

    // Shared helper to mint session and attach HttpOnly cookie
    private ResponseEntity<LoginResponse> issueAuthenticatedSession(User user, String clientIp, String userAgent, String logEvent, String message) {
        userSessionRepository.deleteByUserIdAndIpAddressAndUserAgent(user.getId(), clientIp, userAgent);

        String rawSessionToken = passwordService.generateSecureToken();
        String sessionHash = passwordService.hashToken(rawSessionToken);

        UserSession session = new UserSession(user.getId(), sessionHash, clientIp, userAgent);
        userSessionRepository.save(session);

        userLogService.logEvent(user.getId(), logEvent, clientIp, userAgent);

        ResponseCookie cookie = ResponseCookie.from("SESSIONID", rawSessionToken)
                .httpOnly(true).secure(true).sameSite("Strict").path("/").maxAge(43200).build();

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(new LoginResponse(false, null, message));
    }

    // ==============================================================
    // LOGOUT & APP INFO
    // ==============================================================
    @PostMapping("/api/logout")
    public ResponseEntity<String> handleLogout(@CookieValue(name = "SESSIONID", required = false) String sessionToken, HttpServletRequest httpRequest) {
        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        if (sessionToken == null || sessionToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Cannot sign out: No active session cookie found.");
        }

        String sessionHash = passwordService.hashToken(sessionToken);
        Optional<UserSession> sessionOpt = userSessionRepository.findBySessionTokenHash(sessionHash);

        if (sessionOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Cannot sign out: Session is invalid or already ended.");
        }

        UserSession session = sessionOpt.get();
        userSessionRepository.delete(session);
        userLogService.logEvent(session.getUserId(), "LOGOUT_SUCCESS", clientIp, userAgent);

        ResponseCookie clearCookie = ResponseCookie.from("SESSIONID", "")
                .httpOnly(true).secure(true).sameSite("Strict").path("/").maxAge(0).build();

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, clearCookie.toString())
                .body("Logged out successfully.");
    }

    @GetMapping("/api/app-info")
    public ResponseEntity<Map<String, Object>> getAppInfo(@Value("${app.mail.enabled}") boolean mailEnabled) {
        return ResponseEntity.ok(Map.of(
                "mode", mailEnabled ? "RELEASE" : "DEV",
                "mailEnabled", mailEnabled
        ));
    }

    // Periodic memory cleanup of expired 2FA handoff tokens (every 5 minutes)
    @Scheduled(fixedRate = 300_000)
    public void purgeExpiredTempLogins() {
        Instant now = Instant.now();
        temp2faStore.entrySet().removeIf(entry -> now.isAfter(entry.getValue().expiresAt));
    }
}