package com.memoryengine.features.media.service;

import com.memoryengine.features.ingestion.metadata.ImageExifExtractorService;
import com.memoryengine.features.ingestion.metadata.ImageExifExtractorService.ImageExifResult;
import com.memoryengine.features.ingestion.metadata.ImageThumbnailService;
import com.memoryengine.features.ingestion.metadata.ImageThumbnailService.ThumbnailResult;
import com.memoryengine.features.media.dto.MediaDtos.ImageProcessSummaryDto;
import com.memoryengine.features.media.entity.ImageMetadata;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.ImageMetadataRepository;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.repository.SourceMediaLinkRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class ImageProcessingService {

    private static final Logger log = LoggerFactory.getLogger(ImageProcessingService.class);

    public enum ProcessOutcome {
        PROCESSED,
        SKIPPED_UNCHANGED,
        UNAVAILABLE,
        FAILED
    }

    private final ImageExifExtractorService exifExtractor;
    private final ImageThumbnailService thumbnailService;
    private final ImageMetadataRepository imageMetadataRepository;
    private final MediaFileRepository mediaFileRepository;
    private final SourceMediaLinkRepository linkRepository;
    private final ObjectMapper objectMapper;

    @Autowired
    public ImageProcessingService(
            ImageExifExtractorService exifExtractor,
            ImageThumbnailService thumbnailService,
            ImageMetadataRepository imageMetadataRepository,
            MediaFileRepository mediaFileRepository,
            SourceMediaLinkRepository linkRepository,
            ObjectMapper objectMapper
    ) {
        this.exifExtractor = exifExtractor;
        this.thumbnailService = thumbnailService;
        this.imageMetadataRepository = imageMetadataRepository;
        this.mediaFileRepository = mediaFileRepository;
        this.linkRepository = linkRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public boolean isAlreadyProcessedForCurrentHash(MediaFile mediaFile) {
        if (mediaFile == null || mediaFile.getId() == null || !"IMAGE".equalsIgnoreCase(mediaFile.getMediaCategory())) {
            return true;
        }
        Optional<ImageMetadata> existingOpt = imageMetadataRepository.findByMediaFileId(mediaFile.getId());
        if (existingOpt.isEmpty()) {
            return false;
        }
        ImageMetadata existing = existingOpt.get();
        if (!mediaFile.getSha256Hash().equals(existing.getProcessedSha256())) {
            return false;
        }
        if ("PENDING".equalsIgnoreCase(existing.getExifStatus())) {
            return false;
        }
        if ("READY".equalsIgnoreCase(existing.getThumbnailStatus())) {
            return thumbnailService.thumbnailExists(existing.getThumbnailPath());
        }
        return true;
    }

    @Transactional
    public ProcessOutcome processFromPath(MediaFile mediaFile, Path sourceFile, boolean force) {
        if (!"IMAGE".equalsIgnoreCase(mediaFile.getMediaCategory())) {
            return ProcessOutcome.SKIPPED_UNCHANGED;
        }
        if (!force && isAlreadyProcessedForCurrentHash(mediaFile)) {
            return ProcessOutcome.SKIPPED_UNCHANGED;
        }
        if (sourceFile == null || !Files.isRegularFile(sourceFile) || !Files.isReadable(sourceFile)) {
            return ProcessOutcome.UNAVAILABLE;
        }

        try {
            ImageExifResult exif = exifExtractor.extract(sourceFile);
            ThumbnailResult thumb = thumbnailService.generateFromPath(
                    mediaFile.getUser().getId(),
                    mediaFile.getId(),
                    sourceFile,
                    mediaFile.getExtension(),
                    exif.orientation()
            );
            persistMetadata(mediaFile, exif, thumb);
            return ProcessOutcome.PROCESSED;
        } catch (Exception ex) {
            log.warn("Step 2 processing failed for image {}: {}", mediaFile.getFileName(), ex.getMessage());
            recordFailure(mediaFile, ex.getMessage());
            return ProcessOutcome.FAILED;
        }
    }

    @Transactional
    public ProcessOutcome processFromBytes(MediaFile mediaFile, byte[] bytes, boolean force) {
        if (!"IMAGE".equalsIgnoreCase(mediaFile.getMediaCategory())) {
            return ProcessOutcome.SKIPPED_UNCHANGED;
        }
        if (!force && isAlreadyProcessedForCurrentHash(mediaFile)) {
            return ProcessOutcome.SKIPPED_UNCHANGED;
        }
        if (bytes == null || bytes.length == 0) {
            return ProcessOutcome.UNAVAILABLE;
        }

        try {
            ImageExifResult exif = exifExtractor.extractFromBytes(bytes);
            ThumbnailResult thumb = thumbnailService.generateFromBytes(
                    mediaFile.getUser().getId(),
                    mediaFile.getId(),
                    bytes,
                    mediaFile.getExtension(),
                    exif.orientation()
            );
            persistMetadata(mediaFile, exif, thumb);
            return ProcessOutcome.PROCESSED;
        } catch (Exception ex) {
            log.warn("Step 2 byte processing failed for image {}: {}", mediaFile.getFileName(), ex.getMessage());
            recordFailure(mediaFile, ex.getMessage());
            return ProcessOutcome.FAILED;
        }
    }

    @Transactional
    public ImageProcessSummaryDto processRegisteredImages(UUID userId, UUID sourceId, boolean force) {
        List<MediaFile> images = sourceId != null
                ? mediaFileRepository.findRegisteredImagesBySourceId(userId, sourceId)
                : mediaFileRepository.findByUserIdAndMediaCategoryOrderByCreatedAtDesc(userId, "IMAGE");

        long processed = 0;
        long skippedUnchanged = 0;
        long failed = 0;
        long unavailable = 0;

        for (MediaFile image : images) {
            if (!force && isAlreadyProcessedForCurrentHash(image)) {
                skippedUnchanged++;
                continue;
            }

            Path readablePath = resolveReadableLocalPath(image);
            if (readablePath == null) {
                unavailable++;
                continue;
            }

            ProcessOutcome outcome = processFromPath(image, readablePath, force);
            switch (outcome) {
                case PROCESSED -> processed++;
                case SKIPPED_UNCHANGED -> skippedUnchanged++;
                case FAILED -> failed++;
                case UNAVAILABLE -> unavailable++;
            }
        }

        return new ImageProcessSummaryDto(images.size(), processed, skippedUnchanged, failed, unavailable);
    }

    @Transactional
    public ProcessOutcome processSingleRegisteredImage(UUID userId, UUID mediaFileId, byte[] uploadedBytes, boolean force) {
        MediaFile file = mediaFileRepository.findByIdAndUserId(mediaFileId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Image not found"));

        if (!"IMAGE".equalsIgnoreCase(file.getMediaCategory())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selected file is not an image");
        }

        if (uploadedBytes != null && uploadedBytes.length > 0) {
            return processFromBytes(file, uploadedBytes, force);
        }

        Path readablePath = resolveReadableLocalPath(file);
        if (readablePath != null) {
            return processFromPath(file, readablePath, force);
        }

        if (!force && isAlreadyProcessedForCurrentHash(file)) {
            return ProcessOutcome.SKIPPED_UNCHANGED;
        }
        return ProcessOutcome.UNAVAILABLE;
    }

    private Path resolveReadableLocalPath(MediaFile mediaFile) {
        Path primary = toReadablePath(mediaFile.getNormalizedPath());
        if (primary != null) {
            return primary;
        }
        return linkRepository.findByMediaFileIdAndUserId(mediaFile.getId(), mediaFile.getUser().getId())
                .stream()
                .map(link -> toReadablePath(link.getSourceFilePath()))
                .filter(java.util.Objects::nonNull)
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
            // Virtual browser handle paths (e.g., FolderName/photo.jpg) may not map to local disk
        }
        return null;
    }

    private void persistMetadata(MediaFile mediaFile, ImageExifResult exif, ThumbnailResult thumb) {
        ImageMetadata meta = imageMetadataRepository.findByMediaFileId(mediaFile.getId())
                .orElseGet(ImageMetadata::new);

        meta.setMediaFile(mediaFile);
        meta.setUser(mediaFile.getUser());
        meta.setWidth(exif.width() != null ? exif.width() : mediaFile.getWidth());
        meta.setHeight(exif.height() != null ? exif.height() : mediaFile.getHeight());
        meta.setOrientation(exif.orientation());
        meta.setOrientationLabel(exif.orientationLabel());
        meta.setCapturedAt(exif.capturedAt());
        meta.setCaptureTimezoneOffset(exif.captureTimezoneOffset());
        meta.setCameraMake(exif.cameraMake());
        meta.setCameraModel(exif.cameraModel());
        meta.setLensMake(exif.lensMake());
        meta.setLensModel(exif.lensModel());
        meta.setIsoSpeed(exif.isoSpeed());
        meta.setAperture(exif.aperture());
        meta.setShutterSpeed(exif.shutterSpeed());
        meta.setFocalLengthMm(exif.focalLengthMm());
        meta.setFlashFired(exif.flashFired());
        meta.setFlashDescription(exif.flashDescription());
        meta.setWhiteBalance(exif.whiteBalance());
        meta.setColorSpace(exif.colorSpace());
        meta.setGpsLatitude(exif.gpsLatitude());
        meta.setGpsLongitude(exif.gpsLongitude());
        meta.setGpsAltitude(exif.gpsAltitude());
        meta.setExifStatus(exif.exifStatus());
        meta.setExifRawJson(serializeRawTags(exif.exifRawTags()));
        meta.setThumbnailPath(thumb.relativePath());
        meta.setThumbnailWidth(thumb.width());
        meta.setThumbnailHeight(thumb.height());
        meta.setThumbnailStatus(thumb.status());
        meta.setProcessedSha256(mediaFile.getSha256Hash());
        meta.setProcessingError(combineErrors(exif.processingError(), thumb.errorMessage()));
        meta.setExtractedAt(Instant.now());

        imageMetadataRepository.save(meta);

        // Keep summary fields on media_files synchronized
        if (meta.getWidth() != null) mediaFile.setWidth(meta.getWidth());
        if (meta.getHeight() != null) mediaFile.setHeight(meta.getHeight());
        if (meta.getCapturedAt() != null) mediaFile.setExifCapturedAt(meta.getCapturedAt());
        if (meta.getGpsLatitude() != null) mediaFile.setGpsLatitude(meta.getGpsLatitude());
        if (meta.getGpsLongitude() != null) mediaFile.setGpsLongitude(meta.getGpsLongitude());
        if (meta.getCameraMake() != null) mediaFile.setCameraMake(meta.getCameraMake());
        if (meta.getCameraModel() != null) mediaFile.setCameraModel(meta.getCameraModel());
        mediaFile.setProcessingStatus("METADATA_EXTRACTED");
        mediaFileRepository.save(mediaFile);
    }

    private void recordFailure(MediaFile mediaFile, String message) {
        try {
            ImageMetadata meta = imageMetadataRepository.findByMediaFileId(mediaFile.getId())
                    .orElseGet(ImageMetadata::new);
            meta.setMediaFile(mediaFile);
            meta.setUser(mediaFile.getUser());
            meta.setExifStatus("CORRUPTED");
            meta.setThumbnailStatus("FAILED");
            meta.setProcessedSha256(mediaFile.getSha256Hash());
            meta.setProcessingError(message);
            meta.setExtractedAt(Instant.now());
            imageMetadataRepository.save(meta);
        } catch (Exception ignored) {
            // Avoid masking primary error handling
        }
    }

    private String serializeRawTags(java.util.Map<String, String> tags) {
        if (tags == null || tags.isEmpty()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(tags);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private static String combineErrors(String exifErr, String thumbErr) {
        if (exifErr == null && thumbErr == null) return null;
        if (exifErr == null) return thumbErr;
        if (thumbErr == null) return exifErr;
        return exifErr + " | Thumbnail: " + thumbErr;
    }
}
