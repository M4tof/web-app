package com.example.app.dto;

public final class UserDtos {
    private UserDtos() {}

    public record UserProfileResponse(String email, String createdAt) {}
    public record SessionResponse(Long id, String ipAddress, String deviceName, String lastAccessedAt, boolean isCurrent) {}
}