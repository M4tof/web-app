package com.example.app.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

@Entity
@Table(name = "posts", schema = "app_auth")
public class Post {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(nullable = false)
    private String title;

    @Column(name = "image_path", nullable = false, length = 512)
    private String imagePath;

    @Column(nullable = false)
    private int score = 0;

    @Column(name = "is_promoted", nullable = false)
    private boolean isPromoted = false;

    @Column(name = "is_deleted", nullable = false)
    private boolean isDeleted = false;

    @Column(name = "admin_justification", columnDefinition = "TEXT")
    private String adminJustification;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    // Many-to-Many mapping with Tags table via post_tags junction
    @ManyToMany
    @JoinTable(
            name = "post_tags",
            schema = "app_auth",
            joinColumns = @JoinColumn(name = "post_id"),
            inverseJoinColumns = @JoinColumn(name = "tag_id")
    )
    private Set<Tag> tags = new HashSet<>();

    public Post() {}

    public Post(Long userId, String title, String imagePath) {
        this.userId = userId;
        this.title = title;
        this.imagePath = imagePath;
    }

    // Getters and Setters
    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getImagePath() { return imagePath; }
    public void setImagePath(String imagePath) { this.imagePath = imagePath; }
    public int getScore() { return score; }
    public void setScore(int score) { this.score = score; }
    public boolean isPromoted() { return isPromoted; }
    public void setPromoted(boolean promoted) { isPromoted = promoted; }
    public boolean isDeleted() { return isDeleted; }
    public void setDeleted(boolean deleted) { isDeleted = deleted; }
    public String getAdminJustification() { return adminJustification; }
    public void setAdminJustification(String adminJustification) { this.adminJustification = adminJustification; }
    public Instant getCreatedAt() { return createdAt; }
    public Set<Tag> getTags() { return tags; }
    public void setTags(Set<Tag> tags) { this.tags = tags; }
}