package com.example.app.dto;

import java.util.List;

public final class PostDtos {
    private PostDtos() {}

    public record PostResponse(
            Long id,
            String title,
            String imagePath,
            int score,
            List<String> tags,
            String author,
            String createdAt,
            int userVote,
            boolean isDeleted,
            String adminJustification,
            boolean isPromoted // <--- Added
    ) {}

    public record VoteRequest(int vote) {}
    public record VoteResponse(int newScore, int userVote) {}
}