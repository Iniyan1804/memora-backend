package com.memoryengine.features.media.service;

import com.memoryengine.features.media.dto.MediaDtos.ObjectDetectionBatchSummaryDto;
import com.memoryengine.features.media.dto.MediaDtos.ObjectLabelSummaryDto;
import com.memoryengine.features.media.entity.DetectedObject;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.DetectedObjectRepository;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.repository.SourceMediaLinkRepository;
import com.memoryengine.features.media.service.AiVisionClient.AiDetectionItem;
import com.memoryengine.features.media.service.AiVisionClient.AiObjectDetectionResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class ObjectDetectionService {

    private static final Logger log = LoggerFactory.getLogger(ObjectDetectionService.class);

    public enum DetectionOutcome {
        PROCESSED,
        SKIPPED_UNCHANGED,
        UNAVAILABLE,
        FAILED
    }

    public record SingleDetectionResult(DetectionOutcome outcome, int detectedCount) {
    }

    private final AiVisionClient aiVisionClient;
    private final DetectedObjectRepository detectedObjectRepository;
    private final MediaFileRepository mediaFileRepository;
    private final SourceMediaLinkRepository linkRepository;

    public ObjectDetectionService(
            AiVisionClient aiVisionClient,
            DetectedObjectRepository detectedObjectRepository,
            MediaFileRepository mediaFileRepository,
            SourceMediaLinkRepository linkRepository
    ) {
        this.aiVisionClient = aiVisionClient;
        this.detectedObjectRepository = detectedObjectRepository;
        this.mediaFileRepository = mediaFileRepository;
        this.linkRepository = linkRepository;
    }

    public boolean isAlreadyDetectedForCurrentHash(MediaFile mediaFile) {
        if (mediaFile == null || mediaFile.getId() == null || !"IMAGE".equalsIgnoreCase(mediaFile.getMediaCategory())) {
            return true;
        }
        return "COMPLETED".equalsIgnoreCase(mediaFile.getObjectDetectionStatus())
                && mediaFile.getSha256Hash() != null
                && mediaFile.getSha256Hash().equals(mediaFile.getObjectDetectedSha256());
    }

    @Transactional
    public SingleDetectionResult detectSingleImage(
            UUID userId,
            UUID mediaFileId,
            byte[] uploadedBytes,
            boolean force
    ) {
        MediaFile file = mediaFileRepository.findByIdAndUserId(mediaFileId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Image not found"));

        if (!"IMAGE".equalsIgnoreCase(file.getMediaCategory())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Object detection only supports image files");
        }

        if (!force && isAlreadyDetectedForCurrentHash(file)) {
            int existingCount = detectedObjectRepository.findByMediaFileIdAndUserIdOrderByConfidenceDesc(mediaFileId, userId).size();
            return new SingleDetectionResult(DetectionOutcome.SKIPPED_UNCHANGED, existingCount);
        }

        byte[] bytes = uploadedBytes != null && uploadedBytes.length > 0 ? uploadedBytes : null;
        if (bytes == null) {
            Path localPath = VisionMediaUtils.resolveReadableLocalPath(file, linkRepository);
            if (localPath == null) {
                return new SingleDetectionResult(DetectionOutcome.UNAVAILABLE, 0);
            }
            try {
                bytes = Files.readAllBytes(localPath);
            } catch (Exception ex) {
                recordFailure(file, "Unable to read local image file: " + ex.getMessage());
                return new SingleDetectionResult(DetectionOutcome.FAILED, 0);
            }
        }

        return runDetectionAndPersist(file, bytes);
    }

    @Transactional
    public ObjectDetectionBatchSummaryDto detectObjectsForRegisteredImages(
            UUID userId,
            UUID sourceId,
            boolean force
    ) {
        List<MediaFile> images = sourceId != null
                ? mediaFileRepository.findRegisteredImagesBySourceId(userId, sourceId)
                : mediaFileRepository.findByUserIdAndMediaCategoryOrderByCreatedAtDesc(userId, "IMAGE");

        long processed = 0;
        long skipped = 0;
        long failed = 0;
        long unavailable = 0;
        long detectedObjectsTotal = 0;

        for (MediaFile image : images) {
            if (!force && isAlreadyDetectedForCurrentHash(image)) {
                skipped++;
                continue;
            }

            Path localPath = VisionMediaUtils.resolveReadableLocalPath(image, linkRepository);
            if (localPath == null) {
                unavailable++;
                continue;
            }

            try {
                byte[] bytes = Files.readAllBytes(localPath);
                SingleDetectionResult result = runDetectionAndPersist(image, bytes);
                switch (result.outcome()) {
                    case PROCESSED -> {
                        processed++;
                        detectedObjectsTotal += result.detectedCount();
                    }
                    case SKIPPED_UNCHANGED -> skipped++;
                    case FAILED -> failed++;
                    case UNAVAILABLE -> unavailable++;
                }
            } catch (Exception ex) {
                recordFailure(image, "Unable to read image file: " + ex.getMessage());
                failed++;
            }
        }

        return new ObjectDetectionBatchSummaryDto(
                images.size(), processed, skipped, failed, unavailable, detectedObjectsTotal
        );
    }

    @Transactional(readOnly = true)
    public List<ObjectLabelSummaryDto> listDetectedObjectLabels(UUID userId) {
        return detectedObjectRepository.summarizeLabelsByUser(userId)
                .stream()
                .map(row -> new ObjectLabelSummaryDto(
                        (String) row[0],
                        (String) row[1],
                        ((Number) row[2]).longValue()
                ))
                .toList();
    }

    private SingleDetectionResult runDetectionAndPersist(MediaFile file, byte[] bytes) {
        try {
            AiObjectDetectionResponse response = aiVisionClient.detectObjects(
                    file.getFileName(), file.getMimeType(), bytes
            );

            detectedObjectRepository.deleteByMediaFileId(file.getId());

            List<DetectedObject> savedEntities = new ArrayList<>();
            if (response.detections() != null) {
                for (AiDetectionItem item : response.detections()) {
                    DetectedObject entity = new DetectedObject();
                    entity.setMediaFile(file);
                    entity.setUser(file.getUser());
                    entity.setLabel(VisionMediaUtils.sanitize(item.label(), 100));
                    entity.setCategory(VisionMediaUtils.sanitize(item.category(), 64));
                    entity.setConfidence(item.confidence());
                    entity.setBboxX1(item.bboxX1());
                    entity.setBboxY1(item.bboxY1());
                    entity.setBboxX2(item.bboxX2());
                    entity.setBboxY2(item.bboxY2());
                    entity.setNormX1(clamp01(item.normX1()));
                    entity.setNormY1(clamp01(item.normY1()));
                    entity.setNormX2(clamp01(item.normX2()));
                    entity.setNormY2(clamp01(item.normY2()));
                    entity.setImageWidth(response.imageWidth());
                    entity.setImageHeight(response.imageHeight());
                    entity.setModelName(VisionMediaUtils.sanitize(response.modelName(), 80));
                    entity.setDetectedSha256(file.getSha256Hash());
                    savedEntities.add(entity);
                }
            }

            if (!savedEntities.isEmpty()) {
                detectedObjectRepository.saveAll(savedEntities);
            }

            file.setObjectDetectionStatus("COMPLETED");
            file.setObjectDetectionModel(VisionMediaUtils.sanitize(response.modelName(), 80));
            file.setObjectDetectedSha256(file.getSha256Hash());
            file.setObjectDetectionError(null);
            file.setObjectDetectedAt(Instant.now());
            mediaFileRepository.save(file);

            return new SingleDetectionResult(DetectionOutcome.PROCESSED, savedEntities.size());
        } catch (Exception ex) {
            log.warn("Object detection failed for image {}: {}", file.getFileName(), ex.getMessage());
            recordFailure(file, ex.getMessage());
            return new SingleDetectionResult(DetectionOutcome.FAILED, 0);
        }
    }

    private void recordFailure(MediaFile file, String message) {
        file.setObjectDetectionStatus("FAILED");
        file.setObjectDetectionError(VisionMediaUtils.sanitize(message, 1000));
        file.setObjectDetectedAt(Instant.now());
        mediaFileRepository.save(file);
    }

    private static double clamp01(double val) {
        if (!Double.isFinite(val)) return 0.0;
        return Math.max(0.0, Math.min(1.0, val));
    }
}
