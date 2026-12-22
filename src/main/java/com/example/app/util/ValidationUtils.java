package com.example.app.util;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

public final class ValidationUtils {

    private ValidationUtils() {}

    // Mirrors frontend strict email regex + RFC 5321 254-char max
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}$"
    );

    // Mirrors frontend password complexity regexes
    private static final Pattern HAS_UPPER = Pattern.compile("[A-Z]");
    private static final Pattern HAS_LOWER = Pattern.compile("[a-z]");
    private static final Pattern HAS_DIGIT = Pattern.compile("[0-9]");
    private static final Pattern HAS_SPECIAL = Pattern.compile("[@$!%*?&#^()_+\\-=\\[\\]{}|;:,.<>]");

    /**
     * Validates email format and RFC 5321 length cap.
     * @return null if valid, or error message if invalid.
     */
    public static String validateEmail(String email) {
        if (email == null || email.isBlank()) {
            return "Email address is required.";
        }
        String trimmed = email.trim();
        if (trimmed.length() > 254) {
            return "Email address cannot exceed 254 characters.";
        }
        if (!EMAIL_PATTERN.matcher(trimmed).matches()) {
            return "Invalid email format. Must include a valid domain (e.g., name@domain.com).";
        }
        return null; // Valid
    }

    /**
     * Enforces exact parity with frontend password complexity + byte cap.
     * @return null if valid, or error message if invalid.
     */
    public static String validatePasswordComplexity(String password) {
        if (password == null || password.isEmpty()) {
            return "Password is required.";
        }
        if (password.length() < 8 || password.length() > 64) {
            return "Password must be between 8 and 64 characters.";
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > 256) {
            return "Password exceeds maximum byte limit (256 bytes).";
        }
        if (!HAS_UPPER.matcher(password).find()) {
            return "Password must contain at least one uppercase letter (A-Z).";
        }
        if (!HAS_LOWER.matcher(password).find()) {
            return "Password must contain at least one lowercase letter (a-z).";
        }
        if (!HAS_DIGIT.matcher(password).find()) {
            return "Password must contain at least one number (0-9).";
        }
        if (!HAS_SPECIAL.matcher(password).find()) {
            return "Password must contain at least one special character.";
        }
        return null; // Valid
    }
}