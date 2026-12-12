package com.memoryengine.features.ingestion.metadata;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import java.util.Iterator;
import java.util.UUID;

@Service
public class ImageThumbnailService {

    private static final Logger log = LoggerFactory.getLogger(ImageThumbnailService.class);
    private static final int MAX_THUMBNAIL_EDGE = 480;
    private static final float JPEG_QUALITY = 0.84f;

    private final Path thumbnailsRoot;

    public record ThumbnailResult(
            String relativePath,
            Integer width,
            Integer height,
            String status,
            String errorMessage
    ) {
    }

    public ImageThumbnailService(
            @Value("${app.storage.thumbnails-dir:./data/thumbnails}") String thumbnailsDir
    ) {
        this.thumbnailsRoot = Paths.get(thumbnailsDir).toAbsolutePath().normalize();
    }

    public ThumbnailResult generateFromPath(UUID userId, UUID mediaFileId, Path sourceFile, String extension, Integer orientation) {
        if ("heic".equalsIgnoreCase(extension)) {
            // Try ImageIO in case a native plugin was added; otherwise mark cleanly as UNSUPPORTED without erroring
            try (InputStream in = Files.newInputStream(sourceFile)) {
                BufferedImage img = ImageIO.read(in);
                if (img == null) {
                    return new ThumbnailResult(null, null, null, "UNSUPPORTED", "HEIC image decoder is not available in this JVM runtime");
                }
                return renderAndSave(userId, mediaFileId, img, orientation);
            } catch (Exception ex) {
                return new ThumbnailResult(null, null, null, "UNSUPPORTED", "HEIC decoding unavailable: " + ex.getMessage());
            }
        }

        try (InputStream in = Files.newInputStream(sourceFile)) {
            BufferedImage img = ImageIO.read(in);
            if (img == null) {
                return new ThumbnailResult(null, null, null, "UNSUPPORTED", "No ImageIO decoder available for format: " + extension);
            }
            return renderAndSave(userId, mediaFileId, img, orientation);
        } catch (Exception ex) {
            log.debug("Thumbnail generation failed for {}: {}", sourceFile.getFileName(), ex.getMessage());
            return new ThumbnailResult(null, null, null, "FAILED", ex.getMessage());
        }
    }

    public ThumbnailResult generateFromBytes(UUID userId, UUID mediaFileId, byte[] imageBytes, String extension, Integer orientation) {
        if (imageBytes == null || imageBytes.length == 0) {
            return new ThumbnailResult(null, null, null, "FAILED", "Empty image payload");
        }
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(imageBytes));
            if (img == null) {
                String msg = "heic".equalsIgnoreCase(extension)
                        ? "HEIC image decoder is not available in this JVM runtime"
                        : "No ImageIO decoder available for format: " + extension;
                return new ThumbnailResult(null, null, null, "UNSUPPORTED", msg);
            }
            return renderAndSave(userId, mediaFileId, img, orientation);
        } catch (Exception ex) {
            log.debug("Thumbnail generation from bytes failed: {}", ex.getMessage());
            return new ThumbnailResult(null, null, null, "FAILED", ex.getMessage());
        }
    }

    public boolean thumbnailExists(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            return false;
        }
        Path resolved = resolveSafe(relativePath);
        return resolved != null && Files.isRegularFile(resolved);
    }

    public byte[] loadThumbnailBytes(String relativePath) throws IOException {
        Path resolved = resolveSafe(relativePath);
        if (resolved == null || !Files.isRegularFile(resolved)) {
            return null;
        }
        return Files.readAllBytes(resolved);
    }

    private ThumbnailResult renderAndSave(UUID userId, UUID mediaFileId, BufferedImage source, Integer orientation) throws IOException {
        BufferedImage oriented = applyExifOrientation(source, orientation);

        int srcW = oriented.getWidth();
        int srcH = oriented.getHeight();
        if (srcW <= 0 || srcH <= 0) {
            return new ThumbnailResult(null, null, null, "FAILED", "Invalid image dimensions");
        }

        double scale = Math.min(1.0, (double) MAX_THUMBNAIL_EDGE / Math.max(srcW, srcH));
        int targetW = Math.max(1, (int) Math.round(srcW * scale));
        int targetH = Math.max(1, (int) Math.round(srcH * scale));

        BufferedImage thumbnail = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = thumbnail.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, targetW, targetH);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.drawImage(oriented, 0, 0, targetW, targetH, null);
        } finally {
            g.dispose();
        }

        String relativePath = userId + "/" + mediaFileId + ".jpg";
        Path outputFile = resolveSafe(relativePath);
        if (outputFile == null) {
            throw new IOException("Invalid thumbnail output path");
        }
        Files.createDirectories(outputFile.getParent());
        writeJpeg(thumbnail, outputFile);

        return new ThumbnailResult(relativePath, targetW, targetH, "READY", null);
    }

    public String saveFaceCropJpeg(UUID userId, UUID faceId, String base64Jpeg) throws IOException {
        if (base64Jpeg == null || base64Jpeg.isBlank()) {
            return null;
        }
        byte[] bytes = Base64.getDecoder().decode(base64Jpeg);
        if (bytes.length == 0) {
            return null;
        }
        String relativePath = userId + "/faces/" + faceId + ".jpg";
        Path outputFile = resolveSafe(relativePath);
        if (outputFile == null) {
            throw new IOException("Invalid face thumbnail output path");
        }
        Files.createDirectories(outputFile.getParent());
        Files.write(outputFile, bytes);
        return relativePath;
    }

    private static BufferedImage applyExifOrientation(BufferedImage image, Integer orientation) {
        if (orientation == null || orientation == 1) {
            return image;
        }
        int w = image.getWidth();
        int h = image.getHeight();
        AffineTransform tx = new AffineTransform();
        int dstW = w;
        int dstH = h;

        switch (orientation) {
            case 2 -> {
                tx.scale(-1.0, 1.0);
                tx.translate(-w, 0);
            }
            case 3 -> {
                tx.translate(w, h);
                tx.rotate(Math.PI);
            }
            case 4 -> {
                tx.scale(1.0, -1.0);
                tx.translate(0, -h);
            }
            case 5 -> {
                dstW = h;
                dstH = w;
                tx.setTransform(0, 1, 1, 0, 0, 0);
            }
            case 6 -> {
                dstW = h;
                dstH = w;
                tx.translate(h, 0);
                tx.rotate(Math.PI / 2);
            }
            case 7 -> {
                dstW = h;
                dstH = w;
                tx.setTransform(0, -1, -1, 0, h, w);
            }
            case 8 -> {
                dstW = h;
                dstH = w;
                tx.translate(0, w);
                tx.rotate(3 * Math.PI / 2);
            }
            default -> {
                return image;
            }
        }

        BufferedImage rotated = new BufferedImage(dstW, dstH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = rotated.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(image, tx, null);
        } finally {
            g.dispose();
        }
        return rotated;
    }

    private static void writeJpeg(BufferedImage image, Path outputFile) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            ImageIO.write(image, "jpg", outputFile.toFile());
            return;
        }
        ImageWriter writer = writers.next();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(outputFile.toFile())) {
            writer.setOutput(ios);
            ImageWriteParam param = writer.getDefaultWriteParam();
            if (param.canWriteCompressed()) {
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(JPEG_QUALITY);
            }
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
    }

    public Path resolveCachedVideoPath(UUID userId, String sha256Hash) {
        return resolveCachedArtifactPath(userId, "video-cache", sha256Hash, "mp4");
    }

    public Path saveCachedVideoMp4(UUID userId, String sha256Hash, byte[] mp4Bytes) throws IOException {
        return saveCachedArtifactBytes(userId, "video-cache", sha256Hash, "mp4", mp4Bytes);
    }

    public Path resolveCachedVideoThumbPath(UUID userId, String sha256Hash) {
        return resolveCachedArtifactPath(userId, "video-thumbs", sha256Hash, "jpg");
    }

    public Path saveCachedVideoThumbJpeg(UUID userId, String sha256Hash, byte[] jpegBytes) throws IOException {
        return saveCachedArtifactBytes(userId, "video-thumbs", sha256Hash, "jpg", jpegBytes);
    }

    private Path resolveCachedArtifactPath(UUID userId, String subDir, String sha256Hash, String ext) {
        if (userId == null || sha256Hash == null || sha256Hash.isBlank()) {
            return null;
        }
        String safeHash = sha256Hash.replaceAll("[^a-zA-Z0-9_-]", "");
        if (safeHash.isBlank()) {
            return null;
        }
        return resolveSafe(userId + "/" + subDir + "/" + safeHash + "." + ext);
    }

    private Path saveCachedArtifactBytes(UUID userId, String subDir, String sha256Hash, String ext, byte[] bytes)
            throws IOException {
        Path target = resolveCachedArtifactPath(userId, subDir, sha256Hash, ext);
        if (target == null) {
            throw new IOException("Invalid media cache target path");
        }
        Files.createDirectories(target.getParent());
        Path tempFile = Files.createTempFile(target.getParent(), subDir + "-", ".tmp." + ext);
        try {
            Files.write(tempFile, bytes);
            Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
            return target;
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    private Path resolveSafe(String relativePath) {
        Path normalized = thumbnailsRoot.resolve(relativePath).normalize();
        return normalized.startsWith(thumbnailsRoot) ? normalized : null;
    }
}
