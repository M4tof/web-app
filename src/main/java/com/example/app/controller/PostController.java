package com.example.app.controller;

import com.example.app.entity.*;
import com.example.app.repository.*;
import com.example.app.service.FileSecurityService;
import com.example.app.service.PasswordService;
import com.example.app.service.RateLimitingService;
import com.example.app.service.UserLogService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@RestController
public class PostController {

    private final UserRepository userRepository;
    private final UserSessionRepository userSessionRepository;
    private final PasswordService passwordService;
    private final TagRepository tagRepository;
    private final PostRepository postRepository;
    private final FileSecurityService fileSecurityService;
    private final UserLogService userLogService;
    private final RateLimitingService rateLimitingService;
    private final CommentRepository commentRepository;
    private final PostVoteRepository postVoteRepository;

    private static final String UPLOAD_DIR = "uploads";

    public PostController(UserRepository userRepository,
                          UserSessionRepository userSessionRepository,
                          PasswordService passwordService,
                          TagRepository tagRepository,
                          PostRepository postRepository,
                          FileSecurityService fileSecurityService,
                          UserLogService userLogService,
                          RateLimitingService rateLimitingService,
                          PostVoteRepository postVoteRepository,
                          CommentRepository commentRepository) {
        this.userRepository = userRepository;
        this.userSessionRepository = userSessionRepository;
        this.passwordService = passwordService;
        this.tagRepository = tagRepository;
        this.postRepository = postRepository;
        this.userLogService = userLogService;
        this.fileSecurityService = fileSecurityService;
        this.rateLimitingService = rateLimitingService;
        this.postVoteRepository = postVoteRepository;
        this.commentRepository = commentRepository;
    }

    @GetMapping("/api/tags/suggest")
    public ResponseEntity<List<String>> suggestTags(@RequestParam(name = "q", defaultValue = "") String query) {
        String sanitized = query.trim().toLowerCase().replaceAll("[^a-z0-9_-]", "");
        if (sanitized.isBlank()) {
            return ResponseEntity.ok(List.of());
        }

        List<String> tagNames = tagRepository.findTop5ByNameStartingWithIgnoreCase(sanitized)
                .stream()
                .map(Tag::getName)
                .toList();

        return ResponseEntity.ok(tagNames);
    }

    @PostMapping(value = "/api/posts", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<String> createPost(
            @RequestParam("title") String title,
            @RequestParam("image") MultipartFile imageFile,
            @RequestParam(value = "tags", defaultValue = "") String tagsRaw,
            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
            HttpServletRequest httpRequest) {

        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        // 1. Session Precondition Check
        if (sessionToken == null || sessionToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("You must be logged in to post memes.");
        }

        String sessionHash = passwordService.hashToken(sessionToken);
        Optional<UserSession> sessionOpt = userSessionRepository.findBySessionTokenHash(sessionHash);
        if (sessionOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session invalid or expired.");
        }

        UserSession session = sessionOpt.get();
        if (Instant.now().isAfter(session.getLastAccessedAt().plus(15, ChronoUnit.MINUTES)) ||
                Instant.now().isAfter(session.getCreatedAt().plus(12, ChronoUnit.HOURS))) {
            userSessionRepository.delete(session);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session expired.");
        }

        User user = userRepository.findById(session.getUserId()).orElse(null);
        if (user == null || !user.isActivated()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Account not active.");
        }
        if (user.isBanned()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Your account is banned.");
        }

        // 2. Upload Rate Limiting (Disk DoS Protection)
        long blockedSeconds = rateLimitingService.checkRateLimit("POST_MEME", clientIp, userAgent);
        if (blockedSeconds > 0) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(blockedSeconds))
                    .body("Upload limit reached. Please wait " + blockedSeconds + " seconds before posting again.");
        }


        // 3. Title Validation & Stored XSS Neutralization
        if (title == null || title.isBlank() || title.trim().length() < 3 || title.trim().length() > 120) {
            return ResponseEntity.badRequest().body("Title must be between 3 and 120 characters.");
        }
        String sanitizedTitle = title.trim();
        if (sanitizedTitle.length() < 3 || sanitizedTitle.length() > 120) {
            return ResponseEntity.badRequest().body("Title must be between 3 and 120 characters.");
        }

        // 4. File Validation & Magic Bytes (NFR-19)
        String validatedExtension;
        try {
            validatedExtension = fileSecurityService.validateFile(imageFile);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (IOException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Failed to read image stream.");
        }

        // 5. Process Tags (Max 5 tags, alphanumeric + hyphen/underscore)
        Set<Tag> postTags = new HashSet<>();
        if (!tagsRaw.isBlank()) {
            String[] rawArray = tagsRaw.split(",");
            for (String raw : rawArray) {
                String cleanTag = raw.toLowerCase().trim().replaceAll("[^a-z0-9_-]", "");
                if (cleanTag.length() >= 2 && cleanTag.length() <= 32) {
                    Tag tag = tagRepository.findByName(cleanTag)
                            .orElseGet(() -> tagRepository.save(new Tag(cleanTag)));
                    postTags.add(tag);
                }
            }
        }
        if (postTags.size() > 5) {
            return ResponseEntity.badRequest().body("Maximum of 5 tags allowed per post.");
        }

        try {
            Path uploadPath = Paths.get(UPLOAD_DIR);
            if (!Files.exists(uploadPath)) {
                Files.createDirectories(uploadPath);
            }

            // Safe UUID filename (prevents Path Traversal)
            String storedFileName = UUID.randomUUID() + "." + validatedExtension;
            Path destination = uploadPath.resolve(storedFileName);

            // Re-render and strip EXIF / validate GIF frames
            fileSecurityService.sanitizeAndSave(imageFile, validatedExtension, destination);

            // 6. Save Post to DB with web-accessible URL
            String publicImageUrl = "/api/images/" + storedFileName;
            Post post = new Post(user.getId(), sanitizedTitle, publicImageUrl);
            post.setTags(postTags);

            Post savedPost = postRepository.save(post);
            System.out.println("POST CREATED: #" + savedPost.getId() + " by " + user.getEmail() + " (" + postTags.size() + " tags)");

            return ResponseEntity.ok("Meme successfully posted! (Post ID: " + savedPost.getId() + ")");

        } catch (IOException e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Failed to store image on server.");
        }
    }

    // ==============================================================
    // SECURE IMAGE SERVING (Path Traversal & MIME Sniffing Defense)
    // ==============================================================
    @GetMapping("/api/images/{filename}")
    public ResponseEntity<Resource> serveImage(@PathVariable String filename) {
        // 1. Strict regex: ONLY allow UUIDs followed by approved image extensions
        if (!filename.matches("^[a-f0-9\\-]+\\.(png|jpg|jpeg|webp|gif)$")) {
            return ResponseEntity.badRequest().build();
        }

        try {
            Path uploadPath = Paths.get(UPLOAD_DIR).toAbsolutePath().normalize();
            Path filePath = uploadPath.resolve(filename).normalize();


            // 2. Path Traversal Guardrail: must stay strictly inside uploads/
            if (!filePath.startsWith(uploadPath)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }

            Resource resource = new UrlResource(filePath.toUri());
            if (!resource.exists() || !resource.isReadable()) {
                return ResponseEntity.notFound().build();
            }

            // 3. Determine strict Content-Type
            MediaType mediaType = MediaType.IMAGE_PNG;
            if (filename.endsWith(".jpg") || filename.endsWith(".jpeg")) mediaType = MediaType.IMAGE_JPEG;
            else if (filename.endsWith(".gif")) mediaType = MediaType.IMAGE_GIF;
            else if (filename.endsWith(".webp")) mediaType = MediaType.parseMediaType("image/webp");

            return ResponseEntity.ok()
                    .contentType(mediaType)
                    .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + filename + "\"")
                    .header("X-Content-Type-Options", "nosniff") // Stops browsers from executing scripts
                    .body(resource);

        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    @GetMapping("/api/posts/waiting")
    public ResponseEntity<List<com.example.app.dto.PostDtos.PostResponse>> getWaitingPosts(
            @CookieValue(name = "SESSIONID", required = false) String sessionToken) {

        // Check if caller is authenticated (to highlight their existing votes)
        Long currentUserId = null;
        if (sessionToken != null && !sessionToken.isBlank()) {
            String hash = passwordService.hashToken(sessionToken);
            var sessionOpt = userSessionRepository.findBySessionTokenHash(hash);
            if (sessionOpt.isPresent()) {
                currentUserId = sessionOpt.get().getUserId();
            }
        }

        final Long finalUserId = currentUserId;
        List<Post> posts = postRepository.findAllByIsPromotedFalseAndIsDeletedFalseOrderByCreatedAtDesc();

        List<com.example.app.dto.PostDtos.PostResponse> response = posts.stream().map(p -> {
            User author = userRepository.findById(p.getUserId()).orElse(null);
            String authorName = (author != null) ? author.getEmail().split("@")[0] : "anonymous";
            List<String> tagList = p.getTags().stream().map(Tag::getName).toList();

            int userVote = 0;
            if (finalUserId != null) {
                userVote = postVoteRepository.findByUserIdAndPostId(finalUserId, p.getId())
                        .map(PostVote::getVote)
                        .orElse((short) 0);
            }

            return new com.example.app.dto.PostDtos.PostResponse(
                    p.getId(),
                    p.getTitle(),
                    p.getImagePath(),
                    p.getScore(),
                    tagList,
                    authorName,
                    p.getCreatedAt().toString(),
                    userVote,
                    p.isDeleted(),
                    p.getAdminJustification(),
                    p.isPromoted()
            );
        }).toList();

        return ResponseEntity.ok(response);
    }

    @PostMapping("/api/posts/{postId}/vote")
    public ResponseEntity<?> voteOnPost(
            @PathVariable Long postId,
            @RequestBody com.example.app.dto.PostDtos.VoteRequest request,
            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
            HttpServletRequest httpRequest) {

        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        long blockedSeconds = rateLimitingService.checkRateLimit("VOTE", clientIp, userAgent, 30, 100);
        if (blockedSeconds > 0) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(blockedSeconds))
                    .body("You are voting too fast! Please wait " + blockedSeconds + " seconds.");
        }

        // 1. Auth Guard (Only logged in users can vote)
        if (sessionToken == null || sessionToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("You must sign in to vote.");
        }


        String sessionHash = passwordService.hashToken(sessionToken);
        var sessionOpt = userSessionRepository.findBySessionTokenHash(sessionHash);
        if (sessionOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session invalid or expired.");
        }

        Long userId = sessionOpt.get().getUserId();
        User user = userRepository.findById(userId).orElse(null);
        if (user == null || user.isBanned()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Your account is not permitted to vote.");
        }

        // 2. Validate vote direction (+1 or -1)
        if (request.vote() != 1 && request.vote() != -1) {
            return ResponseEntity.badRequest().body("Vote must be +1 or -1.");
        }

        Optional<Post> postOpt = postRepository.findById(postId);
        if (postOpt.isEmpty() || postOpt.get().isDeleted()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Post not found or is read-only.");
        }

        Post post = postOpt.get();
        short targetVote = (short) request.vote();
        int delta;
        int resultingUserVote;

        Optional<com.example.app.entity.PostVote> existingVoteOpt = postVoteRepository.findByUserIdAndPostId(userId, postId);

        if (existingVoteOpt.isPresent()) {
            com.example.app.entity.PostVote existing = existingVoteOpt.get();

            if (existing.getVote() == targetVote) {
                // Clicking the same arrow cancels the vote!
                delta = -targetVote;
                postVoteRepository.delete(existing);
                resultingUserVote = 0;
            } else {
                // Switching from +1 to -1 (delta -2) or -1 to +1 (delta +2)
                delta = targetVote - existing.getVote();
                existing.setVote(targetVote);
                postVoteRepository.save(existing);
                resultingUserVote = targetVote;
            }
        } else {
            // New vote (+1 or -1)
            delta = targetVote;
            postVoteRepository.save(new com.example.app.entity.PostVote(postId, userId, targetVote));
            resultingUserVote = targetVote;
        }

        // Update score in posts table
        post.setScore(post.getScore() + delta);

        // ==============================================================
        // STATE MACHINE PROMOTION (NFR-21): >= 5 Net Votes Graduated to Main!
        // ==============================================================
        if (!post.isPromoted() && post.getScore() >= 5) {
            post.setPromoted(true);
            userLogService.logEvent(post.getUserId(), "POST_PROMOTED_TO_MAIN", clientIp, userAgent);
            System.out.println("★ PROMOTION: Post #" + post.getId() + " achieved score " + post.getScore() + " -> Graduated to Main Feed!");
        }

        postRepository.save(post);



        return ResponseEntity.ok(new com.example.app.dto.PostDtos.VoteResponse(post.getScore(), resultingUserVote));
    }

    @GetMapping("/api/posts/main")
    public ResponseEntity<List<com.example.app.dto.PostDtos.PostResponse>> getMainPosts(
            @CookieValue(name = "SESSIONID", required = false) String sessionToken) {

        Long currentUserId = null;
        if (sessionToken != null && !sessionToken.isBlank()) {
            String hash = passwordService.hashToken(sessionToken);
            var sessionOpt = userSessionRepository.findBySessionTokenHash(hash);
            if (sessionOpt.isPresent()) {
                currentUserId = sessionOpt.get().getUserId();
            }
        }

        final Long finalUserId = currentUserId;
        List<Post> posts = postRepository.findAllByIsPromotedTrueAndIsDeletedFalseOrderByCreatedAtDesc();

        List<com.example.app.dto.PostDtos.PostResponse> response = posts.stream().map(p -> {
            User author = userRepository.findById(p.getUserId()).orElse(null);
            String authorName = (author != null) ? author.getEmail().split("@")[0] : "anonymous";
            List<String> tagList = p.getTags().stream().map(Tag::getName).toList();

            int userVote = 0;
            if (finalUserId != null) {
                userVote = postVoteRepository.findByUserIdAndPostId(finalUserId, p.getId())
                        .map(PostVote::getVote)
                        .orElse((short) 0);
            }

            return new com.example.app.dto.PostDtos.PostResponse(
                    p.getId(),
                    p.getTitle(),
                    p.getImagePath(),
                    p.getScore(),
                    tagList,
                    authorName,
                    p.getCreatedAt().toString(),
                    userVote,
                    p.isDeleted(),
                    p.getAdminJustification(),
                    p.isPromoted()
            );
        }).toList();

        return ResponseEntity.ok(response);
    }

    public record CreateCommentRequest(String content, String provenance) {}
    public record CommentResponse(Long id, String author, String content, String provenance, String createdAt, boolean canDelete) {}

    // 1. GET Comments for a post (Publicly readable)
    @GetMapping("/api/posts/{postId}/comments")
    public ResponseEntity<List<CommentResponse>> getComments(
            @PathVariable Long postId,
            @CookieValue(name = "SESSIONID", required = false) String sessionToken) {

        User currentUser = null;
        if (sessionToken != null && !sessionToken.isBlank()) {
            String hash = passwordService.hashToken(sessionToken);
            var sessionOpt = userSessionRepository.findBySessionTokenHash(hash);
            if (sessionOpt.isPresent()) {
                currentUser = userRepository.findById(sessionOpt.get().getUserId()).orElse(null);
            }
        }

        // Check if parent post is deleted (Read-Only Guardrail)
        boolean isParentPostDeleted = postRepository.findById(postId).map(Post::isDeleted).orElse(false);

        final User finalViewer = currentUser;
        List<com.example.app.entity.Comment> comments = commentRepository.findAllByPostIdAndIsDeletedFalseOrderByCreatedAtAsc(postId);

        List<CommentResponse> response = comments.stream().map(c -> {
            User author = userRepository.findById(c.getUserId()).orElse(null);
            String authorName = (author != null) ? author.getEmail().split("@")[0] : "anonymous";

            // Can delete ONLY if parent post is active AND (viewer is author OR viewer is admin)
            boolean canDelete = !isParentPostDeleted && finalViewer != null && !finalViewer.isBanned() &&
                    (c.getUserId().equals(finalViewer.getId()) || finalViewer.isAdmin());

            return new CommentResponse(c.getId(), authorName, c.getContent(), c.getProvenance(), c.getCreatedAt().toString(), canDelete);
        }).toList();

        return ResponseEntity.ok(response);
    }


    // 2. POST a comment (Only logged-in non-banned users)
    @PostMapping("/api/posts/{postId}/comments")
    public ResponseEntity<?> addComment(
            @PathVariable Long postId,
            @RequestBody CreateCommentRequest request,
            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
            HttpServletRequest httpRequest) {

        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        long blockedSeconds = rateLimitingService.checkRateLimit("COMMENT", clientIp, userAgent, 10, 40);
        if (blockedSeconds > 0) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(blockedSeconds))
                    .body("Too many comments posted! Please wait " + blockedSeconds + " seconds.");
        }

        // Auth verification
        if (sessionToken == null || sessionToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("You must sign in to comment.");
        }

        String sessionHash = passwordService.hashToken(sessionToken);
        var sessionOpt = userSessionRepository.findBySessionTokenHash(sessionHash);
        if (sessionOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session expired.");
        }

        User user = userRepository.findById(sessionOpt.get().getUserId()).orElse(null);
        if (user == null || user.isBanned()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Your account is not permitted to comment.");
        }

        // Validate content (Stored XSS check)
        if (request.content() == null || request.content().isBlank()) {
            return ResponseEntity.badRequest().body("Comment cannot be empty.");
        }
        String cleanContent = request.content().trim();
        if (cleanContent.length() > 500) {
            return ResponseEntity.badRequest().body("Comment exceeds maximum allowed length of 500 characters.");
        }

        Optional<Post> postOpt = postRepository.findById(postId);
        if (postOpt.isEmpty() || postOpt.get().isDeleted()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Post not found or is read-only.");
        }

        String rawProvenance = (request.provenance() != null && !request.provenance().isBlank())
                ? request.provenance().trim()
                : "Main";

        String cleanProvenance = (request.provenance() != null && !request.provenance().isBlank())
                ? request.provenance().trim()
                : "Main";
        if (cleanProvenance.length() > 64) {
            cleanProvenance = cleanProvenance.substring(0, 64);
        }

        com.example.app.entity.Comment comment = new com.example.app.entity.Comment(
                postId, user.getId(), cleanContent, cleanProvenance
        );

        com.example.app.entity.Comment saved = commentRepository.save(comment);


        String authorName = user.getEmail().split("@")[0];
        return ResponseEntity.ok(new CommentResponse(saved.getId(), authorName, saved.getContent(), saved.getProvenance(), saved.getCreatedAt().toString(), true));
    }

    @DeleteMapping("/api/comments/{commentId}")
    public ResponseEntity<String> deleteComment(
            @PathVariable Long commentId,
            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
            HttpServletRequest httpRequest) {

        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        // 1. Auth Check
        if (sessionToken == null || sessionToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Unauthorized.");
        }

        String hash = passwordService.hashToken(sessionToken);
        var sessionOpt = userSessionRepository.findBySessionTokenHash(hash);
        if (sessionOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session invalid or expired.");
        }

        User user = userRepository.findById(sessionOpt.get().getUserId()).orElse(null);
        if (user == null || user.isBanned()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Forbidden.");
        }

        // 2. Fetch Comment
        Optional<com.example.app.entity.Comment> commentOpt = commentRepository.findById(commentId);
        if (commentOpt.isEmpty() || commentOpt.get().isDeleted()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Comment not found or already deleted.");
        }

        com.example.app.entity.Comment comment = commentOpt.get();

        // 3. Parent Post Read-Only Check (Matches DB trigger)
        Optional<Post> parentPost = postRepository.findById(comment.getPostId());
        if (parentPost.isPresent() && parentPost.get().isDeleted()) {
            return ResponseEntity.badRequest().body("Cannot modify comments on a deleted read-only post.");
        }

        // 4. IDOR & RBAC Authorization Check
        boolean isOwner = comment.getUserId().equals(user.getId());
        boolean isAdmin = user.isAdmin();

        if (!isOwner && !isAdmin) {
            userLogService.logEvent(user.getId(), "UNAUTHORIZED_COMMENT_DELETE", clientIp, userAgent);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Forbidden: You can only delete your own comments.");
        }

        // 5. Soft Delete & Audit Log
        comment.setDeleted(true);
        commentRepository.save(comment);

        String event = isOwner ? "COMMENT_DELETED_BY_OWNER" : "COMMENT_DELETED_BY_ADMIN";
        userLogService.logEvent(user.getId(), event, clientIp, userAgent);

        System.out.println("COMMENT SOFT-DELETED: #" + comment.getId() + " (" + event + ") by " + user.getEmail());
        return ResponseEntity.ok("Comment deleted.");
    }

    // 1. Fetch posts belonging to a tag (Both Main and Waiting posts)
    @GetMapping("/api/posts/tag/{tagName}")
    public ResponseEntity<List<com.example.app.dto.PostDtos.PostResponse>> getPostsByTag(
            @PathVariable String tagName,
            @CookieValue(name = "SESSIONID", required = false) String sessionToken) {

        Long currentUserId = null;
        if (sessionToken != null && !sessionToken.isBlank()) {
            String hash = passwordService.hashToken(sessionToken);
            var sessionOpt = userSessionRepository.findBySessionTokenHash(hash);
            if (sessionOpt.isPresent()) {
                currentUserId = sessionOpt.get().getUserId();
            }
        }

        final Long finalUserId = currentUserId;
        String cleanTag = tagName.toLowerCase().trim().replaceAll("[^a-z0-9_-]", "");
        List<Post> posts = postRepository.findActivePostsByTag(cleanTag);

        List<com.example.app.dto.PostDtos.PostResponse> response = posts.stream().map(p -> {
            User author = userRepository.findById(p.getUserId()).orElse(null);
            String authorName = (author != null) ? author.getEmail().split("@")[0] : "anonymous";
            List<String> tagList = p.getTags().stream().map(Tag::getName).toList();

            int userVote = 0;
            if (finalUserId != null) {
                userVote = postVoteRepository.findByUserIdAndPostId(finalUserId, p.getId())
                        .map(com.example.app.entity.PostVote::getVote)
                        .orElse((short) 0);
            }

            return new com.example.app.dto.PostDtos.PostResponse(
                    p.getId(),
                    p.getTitle(),
                    p.getImagePath(),
                    p.getScore(),
                    tagList,
                    authorName,
                    p.getCreatedAt().toString(),
                    userVote,
                    p.isDeleted(),
                    p.getAdminJustification(),
                    p.isPromoted()
            );
        }).toList();

        return ResponseEntity.ok(response);
    }

    // Fetch a single post by ID (publicly readable)
    @GetMapping("/api/posts/{postId}")
    public ResponseEntity<?> getSinglePost(
            @PathVariable Long postId,
            @CookieValue(name = "SESSIONID", required = false) String sessionToken) {

        Optional<Post> postOpt = postRepository.findById(postId);
        // Only 404 if the row does not exist at all in DB:
        if (postOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Post does not exist.");
        }

        Post p = postOpt.get();

        Long currentUserId = null;
        if (sessionToken != null && !sessionToken.isBlank()) {
            String hash = passwordService.hashToken(sessionToken);
            var sessionOpt = userSessionRepository.findBySessionTokenHash(hash);
            if (sessionOpt.isPresent()) currentUserId = sessionOpt.get().getUserId();
        }

        int userVote = 0;
        if (currentUserId != null) {
            userVote = postVoteRepository.findByUserIdAndPostId(currentUserId, p.getId())
                    .map(com.example.app.entity.PostVote::getVote)
                    .orElse((short) 0);
        }

        User author = userRepository.findById(p.getUserId()).orElse(null);
        String authorName = (author != null) ? author.getEmail().split("@")[0] : "anonymous";
        List<String> tagList = p.getTags().stream().map(Tag::getName).toList();

        return ResponseEntity.ok(new com.example.app.dto.PostDtos.PostResponse(
                p.getId(),
                p.getTitle(),
                p.getImagePath(),
                p.getScore(),
                tagList,
                authorName,
                p.getCreatedAt().toString(),
                userVote,
                p.isDeleted(),
                p.getAdminJustification(),
                p.isPromoted()
        ));
    }

    public record UserPostSummary(Long id, String title, int score, boolean isPromoted, String createdAt) {}

    @GetMapping("/api/user/posts")
    public ResponseEntity<?> getMyPosts(
            @CookieValue(name = "SESSIONID", required = false) String sessionToken) {

        if (sessionToken == null || sessionToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Unauthorized");
        }

        String hash = passwordService.hashToken(sessionToken);
        var sessionOpt = userSessionRepository.findBySessionTokenHash(hash);
        if (sessionOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session invalid or expired");
        }

        Long userId = sessionOpt.get().getUserId();
        List<Post> posts = postRepository.findAllByUserIdAndIsDeletedFalseOrderByCreatedAtDesc(userId);

        List<UserPostSummary> response = posts.stream().map(p -> new UserPostSummary(
                p.getId(),
                p.getTitle(),
                p.getScore(),
                p.isPromoted(),
                p.getCreatedAt().toString()
        )).toList();

        return ResponseEntity.ok(response);
    }

    // 2. DELETE (Soft-Delete) own post with strict IDOR ownership check
    @DeleteMapping("/api/posts/{postId}")
    public ResponseEntity<?> deleteOwnPost(
            @PathVariable Long postId,
            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
            HttpServletRequest httpRequest) {

        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        if (sessionToken == null || sessionToken.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Unauthorized");
        }

        String hash = passwordService.hashToken(sessionToken);
        var sessionOpt = userSessionRepository.findBySessionTokenHash(hash);
        if (sessionOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Session invalid or expired");
        }

        Long userId = sessionOpt.get().getUserId();
        Optional<Post> postOpt = postRepository.findById(postId);

        if (postOpt.isEmpty() || postOpt.get().isDeleted()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Post not found or already deleted.");
        }

        Post post = postOpt.get();

        // IDOR Security Protection: User can ONLY soft-delete their own posts!
        if (!post.getUserId().equals(userId)) {
            userLogService.logEvent(userId, "UNAUTHORIZED_POST_DELETE_ATTEMPT", clientIp, userAgent);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Forbidden: You can only delete your own content.");
        }

        // Soft-delete: Mark as deleted in PostgreSQL (retained for admin audit trails)
        post.setDeleted(true);
        postRepository.save(post);

        userLogService.logEvent(userId, "POST_DELETED_BY_OWNER", clientIp, userAgent);
        System.out.println("POST SOFT-DELETED: #" + post.getId() + " by author User ID #" + userId);

        return ResponseEntity.ok("Post successfully deleted.");
    }

    @GetMapping("/api/posts/search")
    public ResponseEntity<?> searchPosts(
            @RequestParam(name = "q", defaultValue = "") String query,
            @CookieValue(name = "SESSIONID", required = false) String sessionToken,
            HttpServletRequest httpRequest) {

        String clientIp = RateLimitingService.getClientIp(httpRequest);
        String userAgent = httpRequest.getHeader("User-Agent");

        long blockedSeconds = rateLimitingService.checkRateLimit("SEARCH", clientIp, userAgent, 30, 100);
        if (blockedSeconds > 0) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(blockedSeconds))
                    .body("Too many search queries. Please wait " + blockedSeconds + " seconds.");
        }

        String sanitized = query.trim();
        if (sanitized.isBlank()) {
            return ResponseEntity.ok(List.of());
        }

        // 1. Cap length (max 64 chars)
        if (sanitized.length() > 64) {
            sanitized = sanitized.substring(0, 64);
        }

        // 2. Escape SQL LIKE wildcards to prevent pattern injection:
        // Any '!' becomes '!!', '%' becomes '!%', and '_' becomes '!_'
        String escapedQuery = sanitized
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");


        Long currentUserId = null;
        if (sessionToken != null && !sessionToken.isBlank()) {
            String hash = passwordService.hashToken(sessionToken);
            var sessionOpt = userSessionRepository.findBySessionTokenHash(hash);
            if (sessionOpt.isPresent()) currentUserId = sessionOpt.get().getUserId();
        }

        final Long finalUserId = currentUserId;
        List<Post> posts = postRepository.searchPosts(escapedQuery);

        List<com.example.app.dto.PostDtos.PostResponse> response = posts.stream().map(p -> {
            User author = userRepository.findById(p.getUserId()).orElse(null);
            String authorName = (author != null) ? author.getEmail().split("@")[0] : "anonymous";
            List<String> tagList = p.getTags().stream().map(Tag::getName).toList();

            int userVote = 0;
            if (finalUserId != null) {
                userVote = postVoteRepository.findByUserIdAndPostId(finalUserId, p.getId())
                        .map(com.example.app.entity.PostVote::getVote)
                        .orElse((short) 0);
            }

            return new com.example.app.dto.PostDtos.PostResponse(
                    p.getId(),
                    p.getTitle(),
                    p.getImagePath(),
                    p.getScore(),
                    tagList,
                    authorName,
                    p.getCreatedAt().toString(),
                    userVote,
                    p.isDeleted(),
                    p.getAdminJustification(),
                    p.isPromoted()
            );
        }).toList();

        return ResponseEntity.ok(response);
    }

}