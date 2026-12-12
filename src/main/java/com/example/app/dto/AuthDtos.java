package com.example.app.dto;

public final class AuthDtos {
    private AuthDtos() {}

    public record RegisterRequest(String email, String password, String nickname, String captchaId, String captchaAnswer) {}
    public record LoginRequest(String email, String password) {}
    public record ResendRequest(String email) {}
    public record PasswordResetRequest(String email, String captchaId, String captchaAnswer) {}
    public record PasswordResetCompleteRequest(String token, String email, String newPassword) {}
    public record SelfPasswordResetRequest(String currentPassword, String captchaId, String captchaAnswer) {}
    public record LoginResponse(boolean requires2fa, String tempToken, String message) {}
    public record Verify2faLoginRequest(String tempToken, String code, boolean isRecoveryCode) {}
}