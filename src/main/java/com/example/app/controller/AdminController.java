package com.example.app.controller;

import com.example.app.entity.Post;
import com.example.app.entity.User;
import com.example.app.entity.UserLog;
import com.example.app.entity.UserSession;
import com.example.app.repository.PostRepository;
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
    private final PostRepository postRepository;

    public AdminController(UserRepository userRepository,
                           UserSessionRepository userSessionRepository,
                           UserLogRepository userLogRepository,
                           PasswordService passwordService,
                           UserLogService userLogService,
                           PostRepository postRepository) {
        this.userRepository = userRepository;
        this.userSessionRepository = userSessionRepository;
        this.userLogRepository = userLogRepository;
        this.passwordService = passwordService;
        this.userLogService = userLogService;
        this.postRepository = postRepository;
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

    public record AdminUserResponse(
            Long id,
            String email,
            boolean isActivated,
            boolean isBanned,
            boolean isAdmin,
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

    @GetMapping("/api/admin/users")
    public ResponseEntity<?> getAllUsers(
            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
            HttpServletRequest httpRequest) {

        User admin = verifyAdminAccess(sessionToken, httpRequest);
        if (admin == null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Forbidden: Admin access required.");
        }

        List<AdminUserResponse> users = userRepository.findAll().stream()
                .sorted(java.util.Comparator.comparing(User::getId))
                .map(u -> new AdminUserResponse(
                        u.getId(),
                        u.getEmail(),
                        u.isActivated(),
                        u.isBanned(),
                        u.isAdmin(),
                        u.getCreatedAt().toString()
                )).toList();

        return ResponseEntity.ok(users);
    }

    // 2. Ban a user & immediately kill all their active sessions
    @PostMapping("/api/admin/users/{targetUserId}/ban")
    public ResponseEntity<?> banUser(
            @PathVariable Long targetUserId,
            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
            HttpServletRequest httpRequest) {

        User admin = verifyAdminAccess(sessionToken, httpRequest);
        if (admin == null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Forbidden.");
        }

        Optional<User> targetOpt = userRepository.findById(targetUserId);
        if (targetOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("User not found.");
        }

        User target = targetOpt.get();

        // Safety Guard: Prevent banning yourself or fellow admins
        if (target.getId().equals(admin.getId()) || target.isAdmin()) {
            return ResponseEntity.badRequest().body("Cannot ban an administrator account.");
        }

        target.setBanned(true);
        userRepository.save(target);

        // NFR-23: Immediately terminate all active sessions for the banned user
        userSessionRepository.deleteByUserId(target.getId());

        String ip = RateLimitingService.getClientIp(httpRequest);
        String ua = httpRequest.getHeader("User-Agent");
        userLogService.logEvent(target.getId(), "USER_BANNED", ip, ua);

        System.out.println("ADMIN ACTION: User #" + target.getId() + " (" + target.getEmail() + ") was BANNED by " + admin.getEmail());
        return ResponseEntity.ok("User banned and all active sessions terminated.");
    }

    // 3. Unban a user
    @PostMapping("/api/admin/users/{targetUserId}/unban")
    public ResponseEntity<?> unbanUser(
            @PathVariable Long targetUserId,
            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
            HttpServletRequest httpRequest) {

        User admin = verifyAdminAccess(sessionToken, httpRequest);
        if (admin == null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Forbidden.");
        }

        Optional<User> targetOpt = userRepository.findById(targetUserId);
        if (targetOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("User not found.");
        }

        User target = targetOpt.get();
        target.setBanned(false);
        userRepository.save(target);

        String ip = RateLimitingService.getClientIp(httpRequest);
        String ua = httpRequest.getHeader("User-Agent");
        userLogService.logEvent(target.getId(), "USER_UNBANNED", ip, ua);

        System.out.println("ADMIN ACTION: User #" + target.getId() + " (" + target.getEmail() + ") was UNBANNED by " + admin.getEmail());
        return ResponseEntity.ok("User unbanned.");
    }

    public record AdminDeletePostRequest(String reason) {}
    public record AdminDeletedPostResponse(
            Long id, String title, String authorEmail, boolean isPromoted,
            int score, String adminJustification, String createdAt, String imagePath
    ) {}


    // 1. Admin Soft-Delete Post (Mandatory reason if on Main)
    @DeleteMapping("/api/admin/posts/{postId}")
    public ResponseEntity<?> adminDeletePost(
            @PathVariable Long postId,
            @RequestBody(required = false) AdminDeletePostRequest request,
            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
            HttpServletRequest httpRequest) {

        User admin = verifyAdminAccess(sessionToken, httpRequest);
        if (admin == null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Forbidden: Admin access required.");
        }

        Optional<com.example.app.entity.Post> postOpt = postRepository.findById(postId);
        if (postOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Post not found.");
        }

        com.example.app.entity.Post post = postOpt.get();
        if (post.isDeleted()) {
            return ResponseEntity.badRequest().body("Post is already deleted.");
        }

        String rawReason = (request != null && request.reason() != null) ? request.reason().trim() : "";
        if (!rawReason.isBlank()) {
            post.setAdminJustification(rawReason); // Store raw text
        }

        // Strict Rule: Deleting from Main feed REQUIRES a justification reason!
        if (post.isPromoted() && rawReason.isBlank()) {
            return ResponseEntity.badRequest().body("Deleting a post from the Main feed requires a mandatory text justification.");
        }

        if (!rawReason.isBlank()) {
            String safeReason = org.springframework.web.util.HtmlUtils.htmlEscape(rawReason);
            post.setAdminJustification(safeReason);
        }

        post.setDeleted(true);
        postRepository.save(post);

        String ip = RateLimitingService.getClientIp(httpRequest);
        String ua = httpRequest.getHeader("User-Agent");
        userLogService.logEvent(admin.getId(), "POST_DELETED_BY_ADMIN", ip, ua);

        System.out.println("ADMIN MODERATION: Post #" + post.getId() + " deleted by " + admin.getEmail() +
                (post.isPromoted() ? " [Reason: " + post.getAdminJustification() + "]" : " [From Waiting Queue]"));

        return ResponseEntity.ok("Post soft-deleted by administrator.");
    }

    // 2. Get all soft-deleted posts for restoration
    @GetMapping("/api/admin/posts/deleted")
    public ResponseEntity<?> getDeletedPosts(
            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
            HttpServletRequest httpRequest) {

        User admin = verifyAdminAccess(sessionToken, httpRequest);
        if (admin == null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Forbidden.");
        }

        List<com.example.app.entity.Post> deleted = postRepository.findAllByIsDeletedTrueOrderByCreatedAtDesc();

        List<AdminDeletedPostResponse> response = deleted.stream().map(p -> {
            String email = userRepository.findById(p.getUserId()).map(User::getEmail).orElse("Unknown");
            return new AdminDeletedPostResponse(
                    p.getId(), p.getTitle(), email, p.isPromoted(),
                    p.getScore(), p.getAdminJustification(), p.getCreatedAt().toString(),
                    p.getImagePath()
            );
        }).toList();

        return ResponseEntity.ok(response);
    }

    // 3. Restore a soft-deleted post
    @PostMapping("/api/admin/posts/{postId}/restore")
    public ResponseEntity<?> restorePost(
            @PathVariable Long postId,
            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
            HttpServletRequest httpRequest) {

        User admin = verifyAdminAccess(sessionToken, httpRequest);
        if (admin == null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Forbidden.");
        }

        Optional<com.example.app.entity.Post> postOpt = postRepository.findById(postId);
        if (postOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Post not found.");
        }

        com.example.app.entity.Post post = postOpt.get();
        post.setDeleted(false);
        post.setAdminJustification(null); // Clear old justification upon restoration
        postRepository.save(post);

        String ip = RateLimitingService.getClientIp(httpRequest);
        String ua = httpRequest.getHeader("User-Agent");
        userLogService.logEvent(admin.getId(), "POST_RESTORED_BY_ADMIN", ip, ua);

        System.out.println("ADMIN MODERATION: Post #" + post.getId() + " RESTORED by " + admin.getEmail());
        return ResponseEntity.ok("Post restored successfully.");
    }

    @DeleteMapping("/api/admin/posts/{postId}/image")
    public ResponseEntity<?> purgePostImage(
            @PathVariable Long postId,
            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
            HttpServletRequest httpRequest) {

        User admin = verifyAdminAccess(sessionToken, httpRequest);
        if (admin == null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Forbidden: Admin access required.");
        }

        Optional<com.example.app.entity.Post> postOpt = postRepository.findById(postId);
        if (postOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Post not found.");
        }

        com.example.app.entity.Post post = postOpt.get();
        String currentPath = post.getImagePath();

        if (currentPath == null || currentPath.equals("[REMOVED]")) {
            return ResponseEntity.badRequest().body("Image file has already been purged.");
        }

        // Extract filename (e.g. from "/api/images/uuid.png" or "uploads/uuid.png")
        String filename = currentPath.substring(currentPath.lastIndexOf('/') + 1);

        // Path Traversal Security Regex
        if (!filename.matches("^[a-f0-9\\-]+\\.(png|jpg|jpeg|webp|gif)$")) {
            return ResponseEntity.badRequest().body("Invalid filename structure.");
        }

        try {
            java.nio.file.Path filePath = java.nio.file.Paths.get("uploads").resolve(filename).normalize();

            // Secure Shredding: overwrite with zeros before deletion
            if (java.nio.file.Files.exists(filePath)) {
                long size = java.nio.file.Files.size(filePath);
                if (size > 0 && size < 20 * 1024 * 1024) {
                    byte[] zeros = new byte[(int) size];
                    java.nio.file.Files.write(filePath, zeros);
                }
                java.nio.file.Files.delete(filePath);
            }

            // Update database marker
            post.setImagePath("[REMOVED]");
            postRepository.save(post);

            String ip = RateLimitingService.getClientIp(httpRequest);
            String ua = httpRequest.getHeader("User-Agent");
            userLogService.logEvent(admin.getId(), "IMAGE_PURGED_BY_ADMIN", ip, ua);

            System.out.println("SECURITY PURGE: Image file " + filename + " shredded from disk by Admin " + admin.getEmail());
            return ResponseEntity.ok("Image successfully shredded from disk.");

        } catch (java.io.IOException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Failed to delete file from disk.");
        }
    }

}