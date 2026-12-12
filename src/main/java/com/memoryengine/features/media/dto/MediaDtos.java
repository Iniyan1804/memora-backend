package com.memoryengine.features.media.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class MediaDtos {

    private MediaDtos() {
    }

    public record ImageMetadataDto(
            UUID id,
            Integer width,
            Integer height,
            Integer orientation,
            String orientationLabel,
            Instant capturedAt,
            String captureTimezoneOffset,
            String cameraMake,
            String cameraModel,
            String lensMake,
            String lensModel,
            Integer isoSpeed,
            String aperture,
            String shutterSpeed,
            Double focalLengthMm,
            Boolean flashFired,
            String flashDescription,
            String whiteBalance,
            String colorSpace,
            Double gpsLatitude,
            Double gpsLongitude,
            Double gpsAltitude,
            String exifStatus,
            Map<String, String> exifRawTags,
            String thumbnailUrl,
            Integer thumbnailWidth,
            Integer thumbnailHeight,
            String thumbnailStatus,
            String processingError,
            Instant extractedAt
    ) {
    }

    public record DetectedObjectDto(
            UUID id,
            String label,
            String category,
            double confidence,
            double bboxX1,
            double bboxY1,
            double bboxX2,
            double bboxY2,
            double normX1,
            double normY1,
            double normX2,
            double normY2,
            Integer imageWidth,
            Integer imageHeight,
            String modelName
    ) {
    }

    public record ObjectLabelSummaryDto(
            String label,
            String category,
            long imageCount
    ) {
    }

    public record ObjectDetectionBatchSummaryDto(
            long totalImages,
            long processedCount,
            long skippedUnchangedCount,
            long failedCount,
            long unavailableCount,
            long detectedObjectsTotal
    ) {
    }

    public record ImageDescriptionDto(
            UUID id,
            String shortCaption,
            String descriptionText,
            String modelName,
            String provider,
            boolean isAiGenerated,
            Instant updatedAt
    ) {
    }

    public record ImageDescriptionBatchSummaryDto(
            long totalImages,
            long processedCount,
            long skippedUnchangedCount,
            long failedCount,
            long unavailableCount
    ) {
    }

    public record PersonClusterDto(
            UUID id,
            String displayName,
            String category,
            UUID coverFaceId,
            String coverThumbnailUrl,
            int faceCount,
            boolean confirmed,
            boolean hidden,
            Instant updatedAt
    ) {
    }

    public record SharedPersonDto(
            UUID personClusterId,
            String displayName,
            String category,
            String linkSource
    ) {
    }

    public record MergeSuggestionDto(
            PersonClusterDto source,
            PersonClusterDto target,
            double similarityScore
    ) {
    }

    public record ReclusterSummaryDto(
            long clustersMerged,
            long facesReassigned,
            long activeClusters
    ) {
    }

    public record DetectedFaceDto(
            UUID id,
            UUID mediaFileId,
            UUID personClusterId,
            String personDisplayName,
            double bboxX1,
            double bboxY1,
            double bboxX2,
            double bboxY2,
            double normX1,
            double normY1,
            double normX2,
            double normY2,
            double confidence,
            double qualityScore,
            String faceThumbnailUrl,
            Double frameTimeSeconds,
            boolean userVerified
    ) {
    }

    public record FaceDetectionBatchSummaryDto(
            long totalFiles,
            long processedCount,
            long skippedUnchangedCount,
            long failedCount,
            long unavailableCount,
            long detectedFacesTotal
    ) {
    }

    public record PersonalNoteDto(
            UUID id,
            String title,
            String noteText,
            String placeContext,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record MediaFileDto(
            UUID id,
            String fileName,
            String sourcePath,
            String extension,
            String mediaCategory,
            String mimeType,
            long fileSize,
            Instant fileCreatedAt,
            Instant fileModifiedAt,
            String sha256Hash,
            boolean duplicate,
            Integer width,
            Integer height,
            Instant exifCapturedAt,
            Double gpsLatitude,
            Double gpsLongitude,
            String cameraMake,
            String cameraModel,
            Double durationSeconds,
            Double frameRate,
            Integer sampleRate,
            Integer pageCount,
            String processingStatus,
            Instant createdAt,
            String thumbnailUrl,
            ImageMetadataDto imageMetadata,
            String objectDetectionStatus,
            String objectDetectionModel,
            String objectDetectionError,
            Instant objectDetectedAt,
            List<DetectedObjectDto> detectedObjects,
            ImageDescriptionDto imageDescription,
            String descriptionStatus,
            String descriptionError,
            Instant describedAt,
            String faceDetectionStatus,
            String faceDetectionError,
            Instant faceDetectedAt,
            List<DetectedFaceDto> detectedFaces,
            List<PersonalNoteDto> personalNotes,
            List<SharedPersonDto> sharedPeople
    ) {
    }

    public record LinkedSourceSummary(
            UUID sourceId,
            String folderName,
            String rootPath,
            String sourceFilePath,
            boolean duplicate,
            String sourceMode
    ) {
    }

    public record MediaFileDetailDto(
            MediaFileDto file,
            List<LinkedSourceSummary> linkedSources
    ) {
    }

    public record ImageProcessSummaryDto(
            long totalImages,
            long processedCount,
            long skippedUnchangedCount,
            long failedCount,
            long unavailableCount
    ) {
    }

    public record TimelinePreviewItem(
            UUID id,
            String fileName,
            boolean hasThumbnail
    ) {
    }

    public record TimelineYearBucket(
            int year,
            long totalCount,
            long photoCount,
            long videoCount,
            List<TimelinePreviewItem> previews
    ) {
    }

    public record MediaInsightsDto(
            long totalIndexedFiles,
            long photoCount,
            long videoCount,
            long audioCount,
            long documentCount,
            long exifExtractedCount,
            long gpsTaggedCount,
            long thumbnailsReadyCount,
            long pendingImageCount,
            List<TimelineYearBucket> timelineYears
    ) {
    }

    public record BrowserFileCheckItem(
            String sourceFilePath,
            long fileSize,
            Instant fileModifiedAt,
            String sha256Hash
    ) {
    }

    public record BrowserIncrementalCheckResponse(
            List<String> pathsNeedingUpload,
            long skippedUnchangedCount,
            long linkedDuplicateCount
    ) {
    }

    public record BrowserFileMetadataItem(
            String sourceFilePath,
            String fileName,
            long fileSize,
            Instant fileCreatedAt,
            Instant fileModifiedAt,
            String sha256Hash,
            String clientMimeType,
            Integer width,
            Integer height,
            Double durationSeconds,
            Integer sampleRate
    ) {
    }
}
