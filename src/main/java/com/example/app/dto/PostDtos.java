package com.example.app.dto;

import java.util.List;

public final class PostDtos {
    private PostDtos() {}

    // Added: int userVote (1, -1, or 0 if unvoted)
    public record PostResponse(
            Long id,
            String title,
            String imagePath,
            int score,
            List<String> tags,
            String author,
            String createdAt,
            int userVote
    ) {}

    public record VoteRequest(int vote) {}
    public record VoteResponse(int newScore, int userVote) {}
}