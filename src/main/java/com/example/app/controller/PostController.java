package com.example.app.controller;

import com.example.app.entity.Post;
import com.example.app.entity.Tag;
import com.example.app.entity.User;
import com.example.app.entity.UserSession;
import com.example.app.repository.PostRepository;
import com.example.app.repository.TagRepository;
import com.example.app.repository.UserRepository;
import com.example.app.repository.UserSessionRepository;
import com.example.app.service.FileSecurityService;
import com.example.app.service.PasswordService;
import com.example.app.service.RateLimitingService;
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
    private final RateLimitingService rateLimitingService; // 1. Injected

    private static final String UPLOAD_DIR = "uploads";

    public PostController(UserRepository userRepository,
                          UserSessionRepository userSessionRepository,
                          PasswordService passwordService,
                          TagRepository tagRepository,
                          PostRepository postRepository,
                          FileSecurityService fileSecurityService,
                          RateLimitingService rateLimitingService) {
        this.userRepository = userRepository;
        this.userSessionRepository = userSessionRepository;
        this.passwordService = passwordService;
        this.tagRepository = tagRepository;
        this.postRepository = postRepository;
        this.fileSecurityService = fileSecurityService;
        this.rateLimitingService = rateLimitingService;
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
        if (title == null || title.isBlank()) {
            return ResponseEntity.badRequest().body("Title is required.");
        }
        String sanitizedTitle = HtmlUtils.htmlEscape(title.trim());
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
}