package com.memoryengine.features.media.service;

import com.memoryengine.features.ingestion.hash.Sha256HashService;
import com.memoryengine.features.ingestion.metadata.FileTypeDetectorService;
import com.memoryengine.features.ingestion.metadata.FileTypeDetectorService.DetectedFileType;
import com.memoryengine.features.ingestion.metadata.MediaMetadataExtractorService;
import com.memoryengine.features.ingestion.metadata.MediaMetadataExtractorService.ExtractedMetadata;
import com.memoryengine.features.ingestion.scanner.RecursiveDirectoryScanner.ScannedEntry;
import com.memoryengine.features.media.dto.MediaDtos.BrowserFileCheckItem;
import com.memoryengine.features.media.dto.MediaDtos.BrowserFileMetadataItem;
import com.memoryengine.features.media.dto.MediaDtos.BrowserIncrementalCheckResponse;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.entity.SourceMediaLink;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.repository.SourceMediaLinkRepository;
import com.memoryengine.features.memory.model.MemorySource;
import com.memoryengine.features.memory.repository.MemorySourceRepository;
import com.memoryengine.features.user.model.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class MediaIngestionService {

    private static final Logger log = LoggerFactory.getLogger(MediaIngestionService.class);

    public record BatchOutcome(
            long processed,
            long newlyIndexed,
            long updated,
            long duplicates,
            long skipped,
            long errors,
            String lastFileName
    ) {
    }

    public record BrowserUploadPayload(
            BrowserFileMetadataItem metadata,
            byte[] fileBytes
    ) {
    }

    private final FileTypeDetectorService fileTypeDetector;
    private final Sha256HashService sha256HashService;
    private final MediaMetadataExtractorService metadataExtractor;
    private final MediaFileRepository mediaFileRepository;
    private final SourceMediaLinkRepository linkRepository;
    private final MemorySourceRepository sourceRepository;
    private final ImageProcessingService imageProcessingService;
    private final ObjectDetectionService objectDetectionService;
    private final ImageDescriptionService imageDescriptionService;
    private final FaceGroupingService faceGroupingService;

    public MediaIngestionService(
            FileTypeDetectorService fileTypeDetector,
            Sha256HashService sha256HashService,
            MediaMetadataExtractorService metadataExtractor,
            MediaFileRepository mediaFileRepository,
            SourceMediaLinkRepository linkRepository,
            MemorySourceRepository sourceRepository
    ) {
        this(fileTypeDetector, sha256HashService, metadataExtractor, mediaFileRepository, linkRepository, sourceRepository, null, null, null, null);
    }

    public MediaIngestionService(
            FileTypeDetectorService fileTypeDetector,
            Sha256HashService sha256HashService,
            MediaMetadataExtractorService metadataExtractor,
            MediaFileRepository mediaFileRepository,
            SourceMediaLinkRepository linkRepository,
            MemorySourceRepository sourceRepository,
            ImageProcessingService imageProcessingService
    ) {
        this(fileTypeDetector, sha256HashService, metadataExtractor, mediaFileRepository, linkRepository, sourceRepository, imageProcessingService, null, null, null);
    }

    public MediaIngestionService(
            FileTypeDetectorService fileTypeDetector,
            Sha256HashService sha256HashService,
            MediaMetadataExtractorService metadataExtractor,
            MediaFileRepository mediaFileRepository,
            SourceMediaLinkRepository linkRepository,
            MemorySourceRepository sourceRepository,
            ImageProcessingService imageProcessingService,
            ObjectDetectionService objectDetectionService
    ) {
        this(fileTypeDetector, sha256HashService, metadataExtractor, mediaFileRepository, linkRepository, sourceRepository, imageProcessingService, objectDetectionService, null, null);
    }

    public MediaIngestionService(
            FileTypeDetectorService fileTypeDetector,
            Sha256HashService sha256HashService,
            MediaMetadataExtractorService metadataExtractor,
            MediaFileRepository mediaFileRepository,
            SourceMediaLinkRepository linkRepository,
            MemorySourceRepository sourceRepository,
            ImageProcessingService imageProcessingService,
            ObjectDetectionService objectDetectionService,
            ImageDescriptionService imageDescriptionService
    ) {
        this(fileTypeDetector, sha256HashService, metadataExtractor, mediaFileRepository, linkRepository, sourceRepository, imageProcessingService, objectDetectionService, imageDescriptionService, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public MediaIngestionService(
            FileTypeDetectorService fileTypeDetector,
            Sha256HashService sha256HashService,
            MediaMetadataExtractorService metadataExtractor,
            MediaFileRepository mediaFileRepository,
            SourceMediaLinkRepository linkRepository,
            MemorySourceRepository sourceRepository,
            ImageProcessingService imageProcessingService,
            ObjectDetectionService objectDetectionService,
            ImageDescriptionService imageDescriptionService,
            FaceGroupingService faceGroupingService
    ) {
        this.fileTypeDetector = fileTypeDetector;
        this.sha256HashService = sha256HashService;
        this.metadataExtractor = metadataExtractor;
        this.mediaFileRepository = mediaFileRepository;
        this.linkRepository = linkRepository;
        this.sourceRepository = sourceRepository;
        this.imageProcessingService = imageProcessingService;
        this.objectDetectionService = objectDetectionService;
        this.imageDescriptionService = imageDescriptionService;
        this.faceGroupingService = faceGroupingService;
    }

    @Transactional
    public BatchOutcome ingestDesktopBatch(User user, MemorySource source, List<ScannedEntry> entries) {
        long processed = 0;
        long newlyIndexed = 0;
        long updated = 0;
        long duplicates = 0;
        long skipped = 0;
        long errors = 0;
        String lastFileName = null;

        for (ScannedEntry entry : entries) {
            Path file = entry.path();
            BasicFileAttributes attrs = entry.attributes();
            String fileName = file.getFileName() != null ? file.getFileName().toString() : file.toString();
            lastFileName = fileName;
            processed++;

            try {
                String normalizedPath = file.toAbsolutePath().normalize().toString();
                if (normalizedPath.length() > 1024) {
                    skipped++;
                    continue;
                }

                long fileSize = attrs.size();
                Instant modifiedAt = attrs.lastModifiedTime() != null ? attrs.lastModifiedTime().toInstant() : null;
                Instant createdAt = attrs.creationTime() != null ? attrs.creationTime().toInstant() : null;

                Optional<SourceMediaLink> existingLink = linkRepository.findBySourceIdAndSourceFilePath(source.getId(), normalizedPath);
                if (existingLink.isPresent() && isUnchanged(existingLink.get(), fileSize, modifiedAt)) {
                    MediaFile existingFile = existingLink.get().getMediaFile();
                    if (needsAutoImageEnrichment(existingFile)) {
                        runDefaultImageEnrichment(user.getId(), existingFile, file, null);
                        updated++;
                    } else {
                        skipped++;
                    }
                    continue;
                }

                Optional<DetectedFileType> detectedOpt = fileTypeDetector.detectSupported(file);
                if (detectedOpt.isEmpty()) {
                    skipped++;
                    continue;
                }

                DetectedFileType detected = detectedOpt.get();
                String sha256 = sha256HashService.hashFile(file);
                Optional<MediaFile> existingMediaOpt = mediaFileRepository.findByUserIdAndSha256Hash(user.getId(), sha256);

                if (existingMediaOpt.isPresent()) {
                    MediaFile canonical = existingMediaOpt.get();
                    boolean sameLink = existingLink.isPresent() && existingLink.get().getMediaFile().getId().equals(canonical.getId());
                    saveOrUpdateLink(existingLink.orElse(null), user, source, canonical, normalizedPath, fileSize, modifiedAt, !sameLink);
                    if (needsAutoImageEnrichment(canonical)) {
                        runDefaultImageEnrichment(user.getId(), canonical, file, null);
                    }
                    if (sameLink) {
                        updated++;
                    } else {
                        duplicates++;
                    }
                    continue;
                }

                ExtractedMetadata meta = metadataExtractor.extract(file, detected.mediaCategory(), detected.extension());
                MediaFile mediaFile = buildMediaFile(
                        user, source, fileName, normalizedPath, detected, fileSize, createdAt, modifiedAt, sha256, meta
                );
                mediaFile = mediaFileRepository.save(mediaFile);
                if (needsAutoImageEnrichment(mediaFile)) {
                    runDefaultImageEnrichment(user.getId(), mediaFile, file, null);
                }

                saveOrUpdateLink(existingLink.orElse(null), user, source, mediaFile, normalizedPath, fileSize, modifiedAt, false);
                if (existingLink.isPresent()) {
                    updated++;
                } else {
                    newlyIndexed++;
                }
            } catch (Exception ex) {
                log.warn("Failed to ingest file {}: {}", file, ex.getMessage());
                errors++;
            }
        }

        return new BatchOutcome(processed, newlyIndexed, updated, duplicates, skipped, errors, lastFileName);
    }

    @Transactional
    public BrowserIncrementalCheckResponse checkBrowserIncremental(
            User user,
            MemorySource source,
            List<BrowserFileCheckItem> items
    ) {
        List<String> pathsNeedingUpload = new ArrayList<>();
        long skippedUnchanged = 0;
        long linkedDuplicates = 0;

        for (BrowserFileCheckItem item : items) {
            Optional<SourceMediaLink> existingLink = linkRepository.findBySourceIdAndSourceFilePath(
                    source.getId(), item.sourceFilePath()
            );
            if (existingLink.isPresent() && isUnchanged(existingLink.get(), item.fileSize(), item.fileModifiedAt())) {
                MediaFile linkedMedia = existingLink.get().getMediaFile();
                if (needsAutoImageEnrichment(linkedMedia)) {
                    pathsNeedingUpload.add(item.sourceFilePath());
                } else {
                    skippedUnchanged++;
                }
                continue;
            }

            if (item.sha256Hash() != null && !item.sha256Hash().isBlank()) {
                Optional<MediaFile> existingMedia = mediaFileRepository.findByUserIdAndSha256Hash(
                        user.getId(), item.sha256Hash().toLowerCase()
                );
                if (existingMedia.isPresent()) {
                    MediaFile canonical = existingMedia.get();
                    boolean sameLink = existingLink.isPresent() && existingLink.get().getMediaFile().getId().equals(canonical.getId());
                    saveOrUpdateLink(
                            existingLink.orElse(null),
                            user,
                            source,
                            canonical,
                            item.sourceFilePath(),
                            item.fileSize(),
                            item.fileModifiedAt(),
                            !sameLink
                    );
                    if (needsAutoImageEnrichment(canonical)) {
                        pathsNeedingUpload.add(item.sourceFilePath());
                    } else {
                        linkedDuplicates++;
                    }
                    continue;
                }
            }

            pathsNeedingUpload.add(item.sourceFilePath());
        }

        return new BrowserIncrementalCheckResponse(pathsNeedingUpload, skippedUnchanged, linkedDuplicates);
    }

    @Transactional
    public BatchOutcome ingestBrowserBatch(User user, MemorySource source, List<BrowserUploadPayload> items) {
        long processed = 0;
        long newlyIndexed = 0;
        long updated = 0;
        long duplicates = 0;
        long skipped = 0;
        long errors = 0;
        String lastFileName = null;

        for (BrowserUploadPayload payload : items) {
            BrowserFileMetadataItem metaItem = payload.metadata();
            lastFileName = metaItem.fileName();
            processed++;

            try {
                Optional<SourceMediaLink> existingLink = linkRepository.findBySourceIdAndSourceFilePath(
                        source.getId(), metaItem.sourceFilePath()
                );
                if (existingLink.isPresent() && isUnchanged(existingLink.get(), metaItem.fileSize(), metaItem.fileModifiedAt())) {
                    MediaFile existingFile = existingLink.get().getMediaFile();
                    if (needsAutoImageEnrichment(existingFile)
                            && payload.fileBytes() != null
                            && payload.fileBytes().length > 0) {
                        runDefaultImageEnrichment(user.getId(), existingFile, null, payload.fileBytes());
                        updated++;
                    } else {
                        skipped++;
                    }
                    continue;
                }

                byte[] bytes = payload.fileBytes() != null ? payload.fileBytes() : new byte[0];
                Optional<DetectedFileType> detectedOpt = fileTypeDetector.detectSupported(
                        metaItem.fileName(), bytes, metaItem.clientMimeType()
                );
                if (detectedOpt.isEmpty()) {
                    skipped++;
                    continue;
                }

                String sha256 = (metaItem.sha256Hash() != null && metaItem.sha256Hash().length() == 64)
                        ? metaItem.sha256Hash().toLowerCase()
                        : sha256HashService.hashStream(new java.io.ByteArrayInputStream(bytes));

                Optional<MediaFile> existingMediaOpt = mediaFileRepository.findByUserIdAndSha256Hash(user.getId(), sha256);
                if (existingMediaOpt.isPresent()) {
                    MediaFile canonical = existingMediaOpt.get();
                    boolean sameLink = existingLink.isPresent() && existingLink.get().getMediaFile().getId().equals(canonical.getId());
                    saveOrUpdateLink(
                            existingLink.orElse(null),
                            user,
                            source,
                            canonical,
                            metaItem.sourceFilePath(),
                            metaItem.fileSize(),
                            metaItem.fileModifiedAt(),
                            !sameLink
                    );
                    if (needsAutoImageEnrichment(canonical) && bytes.length > 0) {
                        runDefaultImageEnrichment(user.getId(), canonical, null, bytes);
                    }
                    if (sameLink) updated++;
                    else duplicates++;
                    continue;
                }

                DetectedFileType detected = detectedOpt.get();
                ExtractedMetadata extracted = bytes.length > 0
                        ? metadataExtractor.extractFromBytes(bytes, detected.mediaCategory(), detected.extension())
                        : ExtractedMetadata.empty();

                ExtractedMetadata merged = new ExtractedMetadata(
                        extracted.width() != null ? extracted.width() : metaItem.width(),
                        extracted.height() != null ? extracted.height() : metaItem.height(),
                        extracted.exifCapturedAt(),
                        extracted.gpsLatitude(),
                        extracted.gpsLongitude(),
                        extracted.cameraMake(),
                        extracted.cameraModel(),
                        extracted.durationSeconds() != null ? extracted.durationSeconds() : metaItem.durationSeconds(),
                        extracted.frameRate(),
                        extracted.sampleRate() != null ? extracted.sampleRate() : metaItem.sampleRate(),
                        extracted.pageCount()
                );

                MediaFile mediaFile = buildMediaFile(
                        user,
                        source,
                        metaItem.fileName(),
                        metaItem.sourceFilePath(),
                        detected,
                        metaItem.fileSize(),
                        metaItem.fileCreatedAt(),
                        metaItem.fileModifiedAt(),
                        sha256,
                        merged
                );
                mediaFile = mediaFileRepository.save(mediaFile);
                if (needsAutoImageEnrichment(mediaFile) && bytes.length > 0) {
                    runDefaultImageEnrichment(user.getId(), mediaFile, null, bytes);
                }
                saveOrUpdateLink(
                        existingLink.orElse(null),
                        user,
                        source,
                        mediaFile,
                        metaItem.sourceFilePath(),
                        metaItem.fileSize(),
                        metaItem.fileModifiedAt(),
                        false
                );

                if (existingLink.isPresent()) updated++;
                else newlyIndexed++;
            } catch (Exception ex) {
                log.warn("Failed to ingest browser file {}: {}", metaItem.fileName(), ex.getMessage());
                errors++;
            }
        }

        return new BatchOutcome(processed, newlyIndexed, updated, duplicates, skipped, errors, lastFileName);
    }

    @Transactional
    public void refreshSourceAggregates(MemorySource source, long skippedCount, long errorCount) {
        List<Object[]> rows = linkRepository.summarizeBySourceId(source.getId());
        long photos = 0;
        long videos = 0;
        long audio = 0;
        long docs = 0;
        long bytes = 0;

        for (Object[] row : rows) {
            String category = (String) row[0];
            long count = ((Number) row[1]).longValue();
            long catBytes = ((Number) row[2]).longValue();
            bytes += catBytes;
            switch (category) {
                case "IMAGE" -> photos = count;
                case "VIDEO" -> videos = count;
                case "AUDIO" -> audio = count;
                case "DOCUMENT" -> docs = count;
                default -> { }
            }
        }

        source.setPhotoCount(photos);
        source.setVideoCount(videos);
        source.setAudioCount(audio);
        source.setDocumentCount(docs);
        source.setOtherCount(0);
        source.setTotalBytes(bytes);
        source.setDuplicateCount(linkRepository.countBySourceIdAndDuplicateTrue(source.getId()));
        source.setSkippedCount(skippedCount);
        source.setErrorCount(errorCount);
        source.setScanStatus("INDEXED");
        source.setLastScannedAt(Instant.now());
        sourceRepository.save(source);
    }

    private boolean needsAutoImageEnrichment(MediaFile file) {
        if (file == null || file.getMediaCategory() == null) {
            return false;
        }
        String category = file.getMediaCategory().toUpperCase();
        boolean isImage = "IMAGE".equals(category);
        boolean isVisual = isImage || "VIDEO".equals(category);

        if (isImage && imageProcessingService != null && !imageProcessingService.isAlreadyProcessedForCurrentHash(file)) {
            return true;
        }
        if (isImage && objectDetectionService != null && isPendingObjectDetection(file)) {
            return true;
        }
        if (imageDescriptionService != null && imageDescriptionService.isSupportedForDescription(file) && isPendingDescription(file)) {
            return true;
        }
        if (isVisual && faceGroupingService != null && isPendingFaceDetection(file)) {
            return true;
        }
        return false;
    }

    private boolean isPendingObjectDetection(MediaFile file) {
        String status = file.getObjectDetectionStatus();
        return status == null || "PENDING".equalsIgnoreCase(status);
    }

    private boolean isPendingDescription(MediaFile file) {
        String status = file.getDescriptionStatus();
        return status == null || "PENDING".equalsIgnoreCase(status);
    }

    private boolean isPendingFaceDetection(MediaFile file) {
        String status = file.getFaceDetectionStatus();
        return status == null || "PENDING".equalsIgnoreCase(status);
    }

    private void runDefaultImageEnrichment(UUID userId, MediaFile file, Path diskPath, byte[] browserBytes) {
        String category = file.getMediaCategory() != null ? file.getMediaCategory().toUpperCase() : "";
        boolean isImage = "IMAGE".equals(category);
        boolean isVisual = isImage || "VIDEO".equals(category);

        if (isImage && imageProcessingService != null) {
            try {
                if (browserBytes != null && browserBytes.length > 0) {
                    imageProcessingService.processFromBytes(file, browserBytes, false);
                } else if (diskPath != null) {
                    imageProcessingService.processFromPath(file, diskPath, false);
                }
            } catch (Exception ex) {
                log.debug("Default EXIF/thumbnail processing skipped for {}: {}", file.getFileName(), ex.getMessage());
            }
        }

        boolean needsYolo = isImage && objectDetectionService != null && isPendingObjectDetection(file);
        boolean needsDesc = imageDescriptionService != null
                && imageDescriptionService.isSupportedForDescription(file)
                && isPendingDescription(file);
        boolean needsFaces = isVisual && faceGroupingService != null && isPendingFaceDetection(file);
        if (!needsYolo && !needsDesc && !needsFaces) {
            return;
        }

        if (needsYolo) {
            byte[] imageBytes = browserBytes;
            if ((imageBytes == null || imageBytes.length == 0) && diskPath != null) {
                try {
                    imageBytes = java.nio.file.Files.readAllBytes(diskPath);
                } catch (Exception ignored) {
                    imageBytes = null;
                }
            }
            if (imageBytes != null && imageBytes.length > 0) {
                try {
                    objectDetectionService.detectSingleImage(userId, file.getId(), imageBytes, false);
                } catch (Exception ex) {
                    log.debug("Default YOLO object detection skipped for {}: {}", file.getFileName(), ex.getMessage());
                }
            }
        }

        if (needsDesc) {
            try {
                imageDescriptionService.describeSingleFile(userId, file.getId(), browserBytes, false, "both");
            } catch (Exception ex) {
                log.debug("Default AI description skipped for {}: {}", file.getFileName(), ex.getMessage());
            }
        }

        if (needsFaces) {
            try {
                faceGroupingService.detectFacesSingleFile(userId, file.getId(), browserBytes, false);
            } catch (Exception ex) {
                log.debug("Default InsightFace detection skipped for {}: {}", file.getFileName(), ex.getMessage());
            }
        }
    }

    private static boolean isUnchanged(SourceMediaLink link, long fileSize, Instant modifiedAt) {
        if (link.getFileSize() != fileSize) {
            return false;
        }
        return Objects.equals(
                link.getFileModifiedAt() != null ? link.getFileModifiedAt().getEpochSecond() : null,
                modifiedAt != null ? modifiedAt.getEpochSecond() : null
        );
    }

    private void saveOrUpdateLink(
            SourceMediaLink existing,
            User user,
            MemorySource source,
            MediaFile mediaFile,
            String sourcePath,
            long fileSize,
            Instant modifiedAt,
            boolean duplicate
    ) {
        SourceMediaLink link = existing != null ? existing : new SourceMediaLink();
        link.setUser(user);
        link.setSource(source);
        link.setMediaFile(mediaFile);
        link.setSourceFilePath(sourcePath);
        link.setFileSize(fileSize);
        link.setFileModifiedAt(modifiedAt);
        link.setDuplicate(duplicate);
        linkRepository.save(link);
    }

    private static MediaFile buildMediaFile(
            User user,
            MemorySource source,
            String fileName,
            String normalizedPath,
            DetectedFileType detected,
            long fileSize,
            Instant createdAt,
            Instant modifiedAt,
            String sha256,
            ExtractedMetadata meta
    ) {
        MediaFile media = new MediaFile();
        media.setUser(user);
        media.setPrimarySource(source);
        media.setFileName(fileName);
        media.setNormalizedPath(normalizedPath);
        media.setExtension(detected.extension());
        media.setMediaCategory(detected.mediaCategory());
        media.setMimeType(detected.mimeType());
        media.setFileSize(fileSize);
        media.setFileCreatedAt(createdAt);
        media.setFileModifiedAt(modifiedAt);
        media.setSha256Hash(sha256);
        media.setWidth(meta.width());
        media.setHeight(meta.height());
        media.setExifCapturedAt(meta.exifCapturedAt());
        media.setGpsLatitude(meta.gpsLatitude());
        media.setGpsLongitude(meta.gpsLongitude());
        media.setCameraMake(meta.cameraMake());
        media.setCameraModel(meta.cameraModel());
        media.setDurationSeconds(meta.durationSeconds());
        media.setFrameRate(meta.frameRate());
        media.setSampleRate(meta.sampleRate());
        media.setPageCount(meta.pageCount());
        media.setProcessingStatus("INDEXED");
        return media;
    }
}
