package com.example.app.dto;

public final class UserDtos {
    private UserDtos() {}

    public record UserProfileResponse(String email, String createdAt, boolean is2faEnabled, long remainingRecoveryCodes, boolean isAdmin) {}
    public record SessionResponse(Long id, String ipAddress, String deviceName, String lastAccessedAt, boolean isCurrent) {}



}