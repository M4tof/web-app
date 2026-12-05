//package com.example.app.controller;
//
//import com.example.app.entity.User;
//import com.example.app.entity.UserSession;
//import com.example.app.service.CaptchaService;
//import com.example.app.service.EmailVerificationService;
//import com.example.app.repository.UserRepository;
//import com.example.app.repository.UserSessionRepository;
//import com.example.app.service.PasswordService;
//import com.example.app.service.UserLogService;
//import jakarta.servlet.http.HttpServletRequest;
//import com.example.app.service.RateLimitingService;
//import org.springframework.dao.DataIntegrityViolationException;
//import org.springframework.http.HttpHeaders;
//import org.springframework.http.HttpStatus;
//import org.springframework.http.ResponseCookie;
//import org.springframework.http.ResponseEntity;
//import org.springframework.web.bind.annotation.*;
//
//import java.nio.charset.StandardCharsets;
//import java.util.List;
//import java.util.Optional;
//import java.time.temporal.ChronoUnit;
//import java.time.Instant;
//
//@RestController
//public class ApiController {
//
//    private final UserRepository userRepository;
//    private final UserSessionRepository userSessionRepository;
//
//    private final CaptchaService captchaService;
//    private final PasswordService passwordService;
//    private final EmailVerificationService emailVerificationService;
//    private final RateLimitingService rateLimitingService;
//    private final UserLogService userLogService;
//
//    private static final String DUMMY_HASH = "$argon2id$v=19$m=65536,t=3,p=1$c29tZXNhbHQxMjM0NTY3OA$98765432101234567890123456789012";
//
//    public ApiController(UserRepository userRepository,
//                         UserSessionRepository userSessionRepository,
//                         CaptchaService captchaService,
//                         PasswordService passwordService,
//                         EmailVerificationService emailVerificationService,
//                         RateLimitingService rateLimitingService,
//                         UserLogService userLogService) {
//        this.userRepository = userRepository;
//        this.userSessionRepository = userSessionRepository;
//        this.captchaService = captchaService;
//        this.passwordService = passwordService;
//        this.emailVerificationService = emailVerificationService;
//        this.rateLimitingService = rateLimitingService;
//        this.userLogService = userLogService;
//    }
//
//    @GetMapping("/api/captcha")
//    public CaptchaService.CaptchaResponse getCaptcha() {
//        return captchaService.generateCaptcha();
//    }
//
//    public record RegisterRequest(
//            String email,
//            String password,
//            String nickname,
//            String captchaId,
//            String captchaAnswer
//    ) {}
//
//    public record LoginRequest(String email, String password) {}
//
//    public record ResendRequest(String email) {}
//
//    @PostMapping("/api/register")
//    public ResponseEntity<String> handleRegistration(
//            @RequestBody RegisterRequest request,
//            HttpServletRequest httpRequest) {
//
//        String clientIp = RateLimitingService.getClientIp(httpRequest);
//        String userAgent = httpRequest.getHeader("User-Agent");
//
//        // 1. Rate Limiter
//        long blockedSeconds = rateLimitingService.checkRateLimit("REGISTER", clientIp, userAgent);
//        if (blockedSeconds > 0) {
//            return ResponseEntity
//                    .status(HttpStatus.TOO_MANY_REQUESTS)
//                    .header("Retry-After", String.valueOf(blockedSeconds))
//                    .body("Too many registration attempts. Please wait " + blockedSeconds + " seconds.");
//        }
//
//        // 2. Honeypot Check
//        if (request.nickname() != null && !request.nickname().isBlank()) {
//            System.out.println("HONEYPOT TRIGGERED from IP: " + clientIp);
//            return ResponseEntity.ok("Registration successful! Check your email to activate your account.");
//        }
//
//        // 3. Password Length Cap
//        if (request.password() == null || request.password().getBytes(StandardCharsets.UTF_8).length > 256) {
//            return ResponseEntity.badRequest().body("Password exceeds maximum allowed length.");
//        }
//
//        // 4. CAPTCHA Verification
//        if (!captchaService.validateCaptcha(request.captchaId(), request.captchaAnswer())) {
//            return ResponseEntity.badRequest().body("Captcha verification failed. Please try again.");
//        }
//
//        // 5. DNS MX Record Lookup
//        if (!emailVerificationService.hasValidMxRecord(request.email())) {
//            return ResponseEntity.badRequest().body("Invalid email: Domain does not accept mail (no MX record).");
//        }
//
//        // Crypto & Token Generation
//        String hashedPassword = passwordService.hashPassword(request.password());
//        String rawToken = passwordService.generateSecureToken();
//        String hashedToken = passwordService.hashToken(rawToken);
//
//        User newUser = new User(request.email().toLowerCase().trim(), hashedPassword, hashedToken);
//
//        try {
//            User savedUser = userRepository.saveAndFlush(newUser);
//
//            userLogService.logEvent(savedUser.getId(), "REGISTRATION_SUCCESS", clientIp, userAgent);
//
//            String baseUrl = getBaseUrl(httpRequest);
//            String activationUrl = baseUrl + "/activate/activate.html?token=" + rawToken + "&email=" + savedUser.getEmail();
//
//            System.out.println("-------------------------------------------------------------");
//            System.out.println("DELIVERY CONFIRMED: Activation link sent to " + savedUser.getEmail());
//            // Updated link to /activate:
//            System.out.println("Link: " + activationUrl);
//            System.out.println("-------------------------------------------------------------");
//
//            return ResponseEntity.ok("Registration successful! Check your email to activate your account.");
//
//        } catch (DataIntegrityViolationException ex) {
//            System.out.println("DUPLICATE CAUGHT: Email [" + request.email() + "] is already in users table.");
//            userLogService.logEvent(null, "DUPLICATE_REG_ATTEMPT", clientIp, userAgent);
//            return ResponseEntity.ok("Registration successful! Check your email to activate your account.");
//        }
//    }
//
//    // MAPPED DIRECTLY TO /activate
//    @GetMapping("/activate")
//    public ResponseEntity<String> handleActivation(
//            @RequestParam("token") String token,
//            @RequestParam("email") String email,
//            HttpServletRequest httpRequest) {
//
//        String clientIp = RateLimitingService.getClientIp(httpRequest);
//        String userAgent = httpRequest.getHeader("User-Agent");
//
//        if (token == null || token.isBlank() || email == null || email.isBlank()) {
//            return ResponseEntity.badRequest().body("Missing token or email parameter.");
//        }
//
//        // 1. Compute T_hash = SHA-256(T_raw)
//        String hashedToken = passwordService.hashToken(token.trim());
//
//        // 2. Query PostgreSQL
//        Optional<User> userOpt = userRepository.findByEmailAndActivationTokenHash(email.trim().toLowerCase(), hashedToken);
//
//        // Branch 1: Invalid Token or Already Active -> HTTP 400
//        if (userOpt.isEmpty()) {
//            userLogService.logEvent(null, "ACTIVATION_INVALID_TOKEN", clientIp, userAgent);
//            return ResponseEntity
//                    .status(HttpStatus.BAD_REQUEST)
//                    .body("Invalid activation link or account is already active.");
//        }
//
//        User user = userOpt.get();
//
//        // Branch 2: Token Expired -> HTTP 410 Gone
//        if (user.getActivationExpiresAt() != null && java.time.Instant.now().isAfter(user.getActivationExpiresAt())) {
//            userLogService.logEvent(user.getId(), "ACTIVATION_EXPIRED_TOKEN", clientIp, userAgent);
//            return ResponseEntity
//                    .status(HttpStatus.GONE)
//                    .body("Activation link has expired.");
//        }
//
//        // Branch 3: Success -> Update & HTTP 200 OK
//        user.setActivated(true);
//        user.setActivationTokenHash(null);
//        user.setActivationExpiresAt(null);
//        userRepository.save(user);
//
//        userLogService.logEvent(user.getId(), "ACTIVATION_SUCCESS", clientIp, userAgent);
//        System.out.println("ACTIVATION SUCCESS: User #" + user.getId() + " activated.");
//
//        return ResponseEntity.ok("Account successfully activated! Proceed to Login.");
//    }
//
//    @PostMapping("/activate/resend")
//    public ResponseEntity<String> handleResendActivation(
//            @RequestBody ResendRequest request,
//            HttpServletRequest httpRequest) {
//
//        String clientIp = RateLimitingService.getClientIp(httpRequest);
//        String userAgent = httpRequest.getHeader("User-Agent");
//
//        if (request.email() == null || request.email().isBlank()) {
//            return ResponseEntity.badRequest().body("Email parameter is missing.");
//        }
//
//        String email = request.email().trim().toLowerCase();
//        Optional<User> userOpt = userRepository.findByEmail(email);
//
//        if (userOpt.isPresent()) {
//            User user = userOpt.get();
//
//            // Only resend if the user is not activated yet
//            if (!user.isActivated()) {
//                String rawToken = passwordService.generateSecureToken();
//                String hashedToken = passwordService.hashToken(rawToken);
//
//                user.setActivationTokenHash(hashedToken);
//                user.setActivationExpiresAt(java.time.Instant.now().plus(24, java.time.temporal.ChronoUnit.HOURS));
//                userRepository.save(user);
//
//                userLogService.logEvent(user.getId(), "ACTIVATION_TOKEN_RESENT", clientIp, userAgent);
//
//                String baseUrl = getBaseUrl(httpRequest);
//                String activationUrl = baseUrl + "/activate/activate.html?token=" + rawToken + "&email=" + user.getEmail();
//
//                System.out.println("-------------------------------------------------------------");
//                System.out.println("NEW ACTIVATION LINK GENERATED (RESEND):");
//                System.out.println("Email: " + user.getEmail());
//                System.out.println("Link: " + activationUrl);
//                System.out.println("-------------------------------------------------------------");
//            }
//        }
//
//        // Return a generic success response (Anti-Enumeration)
//        return ResponseEntity.ok("A new activation link has been sent to your email!");
//    }
//
//    @PostMapping("/api/login")
//    public ResponseEntity<String> handleLogin(
//            @RequestBody LoginRequest request,
//            HttpServletRequest httpRequest) {
//
//        String clientIp = RateLimitingService.getClientIp(httpRequest);
//        String userAgent = httpRequest.getHeader("User-Agent");
//
//        // 1. Dual-Bucket Rate Limiter (LOGIN bucket)
//        long blockedSeconds = rateLimitingService.checkRateLimit("LOGIN", clientIp, userAgent);
//        if (blockedSeconds > 0) {
//            return ResponseEntity
//                    .status(HttpStatus.TOO_MANY_REQUESTS)
//                    .header("Retry-After", String.valueOf(blockedSeconds))
//                    .body("Too many attempts. Please wait " + blockedSeconds + " seconds.");
//        }
//
//        if (request.email() == null || request.email().isBlank() || request.password() == null) {
//            return ResponseEntity.badRequest().body("Email and password are required.");
//        }
//
//        String email = request.email().trim().toLowerCase();
//
//        // 2. Query User (Step 9)
//        Optional<User> userOpt = userRepository.findByEmail(email);
//
//        // --- BRANCH: USER NOT FOUND (Steps 10 - 12) ---
//        if (userOpt.isEmpty()) {
//            // Anti-Enumeration: compute dummy Argon2id hash so timing doesn't reveal user absence
//            passwordService.verifyPassword(request.password(), DUMMY_HASH);
//
//            userLogService.logEvent(null, "LOGIN_FAILED", clientIp, userAgent);
//            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid email or password.");
//        }
//
//        User user = userOpt.get();
//
//        // --- BRANCH: ACCOUNT NOT ACTIVATED (Steps 14 - 16) ---
//        if (!user.isActivated()) {
//            userLogService.logEvent(user.getId(), "LOGIN_UNACTIVATED", clientIp, userAgent);
//            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Please activate your account via email before logging in.");
//        }
//
//        // --- BRANCH: ACCOUNT LOCKED (Steps 17 - 19) ---
//        if (user.getLockedUntil() != null && Instant.now().isBefore(user.getLockedUntil())) {
//            userLogService.logEvent(user.getId(), "LOGIN_LOCKED", clientIp, userAgent);
//            return ResponseEntity.status(HttpStatus.LOCKED) // HTTP 423
//                    .body("Account locked due to excessive failed attempts. Please try again later.");
//        }
//
//        // --- PASSWORD VERIFICATION ---
//        boolean isPasswordMatch = passwordService.verifyPassword(request.password(), user.getPasswordHash());
//
//        // --- BRANCH: PASSWORD MISMATCH (Steps 20 - 27) ---
//        if (!isPasswordMatch) {
//            int attempts = user.getFailedLoginAttempts() + 1;
//            user.setFailedLoginAttempts(attempts);
//
//            if (attempts >= 5) {
//                // Step 20 - 23: Lock for 15 minutes
//                user.setLockedUntil(Instant.now().plus(15, ChronoUnit.MINUTES));
//                userRepository.save(user);
//
//                userLogService.logEvent(user.getId(), "ACCOUNT_LOCKED", clientIp, userAgent);
//                return ResponseEntity.status(HttpStatus.LOCKED).body("Account locked for 15 minutes due to 5 failed attempts.");
//            } else {
//                // Step 24 - 27: Increment counter
//                userRepository.save(user);
//
//                userLogService.logEvent(user.getId(), "LOGIN_FAILED", clientIp, userAgent);
//                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid email or password.");
//            }
//        }
//
//        // --- PASSWORD VALID (Steps 28 - 32) ---
//        // Step 28: Reset lockout counter
//        user.setFailedLoginAttempts(0);
//        user.setLockedUntil(null);
//        userRepository.save(user);
//
//        // Clean up any stale sessions from this specific device/browser before creating the new one
//        userSessionRepository.deleteByUserIdAndIpAddressAndUserAgent(user.getId(), clientIp, userAgent);
//
//        // Step 29: Session Minting (32-byte CSPRNG token + SHA-256 hash)
//        String rawSessionToken = passwordService.generateSecureToken();
//        String sessionHash = passwordService.hashToken(rawSessionToken);
//
//        UserSession session = new UserSession(user.getId(), sessionHash, clientIp, userAgent);
//        userSessionRepository.save(session);
//
//        // Step 30: Audit log success
//        userLogService.logEvent(user.getId(), "LOGIN_SUCCESS", clientIp, userAgent);
//
//        // Step 31: Set HttpOnly, Secure, SameSite=Strict Cookie (12h absolute timeout)
//        ResponseCookie cookie = ResponseCookie.from("SESSIONID", rawSessionToken)
//                .httpOnly(true)
//                .secure(true)
//                .sameSite("Strict")
//                .path("/")
//                .maxAge(43200) // 12 hours
//                .build();
//
//        return ResponseEntity.ok()
//                .header(HttpHeaders.SET_COOKIE, cookie.toString())
//                .body("Login successful!");
//    }
//
//    public record UserProfileResponse(String email, String createdAt) {}
//    @GetMapping("/api/me")
//    public ResponseEntity<?> getProfile(@CookieValue(name = "SESSIONID", required = false) String sessionToken) {
//        if (sessionToken == null || sessionToken.isBlank()) {
//            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("No active session.");
//        }
//
//        // Hash token and lookup session in PostgreSQL
//        String sessionHash = passwordService.hashToken(sessionToken);
//        Optional<UserSession> sessionOpt = userSessionRepository.findBySessionTokenHash(sessionHash);
//
//        if (sessionOpt.isEmpty()) {
//            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid session.");
//        }
//
//        UserSession session = sessionOpt.get();
//
//        // Check Idle Timeout (15 minutes)
//        if (Instant.now().isAfter(session.getLastAccessedAt().plus(15, ChronoUnit.MINUTES))) {
//            userSessionRepository.delete(session);
//            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session expired due to inactivity.");
//        }
//
//        // Check Absolute Timeout (12 hours)
//        if (Instant.now().isAfter(session.getCreatedAt().plus(12, ChronoUnit.HOURS))) {
//            userSessionRepository.delete(session);
//            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session expired.");
//        }
//
//        // Bump idle timestamp (rolling window)
//        session.setLastAccessedAt(Instant.now());
//        userSessionRepository.save(session);
//
//        User user = userRepository.findById(session.getUserId()).orElse(null);
//        if (user == null) {
//            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("User not found.");
//        }
//
//        return ResponseEntity.ok(new UserProfileResponse(user.getEmail(), user.getCreatedAt().toString()));
//    }
//
//    @PostMapping("/api/logout")
//    public ResponseEntity<String> handleLogout(
//            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
//            HttpServletRequest httpRequest) {
//
//        String clientIp = RateLimitingService.getClientIp(httpRequest);
//        String userAgent = httpRequest.getHeader("User-Agent");
//
//        // Precondition 1: Check if cookie was even sent
//        if (sessionToken == null || sessionToken.isBlank()) {
//            return ResponseEntity
//                    .status(HttpStatus.UNAUTHORIZED)
//                    .body("Cannot sign out: No active session cookie found.");
//        }
//
//        // Precondition 2: Compute hash and check if session actually exists in database
//        String sessionHash = passwordService.hashToken(sessionToken);
//        Optional<UserSession> sessionOpt = userSessionRepository.findBySessionTokenHash(sessionHash);
//
//        if (sessionOpt.isEmpty()) {
//            // Professor's tip: Reject invalid/non-existent sessions!
//            return ResponseEntity
//                    .status(HttpStatus.UNAUTHORIZED)
//                    .body("Cannot sign out: Session is invalid or already ended.");
//        }
//
//        UserSession session = sessionOpt.get();
//
//        // 1. Permanently delete the session row from PostgreSQL
//        userSessionRepository.delete(session);
//
//        // 2. Audit log the logout
//        userLogService.logEvent(session.getUserId(), "LOGOUT_SUCCESS", clientIp, userAgent);
//        System.out.println("LOGOUT SUCCESS: User ID #" + session.getUserId() + " signed out.");
//
//        // 3. Destroy cookie on client by sending Max-Age=0
//        ResponseCookie clearCookie = ResponseCookie.from("SESSIONID", "")
//                .httpOnly(true)
//                .secure(true)
//                .sameSite("Strict")
//                .path("/")
//                .maxAge(0) // Expire immediately!
//                .build();
//
//        return ResponseEntity.ok()
//                .header(HttpHeaders.SET_COOKIE, clearCookie.toString())
//                .body("Logged out successfully.");
//    }
//
//    public record PasswordResetRequest(String email, String captchaId, String captchaAnswer) {}
//    @PostMapping("/api/password-reset/request")
//    public ResponseEntity<String> handlePasswordResetRequest(
//            @RequestBody PasswordResetRequest request,
//            HttpServletRequest httpRequest) {
//
//        String clientIp = RateLimitingService.getClientIp(httpRequest);
//        String userAgent = httpRequest.getHeader("User-Agent");
//
//        // 1. Rate Limiter check (RESET action)
//        long blockedSeconds = rateLimitingService.checkRateLimit("RESET", clientIp, userAgent);
//        if (blockedSeconds > 0) {
//            return ResponseEntity
//                    .status(HttpStatus.TOO_MANY_REQUESTS)
//                    .header("Retry-After", String.valueOf(blockedSeconds))
//                    .body("Too many reset attempts. Please wait " + blockedSeconds + " seconds.");
//        }
//
//        // 2. Validate CAPTCHA
//        if (!captchaService.validateCaptcha(request.captchaId(), request.captchaAnswer())) {
//            return ResponseEntity.badRequest().body("Captcha verification failed. Please try again.");
//        }
//
//        if (request.email() == null || request.email().isBlank()) {
//            return ResponseEntity.badRequest().body("Email is required.");
//        }
//
//        String email = request.email().trim().toLowerCase();
//
//        // Step 6: Query PostgreSQL for user
//        Optional<User> userOpt = userRepository.findByEmail(email);
//
//        // --- BRANCH: USER DOES NOT EXIST (Anti-Enumeration Steps 7 - 10) ---
//        if (userOpt.isEmpty()) {
//            System.out.println("RESET REQUEST: Non-existent email [" + email + "] queried. Hiding absence.");
//            userLogService.logEvent(null, "RESET_REQUEST_UNKNOWN", clientIp, userAgent);
//
//            // Return generic HTTP 200 OK
//            return ResponseEntity.ok("If your email is registered, a password reset link has been sent.");
//        }
//
//        // --- BRANCH: USER EXISTS (Steps 11 - 17) ---
//        User user = userOpt.get();
//
//        // Generate Reset Token (32-byte CSPRNG + SHA-256 hash + 15 min expiration)
//        String rawResetToken = passwordService.generateSecureToken();
//        String hashedResetToken = passwordService.hashToken(rawResetToken);
//
//        // Step 12: Update DB with token hash and 15m expiration
//        user.setResetTokenHash(hashedResetToken);
//        user.setResetExpiresAt(Instant.now().plus(15, ChronoUnit.MINUTES));
//        userRepository.save(user);
//
//        // Step 13: Audit log
//        userLogService.logEvent(user.getId(), "PASSWORD_RESET_REQUESTED", clientIp, userAgent);
//
//        String baseUrl = getBaseUrl(httpRequest);
//        String resetUrl = baseUrl + "/reset/reset.html?token=" + rawResetToken + "&email=" + user.getEmail();
//
//        // Steps 14 & 15: Simulate Email Dispatch to console
//        System.out.println("-------------------------------------------------------------");
//        System.out.println("PASSWORD RESET EMAIL DISPATCHED to: " + user.getEmail());
//        System.out.println("Link: " + resetUrl);
//        System.out.println("-------------------------------------------------------------");
//
//        // Steps 16 & 17: Return exact same generic HTTP 200 OK
//        return ResponseEntity.ok("If your email is registered, a password reset link has been sent.");
//    }
//
//    public record PasswordResetCompleteRequest(String token, String email, String newPassword) {}
//    @PostMapping("/api/password-reset/complete")
//    public ResponseEntity<String> handlePasswordResetComplete(
//            @RequestBody PasswordResetCompleteRequest request,
//            HttpServletRequest httpRequest) {
//
//        String clientIp = RateLimitingService.getClientIp(httpRequest);
//        String userAgent = httpRequest.getHeader("User-Agent");
//
//        if (request.token() == null || request.token().isBlank() ||
//                request.email() == null || request.email().isBlank() ||
//                request.newPassword() == null) {
//            return ResponseEntity.badRequest().body("Missing required parameters.");
//        }
//
//        // Step 20 Yellow Box: Validate password rules (length cap <= 256 bytes)
//        if (request.newPassword().getBytes(StandardCharsets.UTF_8).length > 256) {
//            return ResponseEntity.badRequest().body("Password exceeds maximum allowed length of 256 bytes.");
//        }
//
//        // Compute R_hash = SHA-256(R_raw)
//        String hashedToken = passwordService.hashToken(request.token().trim());
//        String email = request.email().trim().toLowerCase();
//
//        // Step 21: SELECT * FROM app_auth.users WHERE email = ? AND reset_token_hash = R_hash
//        Optional<User> userOpt = userRepository.findByEmailAndResetTokenHash(email, hashedToken);
//
//        // --- BRANCH: TOKEN NOT FOUND OR INVALID (Steps 22 - 25) ---
//        if (userOpt.isEmpty()) {
//            userLogService.logEvent(null, "RESET_FAILED_INVALID_TOKEN", clientIp, userAgent);
//            return ResponseEntity
//                    .status(HttpStatus.BAD_REQUEST)
//                    .body("Reset link is invalid or has already been used.");
//        }
//
//        User user = userOpt.get();
//
//        // --- BRANCH: TOKEN EXPIRED (Steps 26 - 29) ---
//        if (user.getResetExpiresAt() != null && Instant.now().isAfter(user.getResetExpiresAt())) {
//            userLogService.logEvent(user.getId(), "RESET_FAILED_EXPIRED", clientIp, userAgent);
//            return ResponseEntity
//                    .status(HttpStatus.GONE) // HTTP 410 Gone
//                    .body("Reset link has expired. Please request a new one.");
//        }
//
//        if (passwordService.verifyPassword(request.newPassword(), user.getPasswordHash())) {
//            userLogService.logEvent(user.getId(), "RESET_FAILED_SAME", clientIp, userAgent);
//            return ResponseEntity.badRequest().body("New password cannot be the same as your current password.");
//        }
//
//        // --- BRANCH: TOKEN VALID & UNEXPIRED (Steps 30 - 34) ---
//        // 1. Hash new password via Argon2id + system pepper
//        String newPasswordHash = passwordService.hashPassword(request.newPassword());
//
//
//        // Step 30: UPDATE users (set new hash, invalidate token, clear lockout flags)
//        user.setPasswordHash(newPasswordHash);
//        user.setResetTokenHash(null);
//        user.setResetExpiresAt(null);
//        user.setFailedLoginAttempts(0);
//        user.setLockedUntil(null);
//        userRepository.save(user);
//
//        // Step 31: SECURITY: Invalidate ALL active sessions for this user on password change!
//        userSessionRepository.deleteByUserId(user.getId());
//        System.out.println("SECURITY: Terminated all active sessions for User ID #" + user.getId() + " due to password reset.");
//
//        // Step 32: Audit log
//        userLogService.logEvent(user.getId(), "PASSWORD_RESET_SUCCESS", clientIp, userAgent);
//
//        // Steps 33 & 34: Return HTTP 200 OK
//        return ResponseEntity.ok("Password updated successfully! Please log in.");
//    }
//
//    public record SelfPasswordResetRequest(String currentPassword, String captchaId, String captchaAnswer) {}
//
//    @PostMapping("/api/user/request-reset")
//    public ResponseEntity<String> handleSelfPasswordReset(
//            @RequestBody SelfPasswordResetRequest request,
//            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
//            HttpServletRequest httpRequest) {
//
//        String clientIp = RateLimitingService.getClientIp(httpRequest);
//        String userAgent = httpRequest.getHeader("User-Agent");
//
//        // 1. Session Precondition
//        if (sessionToken == null || sessionToken.isBlank()) {
//            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("No active session.");
//        }
//
//        String sessionHash = passwordService.hashToken(sessionToken);
//        Optional<UserSession> sessionOpt = userSessionRepository.findBySessionTokenHash(sessionHash);
//
//        if (sessionOpt.isEmpty()) {
//            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session invalid or expired.");
//        }
//
//        UserSession session = sessionOpt.get();
//        User user = userRepository.findById(session.getUserId()).orElse(null);
//
//        if (user == null) {
//            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("User not found.");
//        }
//
//        // 2. Validate CAPTCHA
//        if (!captchaService.validateCaptcha(request.captchaId(), request.captchaAnswer())) {
//            return ResponseEntity.badRequest().body("Captcha verification failed. Please try again.");
//        }
//
//        // 3. Re-authenticate: Verify CURRENT password using Argon2id
//        if (request.currentPassword() == null || !passwordService.verifyPassword(request.currentPassword(), user.getPasswordHash())) {
//            userLogService.logEvent(user.getId(), "PWD_CHANGE_WRONG_PASSWORD", clientIp, userAgent);
//            return ResponseEntity.badRequest().body("Incorrect current password.");
//        }
//
//        // 4. Generate 15-minute reset token
//        String rawResetToken = passwordService.generateSecureToken();
//        String hashedResetToken = passwordService.hashToken(rawResetToken);
//
//        user.setResetTokenHash(hashedResetToken);
//        user.setResetExpiresAt(Instant.now().plus(15, java.time.temporal.ChronoUnit.MINUTES));
//        userRepository.save(user);
//
//        // 5. Audit log
//        userLogService.logEvent(user.getId(), "PASSWORD_RESET_REQUESTED", clientIp, userAgent);
//
//        String resetUrl = "/reset/reset.html?token=" + rawResetToken + "&email=" + user.getEmail();
//
//        System.out.println("-------------------------------------------------------------");
//        System.out.println("STEP-UP AUTH PASSED: Password reset initiated for: " + user.getEmail());
//        System.out.println("URL: https://localhost:8443" + resetUrl);
//        System.out.println("-------------------------------------------------------------");
//
//        return ResponseEntity.ok(resetUrl);
//    }
//
//    private String getBaseUrl(HttpServletRequest request) {
//        String scheme = request.getScheme();       // "https" or "http"
//        String serverName = request.getServerName(); // "localhost", "192.168.x.x", or Tailscale domain
//        int serverPort = request.getServerPort();     // e.g. 8443
//
//        // Omit standard ports 80 and 443 for cleaner URLs if proxied
//        if ((scheme.equals("http") && serverPort == 80) || (scheme.equals("https") && serverPort == 443)) {
//            return scheme + "://" + serverName;
//        }
//        return scheme + "://" + serverName + ":" + serverPort;
//    }
//
//    public record SessionResponse(
//            Long id,
//            String ipAddress,
//            String deviceName,
//            String lastAccessedAt,
//            boolean isCurrent
//    ) {}
//    @GetMapping("/api/user/sessions")
//    public ResponseEntity<?> getActiveSessions(
//            @CookieValue(name = "SESSIONID", required = false) String sessionToken) {
//
//        if (sessionToken == null || sessionToken.isBlank()) {
//            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("No active session.");
//        }
//
//        String currentHash = passwordService.hashToken(sessionToken);
//        Optional<UserSession> currentSessionOpt = userSessionRepository.findBySessionTokenHash(currentHash);
//        if (currentSessionOpt.isEmpty()) {
//            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session invalid or expired.");
//        }
//
//        Long userId = currentSessionOpt.get().getUserId();
//        List<UserSession> allSessions = userSessionRepository.findAllByUserIdOrderByLastAccessedAtDesc(userId);
//
//        List<SessionResponse> response = allSessions.stream().map(s -> {
//            boolean isCurrent = s.getSessionTokenHash().equals(currentHash);
//            String cleanDevice = parseUserAgent(s.getUserAgent());
//            return new SessionResponse(s.getId(), s.getIpAddress(), cleanDevice, s.getLastAccessedAt().toString(), isCurrent);
//        }).toList();
//
//        return ResponseEntity.ok(response);
//    }
//    @DeleteMapping("/api/user/sessions/{sessionId}")
//    public ResponseEntity<String> revokeSession(
//            @PathVariable Long sessionId,
//            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
//            HttpServletRequest httpRequest) {
//
//        String clientIp = RateLimitingService.getClientIp(httpRequest);
//        String userAgent = httpRequest.getHeader("User-Agent");
//
//        if (sessionToken == null || sessionToken.isBlank()) {
//            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("No active session.");
//        }
//
//        String currentHash = passwordService.hashToken(sessionToken);
//        Optional<UserSession> currentSessionOpt = userSessionRepository.findBySessionTokenHash(currentHash);
//        if (currentSessionOpt.isEmpty()) {
//            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session invalid or expired.");
//        }
//
//        // Target session to delete
//        Optional<UserSession> targetSessionOpt = userSessionRepository.findById(sessionId);
//        if (targetSessionOpt.isEmpty()) {
//            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Session not found or already ended.");
//        }
//
//        UserSession targetSession = targetSessionOpt.get();
//
//        // IDOR Security Protection: Ensure user can only delete their OWN sessions!
//        if (!targetSession.getUserId().equals(currentSessionOpt.get().getUserId())) {
//            userLogService.logEvent(currentSessionOpt.get().getUserId(), "UNAUTHORIZED_SESSION_REVOKE", clientIp, userAgent);
//            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Forbidden: Cannot revoke another user's session.");
//        }
//
//        // Delete from database
//        userSessionRepository.delete(targetSession);
//        userLogService.logEvent(targetSession.getUserId(), "SESSION_REVOKED", clientIp, userAgent);
//
//        // If the user revoked their CURRENT device, expire their cookie too
//        if (targetSession.getSessionTokenHash().equals(currentHash)) {
//            ResponseCookie clearCookie = ResponseCookie.from("SESSIONID", "")
//                    .httpOnly(true).secure(true).sameSite("Strict").path("/").maxAge(0).build();
//
//            return ResponseEntity.ok()
//                    .header(HttpHeaders.SET_COOKIE, clearCookie.toString())
//                    .body("Current session revoked. You have been signed out.");
//        }
//
//        return ResponseEntity.ok("Session revoked successfully.");
//    }
//
//    // Helper: Turns messy User-Agent strings into clean readable labels
//    private String parseUserAgent(String ua) {
//        if (ua == null || ua.isBlank()) return "Unknown Device";
//        String browser = "Browser";
//        if (ua.contains("Firefox")) browser = "Firefox";
//        else if (ua.contains("Edg")) browser = "Edge";
//        else if (ua.contains("Chrome")) browser = "Chrome";
//        else if (ua.contains("Safari")) browser = "Safari";
//
//        String os = "Device";
//        if (ua.contains("Linux")) os = "Linux";
//        else if (ua.contains("Windows")) os = "Windows";
//        else if (ua.contains("Mac")) os = "macOS";
//        else if (ua.contains("Android")) os = "Android";
//        else if (ua.contains("iPhone") || ua.contains("iPad")) os = "iOS";
//
//        return browser + " on " + os;
//    }
//
//
//}