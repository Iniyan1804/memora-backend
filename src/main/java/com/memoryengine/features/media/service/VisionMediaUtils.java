package com.memoryengine.features.media.service;

import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.SourceMediaLinkRepository;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Objects;

final class VisionMediaUtils {

    private VisionMediaUtils() {
    }

    static Path resolveReadableLocalPath(MediaFile mediaFile, SourceMediaLinkRepository linkRepository) {
        Path primary = toReadablePath(mediaFile.getNormalizedPath());
        if (primary != null) {
            return primary;
        }
        return linkRepository.findByMediaFileIdAndUserId(mediaFile.getId(), mediaFile.getUser().getId())
                .stream()
                .map(link -> toReadablePath(link.getSourceFilePath()))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    private static Path toReadablePath(String candidate) {
        if (candidate == null || candidate.isBlank()) {
            return null;
        }
        try {
            Path p = Paths.get(candidate).toAbsolutePath().normalize();
            if (Files.isRegularFile(p) && Files.isReadable(p)) {
                return p;
            }
        } catch (InvalidPathException ignored) {
            // Browser virtual paths are not on local disk
        }
        return null;
    }

    static String sanitize(String value, int maxLen) {
        if (value == null) {
            return "";
        }
        String cleaned = value.replace("\u0000", "").trim();
        return cleaned.length() > maxLen ? cleaned.substring(0, maxLen) : cleaned;
    }
}
