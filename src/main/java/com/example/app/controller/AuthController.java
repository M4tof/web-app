package com.example.app.controller;

import com.example.app.dto.AuthDtos.*;
import com.example.app.entity.User;
import com.example.app.entity.UserSession;
import com.example.app.repository.UserRecoveryCodeRepository;
import com.example.app.repository.UserRepository;
import com.example.app.repository.UserSessionRepository;
import com.example.app.service.*;
import com.example.app.util.WebUtils;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

// registration, activation, login, logout, captcha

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

    private final java.util.Map<String, TempLogin> temp2faStore = new java.util.concurrent.ConcurrentHashMap<>();
    private record TempLogin(Long userId, java.time.Instant expiresAt) {}

    private static final String DUMMY_HASH = "$argon2id$v=19$m=65536,t=3,p=1$c29tZXNhbHQxMjM0NTY3OA$98765432101234567890123456789012";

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

    @org.springframework.beans.factory.annotation.Value("${app.base-url:}")
    private String configuredBaseUrl;

    @GetMapping("/api/captcha")
    public CaptchaService.CaptchaResponse getCaptcha() {
        return captchaService.generateCaptcha();
    }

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

        if (request.nickname() != null && !request.nickname().isBlank()) {
            System.out.println("HONEYPOT TRIGGERED from IP: " + clientIp);
            return ResponseEntity.ok("Registration successful! Check your email to activate your account.");
        }

        String emailError = com.example.app.util.ValidationUtils.validateEmail(request.email());
        if (emailError != null) {
            return ResponseEntity.badRequest().body(emailError);
        }

        String pwdError = com.example.app.util.ValidationUtils.validatePasswordComplexity(request.password());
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
//            System.out.println("DELIVERY CONFIRMED: Activation link -> " + activationUrl);
            emailService.sendActivationEmail(savedUser.getEmail(), activationUrl);

            return ResponseEntity.ok("Registration successful! Check your email to activate your account.");
        } catch (DataIntegrityViolationException ex) {
            userLogService.logEvent(null, "DUPLICATE_REG_ATTEMPT", clientIp, userAgent);
            return ResponseEntity.ok("Registration successful! Check your email to activate your account.");
        }
    }

    @GetMapping("/activate")
    public ResponseEntity<String> handleActivation(@RequestParam("token") String token, @RequestParam("email") String email, HttpServletRequest httpRequest) {
        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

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
//            System.out.println("RESENT ACTIVATION LINK -> " + activationUrl);
            emailService.sendActivationEmail(user.getEmail(), activationUrl);
        }

        return ResponseEntity.ok("A new activation link has been sent to your email!");
    }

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

        user.setFailedLoginAttempts(0);
        user.setLockedUntil(null);
        userRepository.save(user);

        userSessionRepository.deleteByUserIdAndIpAddressAndUserAgent(user.getId(), clientIp, userAgent);

        String rawSessionToken = passwordService.generateSecureToken();
        String sessionHash = passwordService.hashToken(rawSessionToken);

        UserSession session = new UserSession(user.getId(), sessionHash, clientIp, userAgent);
        userSessionRepository.save(session);

        userLogService.logEvent(user.getId(), "LOGIN_SUCCESS", clientIp, userAgent);

        ResponseCookie cookie = ResponseCookie.from("SESSIONID", rawSessionToken)
                .httpOnly(true).secure(true).sameSite("Strict").path("/").maxAge(43200).build();

//        return ResponseEntity.ok()
//                .header(HttpHeaders.SET_COOKIE, cookie.toString())
//                .body("Login successful!");

        // --- 2FA INTERCEPTION GATE ---
        if (user.is2faEnabled()) {
            String tempToken = passwordService.generateSecureToken();
            temp2faStore.put(tempToken, new TempLogin(user.getId(), java.time.Instant.now().plusSeconds(120)));
            System.out.println("2FA REQUIRED: Token generated for User ID #" + user.getId());

            // Notice: NO SESSION COOKIE ISSUED YET!
            return ResponseEntity.ok(new LoginResponse(true, tempToken, "2FA verification required."));
        }

        // Standard 1-Step Login (2FA Disabled)
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(new LoginResponse(false, null, "Login successful!"));
    }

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
    public ResponseEntity<java.util.Map<String, Object>> getAppInfo(
            @org.springframework.beans.factory.annotation.Value("${app.mail.enabled}") boolean mailEnabled) {
        return ResponseEntity.ok(java.util.Map.of(
                "mode", mailEnabled ? "RELEASE" : "DEV",
                "mailEnabled", mailEnabled
        ));
    }

    @PostMapping("/api/login/2fa")
    public ResponseEntity<?> handle2faLogin(
            @RequestBody com.example.app.dto.AuthDtos.Verify2faLoginRequest request,
            HttpServletRequest httpRequest) {

        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        if (request.tempToken() == null || request.code() == null || request.code().isBlank()) {
            return ResponseEntity.badRequest().body("Token and security code are required.");
        }

        // 1. Verify the temporary 2-minute login handoff token
        TempLogin tempLogin = temp2faStore.get(request.tempToken());
        if (tempLogin == null || java.time.Instant.now().isAfter(tempLogin.expiresAt())) {
            temp2faStore.remove(request.tempToken());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("2FA session expired. Please sign in again.");
        }

        Long userId = tempLogin.userId();
        User user = userRepository.findById(userId).orElse(null);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("User not found.");
        }

        String inputCode = request.code().trim();
        boolean isValid = false;
        boolean usedRecovery = false;

        // ==============================================================
        // CHECK 1: Real TOTP Authenticator Code (6-digit from phone)
        // ==============================================================
        if (!request.isRecoveryCode() && inputCode.length() == 6 && inputCode.matches("\\d{6}")) {
            if (user.getTotpSecret() != null && totpService.verifyCode(user.getTotpSecret(), inputCode)) {
                isValid = true;
            }
        }

        // ==============================================================
        // CHECK 2: Emergency Recovery Code Fallback (e.g. A1B2-C3D4)
        // ==============================================================
        if (!isValid) {
            String formattedRecovery = inputCode.toUpperCase();
            String codeHash = passwordService.hashToken(formattedRecovery);

            Optional<com.example.app.entity.UserRecoveryCode> recoveryOpt =
                    userRecoveryCodeRepository.findByUserIdAndCodeHashAndUsedAtIsNull(userId, codeHash);

            if (recoveryOpt.isPresent()) {
                // Consume single-use code immediately
                com.example.app.entity.UserRecoveryCode recovery = recoveryOpt.get();
                recovery.setUsedAt(java.time.Instant.now());
                userRecoveryCodeRepository.save(recovery);

                isValid = true;
                usedRecovery = true;
            }
        }

        // ==============================================================
        // RESULT EVALUATION
        // ==============================================================
        if (!isValid) {
            userLogService.logEvent(userId, "2FA_FAILED", clientIp, userAgent);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid 6-digit code or recovery code.");
        }

        // Consume temporary handoff token so it cannot be used again
        temp2faStore.remove(request.tempToken());

        // Clean up any stale sessions from this device
        userSessionRepository.deleteByUserIdAndIpAddressAndUserAgent(userId, clientIp, userAgent);

        // Mint session token (32-byte CSPRNG + SHA-256 hash)
        String rawSessionToken = passwordService.generateSecureToken();
        String sessionHash = passwordService.hashToken(rawSessionToken);

        UserSession session = new UserSession(userId, sessionHash, clientIp, userAgent);
        userSessionRepository.save(session);

        // Audit log
        userLogService.logEvent(userId, usedRecovery ? "2FA_RECOVERY_LOGIN" : "LOGIN_SUCCESS", clientIp, userAgent);
        System.out.println("2FA LOGIN SUCCESS for user: " + user.getEmail() + (usedRecovery ? " (via Recovery Code)" : " (via Authenticator App)"));

        // Issue HttpOnly, Secure, SameSite=Strict cookie (12h timeout)
        ResponseCookie cookie = ResponseCookie.from("SESSIONID", rawSessionToken)
                .httpOnly(true).secure(true).sameSite("Strict").path("/").maxAge(43200).build();

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body("2FA verified! Login successful.");
    }

}