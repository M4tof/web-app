package com.example.app.service;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import org.apache.commons.codec.binary.Base32;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;

@Service
public class TotpService {

    private static final String APP_NAME = "WebSecurityLab";
    private static final int TIME_STEP_SECONDS = 30;
    private static final int DIGITS = 6;
    private static final int MOD_DIVISOR = (int) Math.pow(10, DIGITS);

    private final SecureRandom secureRandom = new SecureRandom();
    private final Base32 base32 = new Base32();

    /**
     * 1. Generates an RFC-compliant 160-bit (20-byte) Base32 secret (32 characters).
     */
    public String generateSecret() {
        byte[] bytes = new byte[20];
        secureRandom.nextBytes(bytes);
        return base32.encodeToString(bytes).replace("=", ""); // clean trailing padding
    }

    /**
     * 2. Builds the standard otpauth:// URI that all mobile authenticator apps parse.
     */
    public String getOtpAuthUri(String secret, String email) {
        String encodedIssuer = URLEncoder.encode(APP_NAME, StandardCharsets.UTF_8);
        String encodedAccount = URLEncoder.encode(email, StandardCharsets.UTF_8);

        return "otpauth://totp/" + encodedIssuer + ":" + encodedAccount +
                "?secret=" + secret +
                "&issuer=" + encodedIssuer +
                "&algorithm=SHA1&digits=6&period=" + TIME_STEP_SECONDS;
    }

    /**
     * 3. Renders the QR code into a Base64 PNG data URL.
     */
    public String generateQrCodeBase64(String otpAuthUri) {
        try {
            QRCodeWriter qrWriter = new QRCodeWriter();
            BitMatrix bitMatrix = qrWriter.encode(otpAuthUri, BarcodeFormat.QR_CODE, 220, 220);

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            MatrixToImageWriter.writeToStream(bitMatrix, "PNG", baos);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(baos.toByteArray());
        } catch (Exception e) {
            throw new RuntimeException("Failed to generate QR code", e);
        }
    }

    /**
     * 4. Verifies the user's 6-digit code against the Base32 secret.
     * Checks current time step (T), previous step (T-1), and next step (T+1) for clock drift.
     */
    public boolean verifyCode(String base32Secret, String inputCode) {
        if (base32Secret == null || inputCode == null) return false;

        String sanitized = inputCode.trim().replaceAll("\\s+", "");
        if (sanitized.length() != 6 || !sanitized.matches("\\d{6}")) {
            return false;
        }

        int codeInt;
        try {
            codeInt = Integer.parseInt(sanitized);
        } catch (NumberFormatException e) {
            return false;
        }

        byte[] keyBytes = base32.decode(base32Secret);
        long currentEpochSecond = Instant.now().getEpochSecond();
        long currentWindow = currentEpochSecond / TIME_STEP_SECONDS;

        // Check window: -1 (30s ago), 0 (now), +1 (30s future)
        for (int i = -1; i <= 1; i++) {
            if (calculateTotp(keyBytes, currentWindow + i) == codeInt) {
                return true;
            }
        }
        return false;
    }

    /**
     * RFC 4226 / RFC 6238 HMAC-SHA1 calculation & dynamic truncation.
     */
    private int calculateTotp(byte[] key, long timeWindow) {
        try {
            byte[] data = ByteBuffer.allocate(8).putLong(timeWindow).array();
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] hash = mac.doFinal(data);

            // Dynamic truncation (RFC 4226 Section 5.4)
            int offset = hash[hash.length - 1] & 0x0F;
            long truncatedHash = 0;
            for (int i = 0; i < 4; ++i) {
                truncatedHash <<= 8;
                truncatedHash |= (hash[offset + i] & 0xFF);
            }
            truncatedHash &= 0x7FFFFFFF;
            return (int) (truncatedHash % MOD_DIVISOR);

        } catch (Exception e) {
            throw new RuntimeException("Error computing TOTP HMAC", e);
        }
    }
}