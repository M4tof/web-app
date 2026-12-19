package com.example.app.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "post_votes", schema = "app_auth", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"user_id", "post_id"})
})
public class PostVote {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "post_id", nullable = false)
    private Long postId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(nullable = false)
    private short vote; // +1 for upvote, -1 for downvote

    public PostVote() {}

    public PostVote(Long postId, Long userId, short vote) {
        this.postId = postId;
        this.userId = userId;
        this.vote = vote;
    }

    public Long getId() { return id; }
    public Long getPostId() { return postId; }
    public Long getUserId() { return userId; }
    public short getVote() { return vote; }
    public void setVote(short vote) { this.vote = vote; }
}