package com.memoryengine.features.media.service;

import com.memoryengine.features.ingestion.metadata.ImageThumbnailService;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.repository.SourceMediaLinkRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

@Service
public class PlayableVideoService {

    private static final Logger log = LoggerFactory.getLogger(PlayableVideoService.class);

    @FunctionalInterface
    private interface BytesProducer {
        byte[] produce(MediaFile mediaFile, String localPath, byte[] uploadedBytes);
    }

    @FunctionalInterface
    private interface CacheWriter {
        Path save(String sha256Hash, byte[] bytes) throws IOException;
    }

    private final MediaFileRepository mediaFileRepository;
    private final SourceMediaLinkRepository linkRepository;
    private final ImageThumbnailService thumbnailService;
    private final AiVisionClient aiVisionClient;
    private final ConcurrentHashMap<String, Object> artifactLocks = new ConcurrentHashMap<>();

    public PlayableVideoService(
            MediaFileRepository mediaFileRepository,
            SourceMediaLinkRepository linkRepository,
            ImageThumbnailService thumbnailService,
            AiVisionClient aiVisionClient
    ) {
        this.mediaFileRepository = mediaFileRepository;
        this.linkRepository = linkRepository;
        this.thumbnailService = thumbnailService;
        this.aiVisionClient = aiVisionClient;
    }

    public Path getOrTranscodePlayableVideo(UUID userId, UUID mediaFileId, byte[] uploadedBytes) {
        return getOrCreateVideoArtifact(
                userId,
                mediaFileId,
                uploadedBytes,
                "mp4",
                sha -> thumbnailService.resolveCachedVideoPath(userId, sha),
                (sha, bytes) -> thumbnailService.saveCachedVideoMp4(userId, sha, bytes),
                (media, localPath, bytes) -> aiVisionClient.transcodeVideoToMp4(
                        media.getFileName(),
                        media.getMimeType(),
                        localPath,
                        bytes
                ),
                "Browser-linked video bytes are required for conversion",
                "AI transcode returned empty video stream",
                "Video conversion to browser H.264/AAC failed: "
        );
    }

    public Path getOrExtractVideoThumbnail(UUID userId, UUID mediaFileId, byte[] uploadedBytes) {
        return getOrCreateVideoArtifact(
                userId,
                mediaFileId,
                uploadedBytes,
                "thumb",
                sha -> thumbnailService.resolveCachedVideoThumbPath(userId, sha),
                (sha, bytes) -> thumbnailService.saveCachedVideoThumbJpeg(userId, sha, bytes),
                (media, localPath, bytes) -> aiVisionClient.extractVideoThumbnailJpeg(
                        media.getFileName(),
                        media.getMimeType(),
                        localPath,
                        bytes
                ),
                "Browser-linked video bytes are required for thumbnail extraction",
                "AI thumbnail extraction returned empty JPEG",
                "Video thumbnail extraction failed: "
        );
    }

    private Path getOrCreateVideoArtifact(
            UUID userId,
            UUID mediaFileId,
            byte[] uploadedBytes,
            String artifactKind,
            Function<String, Path> cacheResolver,
            CacheWriter cacheWriter,
            BytesProducer producer,
            String missingBytesMessage,
            String emptyResultMessage,
            String errorPrefix
    ) {
        MediaFile mediaFile = mediaFileRepository.findByIdAndUserId(mediaFileId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Media file not found"));

        String category = mediaFile.getMediaCategory() == null
                ? ""
                : mediaFile.getMediaCategory().trim().toUpperCase(Locale.ROOT);
        if (!"VIDEO".equals(category)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Operation only supports VIDEO files");
        }

        String cacheKey = mediaFile.getSha256Hash();
        Path cachedPath = cacheResolver.apply(cacheKey);
        if (isNonEmptyRegularFile(cachedPath)) {
            return cachedPath;
        }

        String lockKey = userId + ":" + artifactKind + ":" + cacheKey;
        Object lock = artifactLocks.computeIfAbsent(lockKey, ignored -> new Object());
        synchronized (lock) {
            try {
                Path rechecked = cacheResolver.apply(cacheKey);
                if (isNonEmptyRegularFile(rechecked)) {
                    return rechecked;
                }

                Path localPath = VisionMediaUtils.resolveReadableLocalPath(mediaFile, linkRepository);
                byte[] effectiveBytes = (localPath == null) ? uploadedBytes : null;
                if (localPath == null && (effectiveBytes == null || effectiveBytes.length == 0)) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, missingBytesMessage);
                }

                byte[] outputBytes = producer.produce(
                        mediaFile,
                        localPath != null ? localPath.toString() : null,
                        effectiveBytes
                );
                if (outputBytes == null || outputBytes.length == 0) {
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, emptyResultMessage);
                }

                Path saved = cacheWriter.save(cacheKey, outputBytes);
                log.info("Cached video {} artifact for file={} at={}", artifactKind, mediaFileId, saved);
                return saved;
            } catch (ResponseStatusException ex) {
                throw ex;
            } catch (IOException ex) {
                throw new ResponseStatusException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "Unable to cache video artifact: " + ex.getMessage(),
                        ex
                );
            } catch (Exception ex) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        errorPrefix + ex.getMessage(),
                        ex
                );
            } finally {
                artifactLocks.remove(lockKey, lock);
            }
        }
    }

    private static boolean isNonEmptyRegularFile(Path path) {
        if (path == null) {
            return false;
        }
        try {
            return Files.isRegularFile(path) && Files.isReadable(path) && Files.size(path) > 0;
        } catch (IOException ex) {
            return false;
        }
    }
}
