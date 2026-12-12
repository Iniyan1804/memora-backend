package com.memoryengine.features.media.service;

import com.memoryengine.features.media.dto.MediaDtos.ImageDescriptionBatchSummaryDto;
import com.memoryengine.features.media.entity.ImageDescription;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.ImageDescriptionRepository;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.repository.SourceMediaLinkRepository;
import com.memoryengine.features.media.service.AiVisionClient.AiImageDescriptionResponse;
import com.memoryengine.features.media.service.AiVisionClient.AiMediaDescriptionResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class ImageDescriptionService {

    private static final Logger log = LoggerFactory.getLogger(ImageDescriptionService.class);
    private static final Set<String> DESCRIBABLE_CATEGORIES = Set.of("IMAGE", "VIDEO", "DOCUMENT", "AUDIO");

    public enum DescriptionOutcome {
        PROCESSED,
        SKIPPED_UNCHANGED,
        UNAVAILABLE,
        FAILED
    }

    private final AiVisionClient aiVisionClient;
    private final ImageDescriptionRepository imageDescriptionRepository;
    private final MediaFileRepository mediaFileRepository;
    private final SourceMediaLinkRepository linkRepository;

    public ImageDescriptionService(
            AiVisionClient aiVisionClient,
            ImageDescriptionRepository imageDescriptionRepository,
            MediaFileRepository mediaFileRepository,
            SourceMediaLinkRepository linkRepository
    ) {
        this.aiVisionClient = aiVisionClient;
        this.imageDescriptionRepository = imageDescriptionRepository;
        this.mediaFileRepository = mediaFileRepository;
        this.linkRepository = linkRepository;
    }

    public boolean isSupportedForDescription(MediaFile mediaFile) {
        if (mediaFile == null || mediaFile.getMediaCategory() == null) {
            return false;
        }
        return DESCRIBABLE_CATEGORIES.contains(mediaFile.getMediaCategory().toUpperCase(Locale.ROOT));
    }

    public boolean isAlreadyDescribedForCurrentHash(MediaFile mediaFile) {
        if (mediaFile == null || mediaFile.getId() == null || !isSupportedForDescription(mediaFile)) {
            return true;
        }
        if (!"COMPLETED".equalsIgnoreCase(mediaFile.getDescriptionStatus()) || mediaFile.getSha256Hash() == null) {
            return false;
        }
        Optional<ImageDescription> existing = imageDescriptionRepository.findByMediaFileIdAndUserId(
                mediaFile.getId(), mediaFile.getUser().getId()
        );
        return existing.isPresent()
                && mediaFile.getSha256Hash().equals(existing.get().getDescribedSha256());
    }

    @Transactional
    public DescriptionOutcome describeSingleImage(
            UUID userId,
            UUID mediaFileId,
            byte[] uploadedBytes,
            boolean force,
            String detailLevel
    ) {
        return describeSingleFile(userId, mediaFileId, uploadedBytes, force, detailLevel);
    }

    @Transactional
    public DescriptionOutcome describeSingleFile(
            UUID userId,
            UUID mediaFileId,
            byte[] uploadedBytes,
            boolean force,
            String detailLevel
    ) {
        MediaFile file = mediaFileRepository.findByIdAndUserId(mediaFileId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Media file not found"));

        if (!isSupportedForDescription(file)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "AI description is not supported for this file type");
        }

        if (!force && isAlreadyDescribedForCurrentHash(file)) {
            return DescriptionOutcome.SKIPPED_UNCHANGED;
        }

        String category = file.getMediaCategory().toUpperCase(Locale.ROOT);
        byte[] bytes = (uploadedBytes != null && uploadedBytes.length > 0) ? uploadedBytes : null;
        String localFilePath = null;

        if (bytes == null) {
            Path localPath = VisionMediaUtils.resolveReadableLocalPath(file, linkRepository);
            if (localPath == null) {
                return DescriptionOutcome.UNAVAILABLE;
            }
            if ("VIDEO".equals(category) || "AUDIO".equals(category)) {
                localFilePath = localPath.toString();
            } else {
                try {
                    bytes = Files.readAllBytes(localPath);
                } catch (Exception ex) {
                    recordFailure(file, "Unable to read local file: " + ex.getMessage());
                    return DescriptionOutcome.FAILED;
                }
            }
        }

        return runDescriptionAndPersist(file, category, localFilePath, bytes, detailLevel);
    }

    @Transactional
    public ImageDescriptionBatchSummaryDto describeRegisteredImages(
            UUID userId,
            UUID sourceId,
            boolean force,
            String detailLevel
    ) {
        return describeRegisteredFiles(userId, "IMAGE", sourceId, force, detailLevel);
    }

    @Transactional
    public ImageDescriptionBatchSummaryDto describeRegisteredFiles(
            UUID userId,
            String category,
            UUID sourceId,
            boolean force,
            String detailLevel
    ) {
        String normalizedCat = (category == null || category.isBlank())
                ? "ALL"
                : category.trim().toUpperCase(Locale.ROOT);

        List<MediaFile> files;
        if ("ALL".equals(normalizedCat)) {
            files = sourceId != null
                    ? mediaFileRepository.findRegisteredFilesBySourceId(userId, sourceId)
                    : mediaFileRepository.findByUserIdOrderByCreatedAtDesc(userId);
        } else {
            files = sourceId != null
                    ? mediaFileRepository.findRegisteredFilesBySourceIdAndCategory(userId, sourceId, normalizedCat)
                    : mediaFileRepository.findByUserIdAndMediaCategoryOrderByCreatedAtDesc(userId, normalizedCat);
        }

        long eligible = 0;
        long processed = 0;
        long skipped = 0;
        long failed = 0;
        long unavailable = 0;

        for (MediaFile file : files) {
            if (!isSupportedForDescription(file)) {
                continue;
            }
            eligible++;

            if (!force && isAlreadyDescribedForCurrentHash(file)) {
                skipped++;
                continue;
            }

            Path localPath = VisionMediaUtils.resolveReadableLocalPath(file, linkRepository);
            if (localPath == null) {
                unavailable++;
                continue;
            }

            String fileCat = file.getMediaCategory().toUpperCase(Locale.ROOT);
            try {
                DescriptionOutcome outcome;
                if ("VIDEO".equals(fileCat) || "AUDIO".equals(fileCat)) {
                    outcome = runDescriptionAndPersist(file, fileCat, localPath.toString(), null, detailLevel);
                } else {
                    byte[] bytes = Files.readAllBytes(localPath);
                    outcome = runDescriptionAndPersist(file, fileCat, null, bytes, detailLevel);
                }
                switch (outcome) {
                    case PROCESSED -> processed++;
                    case SKIPPED_UNCHANGED -> skipped++;
                    case FAILED -> failed++;
                    case UNAVAILABLE -> unavailable++;
                }
            } catch (Exception ex) {
                recordFailure(file, "Unable to read file: " + ex.getMessage());
                failed++;
            }
        }

        return new ImageDescriptionBatchSummaryDto(eligible, processed, skipped, failed, unavailable);
    }

    private DescriptionOutcome runDescriptionAndPersist(
            MediaFile file,
            String category,
            String localFilePath,
            byte[] bytes,
            String detailLevel
    ) {
        try {
            String rawShort;
            String rawDetailed;
            String rawModel;
            String rawProvider;

            switch (category) {
                case "IMAGE" -> {
                    AiImageDescriptionResponse res = aiVisionClient.describeImage(
                            file.getFileName(), file.getMimeType(), bytes, detailLevel
                    );
                    rawShort = res.shortCaption();
                    rawDetailed = res.detailedDescription();
                    rawModel = res.modelName();
                    rawProvider = res.provider();
                }
                case "VIDEO" -> {
                    AiMediaDescriptionResponse res = aiVisionClient.describeVideo(
                            file.getFileName(), file.getMimeType(), localFilePath, bytes
                    );
                    rawShort = res.shortCaption();
                    rawDetailed = res.detailedDescription();
                    rawModel = res.modelName();
                    rawProvider = res.provider();
                }
                case "DOCUMENT" -> {
                    AiMediaDescriptionResponse res = aiVisionClient.describeDocument(
                            file.getFileName(), file.getMimeType(), bytes
                    );
                    rawShort = res.shortCaption();
                    rawDetailed = res.detailedDescription();
                    rawModel = res.modelName();
                    rawProvider = res.provider();
                }
                case "AUDIO" -> {
                    AiMediaDescriptionResponse res = aiVisionClient.describeAudio(
                            file.getFileName(), file.getMimeType(), localFilePath, bytes
                    );
                    rawShort = res.shortCaption();
                    rawDetailed = res.detailedDescription();
                    rawModel = res.modelName();
                    rawProvider = res.provider();
                }
                default -> {
                    recordFailure(file, "Unsupported media category: " + category);
                    return DescriptionOutcome.FAILED;
                }
            }

            String shortCaption = VisionMediaUtils.sanitize(rawShort, 1000);
            String detailed = VisionMediaUtils.sanitize(rawDetailed, 8000);
            if (detailed.isEmpty()) {
                detailed = shortCaption;
            }
            if (shortCaption.isEmpty()) {
                shortCaption = detailed;
            }
            if (detailed.isEmpty()) {
                recordFailure(file, "AI service returned an empty description");
                return DescriptionOutcome.FAILED;
            }

            ImageDescription entity = imageDescriptionRepository
                    .findByMediaFileIdAndUserId(file.getId(), file.getUser().getId())
                    .orElseGet(ImageDescription::new);

            entity.setMediaFile(file);
            entity.setUser(file.getUser());
            entity.setMediaCategory(category);
            entity.setShortCaption(shortCaption);
            entity.setDescriptionText(detailed);
            entity.setModelName(VisionMediaUtils.sanitize(
                    rawModel != null && !rawModel.isBlank() ? rawModel : "microsoft/Florence-2-base", 120
            ));
            entity.setProvider(VisionMediaUtils.sanitize(
                    rawProvider != null && !rawProvider.isBlank() ? rawProvider : "local-florence-2", 64
            ));
            entity.setAiGenerated(true);
            entity.setDescribedSha256(file.getSha256Hash());
            imageDescriptionRepository.save(entity);

            file.setDescriptionStatus("COMPLETED");
            file.setDescriptionError(null);
            file.setDescribedAt(Instant.now());
            mediaFileRepository.save(file);

            return DescriptionOutcome.PROCESSED;
        } catch (Exception ex) {
            log.warn("AI description failed for {} ({}): {}", file.getFileName(), category, ex.getMessage());
            recordFailure(file, ex.getMessage());
            return DescriptionOutcome.FAILED;
        }
    }

    private void recordFailure(MediaFile file, String message) {
        file.setDescriptionStatus("FAILED");
        file.setDescriptionError(VisionMediaUtils.sanitize(message, 1000));
        file.setDescribedAt(Instant.now());
        mediaFileRepository.save(file);
    }
}
