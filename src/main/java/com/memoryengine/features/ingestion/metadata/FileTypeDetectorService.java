package com.memoryengine.features.ingestion.metadata;

import org.apache.tika.Tika;
import org.springframework.stereotype.Service;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

@Service
public class FileTypeDetectorService {

    private static final Set<String> IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "heic");
    private static final Set<String> VIDEO_EXTENSIONS = Set.of(
            "mp4", "mov", "avi", "mkv", "webm", "m4v", "3gp", "flv", "wmv", "mpeg", "mpg", "mts"
    );
    private static final Set<String> AUDIO_EXTENSIONS = Set.of("mp3", "wav", "m4a");
    private static final Set<String> DOCUMENT_EXTENSIONS = Set.of("pdf", "docx", "doc", "txt");

    private final Tika tika = new Tika();

    public record DetectedFileType(String extension, String mediaCategory, String mimeType) {
    }

    public Optional<DetectedFileType> detectSupported(Path file) throws IOException {
        String filename = file.getFileName() != null ? file.getFileName().toString() : "";
        String ext = extractExtension(filename);
        if (ext == null || !isSupportedExtension(ext)) {
            return Optional.empty();
        }
        try (InputStream raw = Files.newInputStream(file);
             BufferedInputStream buffered = new BufferedInputStream(raw, 16384)) {
            String detectedMime = tika.detect(buffered, filename);
            return validateExtensionWithMime(ext, detectedMime);
        }
    }

    public Optional<DetectedFileType> detectSupported(String filename, byte[] headerOrContent, String clientHintMime) {
        String ext = extractExtension(filename);
        if (ext == null || !isSupportedExtension(ext)) {
            return Optional.empty();
        }
        String detectedMime = tika.detect(headerOrContent, filename);
        if ((detectedMime == null || "application/octet-stream".equals(detectedMime))
                && clientHintMime != null && !clientHintMime.isBlank()) {
            detectedMime = clientHintMime;
        }
        return validateExtensionWithMime(ext, detectedMime);
    }

    public static String extractExtension(String filename) {
        if (filename == null) return null;
        int dot = filename.lastIndexOf('.');
        if (dot <= 0 || dot == filename.length() - 1) {
            return null;
        }
        return filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public static boolean isSupportedExtension(String ext) {
        return IMAGE_EXTENSIONS.contains(ext)
                || VIDEO_EXTENSIONS.contains(ext)
                || AUDIO_EXTENSIONS.contains(ext)
                || DOCUMENT_EXTENSIONS.contains(ext);
    }

    private Optional<DetectedFileType> validateExtensionWithMime(String ext, String rawMime) {
        String mime = rawMime != null ? rawMime.toLowerCase(Locale.ROOT).trim() : "application/octet-stream";

        if (IMAGE_EXTENSIONS.contains(ext) && isValidImageMime(ext, mime)) {
            return Optional.of(new DetectedFileType(ext, "IMAGE", normalizeImageMime(ext, mime)));
        }
        if (VIDEO_EXTENSIONS.contains(ext) && isValidVideoMime(ext, mime)) {
            return Optional.of(new DetectedFileType(ext, "VIDEO", normalizeVideoMime(ext, mime)));
        }
        if (AUDIO_EXTENSIONS.contains(ext) && isValidAudioMime(ext, mime)) {
            return Optional.of(new DetectedFileType(ext, "AUDIO", mime));
        }
        if (DOCUMENT_EXTENSIONS.contains(ext) && isValidDocumentMime(ext, mime)) {
            return Optional.of(new DetectedFileType(ext, "DOCUMENT", mime));
        }
        return Optional.empty();
    }

    private static boolean isValidImageMime(String ext, String mime) {
        if (mime.startsWith("image/")) {
            return switch (ext) {
                case "jpg", "jpeg" -> mime.contains("jpeg") || mime.contains("jpg");
                case "png" -> mime.contains("png");
                case "webp" -> mime.contains("webp");
                case "heic" -> mime.contains("heic") || mime.contains("heif");
                default -> false;
            };
        }
        // Tika-core sometimes reports HEIC/HEIF as ISO BMFF quicktime/mp4 family without full parser
        return "heic".equals(ext) && (mime.contains("heif") || mime.contains("heic") || "video/mp4".equals(mime));
    }

    private static String normalizeImageMime(String ext, String mime) {
        if ("heic".equals(ext) && "video/mp4".equals(mime)) {
            return "image/heic";
        }
        return mime;
    }

    private static boolean isValidVideoMime(String ext, String mime) {
        if (mime.startsWith("video/")) return true;
        if ("application/octet-stream".equals(mime) && VIDEO_EXTENSIONS.contains(ext)) {
            return true;
        }
        return switch (ext) {
            case "mkv", "webm" -> mime.contains("matroska") || mime.contains("webm");
            case "avi" -> mime.contains("avi") || mime.contains("msvideo");
            case "wmv" -> mime.contains("asf") || mime.contains("wmv");
            case "mp4", "mov", "m4v", "3gp" -> mime.contains("mp4") || mime.contains("quicktime") || mime.contains("3gpp");
            case "flv" -> mime.contains("flv");
            case "mpeg", "mpg" -> mime.contains("mpeg");
            case "mts" -> mime.contains("mp2t") || mime.contains("mpeg");
            default -> false;
        };
    }

    private static String normalizeVideoMime(String ext, String mime) {
        if (mime != null && mime.startsWith("video/")) {
            return mime;
        }
        return switch (ext) {
            case "webm" -> "video/webm";
            case "mkv" -> "video/x-matroska";
            case "avi" -> "video/x-msvideo";
            case "mov" -> "video/quicktime";
            case "wmv" -> "video/x-ms-wmv";
            case "flv" -> "video/x-flv";
            case "3gp" -> "video/3gpp";
            case "mpeg", "mpg" -> "video/mpeg";
            case "mts" -> "video/mp2t";
            default -> "video/mp4";
        };
    }

    private static boolean isValidAudioMime(String ext, String mime) {
        if (mime.startsWith("audio/")) return true;
        return "m4a".equals(ext) && (mime.contains("mp4") || mime.contains("m4a"));
    }

    private static boolean isValidDocumentMime(String ext, String mime) {
        return switch (ext) {
            case "pdf" -> "application/pdf".equals(mime);
            case "docx" -> mime.contains("officedocument.wordprocessingml") || "application/zip".equals(mime) || "application/x-tika-ooxml".equals(mime);
            case "doc" -> mime.contains("msword") || mime.contains("x-tika-msoffice");
            case "txt" -> mime.startsWith("text/");
            default -> false;
        };
    }
}
