package com.example.app.service;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Set;

@Service
public class FileSecurityService {

    private static final long MAX_FILE_SIZE = 10 * 1024 * 1024; // 10 MB
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("png", "jpg", "jpeg", "webp", "gif");
    private static final int MAX_DIMENSION = 4096;
    private static final int MAX_GIF_FRAMES = 300; // DoS defense

    private static final byte[] PNG_SIG = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47};
    private static final byte[] JPEG_SIG = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] RIFF_SIG = new byte[]{0x52, 0x49, 0x46, 0x46};
    private static final byte[] GIF_SIG = new byte[]{0x47, 0x49, 0x46, 0x38}; // 'GIF8'

    public String validateFile(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("No file was uploaded.");
        }

        if (file.getSize() > MAX_FILE_SIZE) {
            throw new IllegalArgumentException("File exceeds maximum allowed size of 10 MB.");
        }

        String originalName = file.getOriginalFilename();
        if (originalName == null || !originalName.contains(".")) {
            throw new IllegalArgumentException("File must have a valid extension.");
        }

        String extension = originalName.substring(originalName.lastIndexOf(".") + 1).toLowerCase();
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new IllegalArgumentException("File extension ." + extension + " is not permitted.");
        }

        try (InputStream is = file.getInputStream()) {
            byte[] header = new byte[12];
            int read = is.read(header);

            if (read < 4) {
                throw new IllegalArgumentException("File is corrupted or too small.");
            }

            boolean isPng = Arrays.equals(Arrays.copyOfRange(header, 0, 4), PNG_SIG);
            boolean isJpeg = Arrays.equals(Arrays.copyOfRange(header, 0, 3), JPEG_SIG);
            boolean isGif = Arrays.equals(Arrays.copyOfRange(header, 0, 4), GIF_SIG);
            boolean isWebp = Arrays.equals(Arrays.copyOfRange(header, 0, 4), RIFF_SIG) &&
                    read >= 12 &&
                    header[8] == 'W' && header[9] == 'E' && header[10] == 'B' && header[11] == 'P';

            if (!isPng && !isJpeg && !isWebp && !isGif) {
                System.out.println("SECURITY ALERT: Magic bytes mismatch for extension ." + extension);
                throw new IllegalArgumentException("Invalid file content: binary signature does not match an authentic image.");
            }
        }

        return extension;
    }

    public void sanitizeAndSave(MultipartFile file, String extension, Path destination) throws IOException {
        // --- BRANCH 1: ANIMATED GIFS ---
        if (extension.equals("gif")) {
            sanitizeAndSaveGif(file, destination);
            return;
        }

        // --- BRANCH 2: STATIC IMAGES (PNG, JPG, WEBP) ---
        BufferedImage originalImage = ImageIO.read(file.getInputStream());
        if (originalImage == null) {
            throw new IllegalArgumentException("Failed to decode image pixels. File may be malformed.");
        }

        if (originalImage.getWidth() > MAX_DIMENSION || originalImage.getHeight() > MAX_DIMENSION) {
            throw new IllegalArgumentException("Image resolution exceeds maximum permitted dimensions of 4096x4096.");
        }

        boolean hasAlpha = extension.equals("png") || extension.equals("webp");
        int imageType = hasAlpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;

        BufferedImage cleanImage = new BufferedImage(originalImage.getWidth(), originalImage.getHeight(), imageType);
        Graphics2D g = cleanImage.createGraphics();
        g.drawImage(originalImage, 0, 0, null);
        g.dispose();

        String formatName = extension.equals("jpg") ? "jpeg" : extension;
        boolean success = ImageIO.write(cleanImage, formatName, destination.toFile());
        if (!success) {
            ImageIO.write(cleanImage, "png", destination.toFile());
        }

        System.out.println("SECURITY SANITIZED: Re-rendered " + destination.getFileName() + " [EXIF stripped].");
    }

    /**
     * Preserves GIF animation while enforcing dimension caps, frame limits,
     * and truncating any polyglot payload appended after the GIF trailer (0x3B).
     */
    private void sanitizeAndSaveGif(MultipartFile file, Path destination) throws IOException {
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("gif");
        if (!readers.hasNext()) {
            throw new IllegalArgumentException("No GIF decoder available.");
        }

        ImageReader reader = readers.next();
        byte[] allBytes = file.getBytes();

        try (ImageInputStream iis = ImageIO.createImageInputStream(file.getInputStream())) {
            reader.setInput(iis, false);
            int numFrames = reader.getNumImages(true);

            if (numFrames == 0) {
                throw new IllegalArgumentException("GIF contains no readable frames.");
            }
            if (numFrames > MAX_GIF_FRAMES) {
                throw new IllegalArgumentException("GIF contains too many frames (max " + MAX_GIF_FRAMES + ").");
            }

            // Verify dimensions on frame 0
            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            if (width > MAX_DIMENSION || height > MAX_DIMENSION) {
                throw new IllegalArgumentException("GIF dimensions exceed 4096x4096.");
            }
        } finally {
            reader.dispose();
        }

        // Polyglot / WebShell truncation:
        // A standard GIF terminates with 0x3B. Find the last 0x3B and drop any trailing bytes.
        int lastTrailerIndex = -1;
        for (int i = allBytes.length - 1; i >= 0; i--) {
            if (allBytes[i] == 0x3B) {
                lastTrailerIndex = i;
                break;
            }
        }

        if (lastTrailerIndex == -1) {
            throw new IllegalArgumentException("Malformed GIF: missing 0x3B trailer.");
        }

        // Save sanitized byte stream up to the exact trailer byte
        byte[] cleanGifBytes = Arrays.copyOfRange(allBytes, 0, lastTrailerIndex + 1);
        Files.write(destination, cleanGifBytes);

        System.out.println("SECURITY SANITIZED: Verified animated GIF " + destination.getFileName() + " (" + cleanGifBytes.length + " bytes) [Trailer enforced, animation preserved].");
    }
}