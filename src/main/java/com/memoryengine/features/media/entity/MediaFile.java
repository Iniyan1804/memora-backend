package com.memoryengine.features.media.entity;

import com.memoryengine.features.memory.model.MemorySource;
import com.memoryengine.features.user.model.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "media_files")
public class MediaFile {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "primary_source_id")
    private MemorySource primarySource;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "normalized_path", nullable = false, length = 1024)
    private String normalizedPath;

    @Column(nullable = false, length = 24)
    private String extension;

    @Column(name = "media_category", nullable = false, length = 24)
    private String mediaCategory;

    @Column(name = "mime_type", nullable = false, length = 128)
    private String mimeType;

    @Column(name = "file_size", nullable = false)
    private long fileSize;

    @Column(name = "file_created_at")
    private Instant fileCreatedAt;

    @Column(name = "file_modified_at")
    private Instant fileModifiedAt;

    @Column(name = "sha256_hash", nullable = false, length = 64)
    private String sha256Hash;

    private Integer width;
    private Integer height;

    @Column(name = "exif_captured_at")
    private Instant exifCapturedAt;

    @Column(name = "gps_latitude")
    private Double gpsLatitude;

    @Column(name = "gps_longitude")
    private Double gpsLongitude;

    @Column(name = "camera_make", length = 120)
    private String cameraMake;

    @Column(name = "camera_model", length = 120)
    private String cameraModel;

    @Column(name = "duration_seconds")
    private Double durationSeconds;

    @Column(name = "frame_rate")
    private Double frameRate;

    @Column(name = "sample_rate")
    private Integer sampleRate;

    @Column(name = "page_count")
    private Integer pageCount;

    @Column(name = "processing_status", nullable = false, length = 32)
    private String processingStatus = "INDEXED";

    @Column(name = "object_detection_status", nullable = false, length = 24)
    private String objectDetectionStatus = "PENDING";

    @Column(name = "object_detection_model", length = 80)
    private String objectDetectionModel;

    @Column(name = "object_detected_sha256", length = 64)
    private String objectDetectedSha256;

    @Column(name = "object_detection_error")
    private String objectDetectionError;

    @Column(name = "object_detected_at")
    private Instant objectDetectedAt;

    @Column(name = "description_status", nullable = false, length = 24)
    private String descriptionStatus = "PENDING";

    @Column(name = "description_error")
    private String descriptionError;

    @Column(name = "described_at")
    private Instant describedAt;

    @Column(name = "face_detection_status", nullable = false, length = 24)
    private String faceDetectionStatus = "PENDING";

    @Column(name = "face_detection_error")
    private String faceDetectionError;

    @Column(name = "face_detected_at")
    private Instant faceDetectedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public MemorySource getPrimarySource() {
        return primarySource;
    }

    public void setPrimarySource(MemorySource primarySource) {
        this.primarySource = primarySource;
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public String getNormalizedPath() {
        return normalizedPath;
    }

    public void setNormalizedPath(String normalizedPath) {
        this.normalizedPath = normalizedPath;
    }

    public String getExtension() {
        return extension;
    }

    public void setExtension(String extension) {
        this.extension = extension;
    }

    public String getMediaCategory() {
        return mediaCategory;
    }

    public void setMediaCategory(String mediaCategory) {
        this.mediaCategory = mediaCategory;
    }

    public String getMimeType() {
        return mimeType;
    }

    public void setMimeType(String mimeType) {
        this.mimeType = mimeType;
    }

    public long getFileSize() {
        return fileSize;
    }

    public void setFileSize(long fileSize) {
        this.fileSize = fileSize;
    }

    public Instant getFileCreatedAt() {
        return fileCreatedAt;
    }

    public void setFileCreatedAt(Instant fileCreatedAt) {
        this.fileCreatedAt = fileCreatedAt;
    }

    public Instant getFileModifiedAt() {
        return fileModifiedAt;
    }

    public void setFileModifiedAt(Instant fileModifiedAt) {
        this.fileModifiedAt = fileModifiedAt;
    }

    public String getSha256Hash() {
        return sha256Hash;
    }

    public void setSha256Hash(String sha256Hash) {
        this.sha256Hash = sha256Hash;
    }

    public Integer getWidth() {
        return width;
    }

    public void setWidth(Integer width) {
        this.width = width;
    }

    public Integer getHeight() {
        return height;
    }

    public void setHeight(Integer height) {
        this.height = height;
    }

    public Instant getExifCapturedAt() {
        return exifCapturedAt;
    }

    public void setExifCapturedAt(Instant exifCapturedAt) {
        this.exifCapturedAt = exifCapturedAt;
    }

    public Double getGpsLatitude() {
        return gpsLatitude;
    }

    public void setGpsLatitude(Double gpsLatitude) {
        this.gpsLatitude = gpsLatitude;
    }

    public Double getGpsLongitude() {
        return gpsLongitude;
    }

    public void setGpsLongitude(Double gpsLongitude) {
        this.gpsLongitude = gpsLongitude;
    }

    public String getCameraMake() {
        return cameraMake;
    }

    public void setCameraMake(String cameraMake) {
        this.cameraMake = cameraMake;
    }

    public String getCameraModel() {
        return cameraModel;
    }

    public void setCameraModel(String cameraModel) {
        this.cameraModel = cameraModel;
    }

    public Double getDurationSeconds() {
        return durationSeconds;
    }

    public void setDurationSeconds(Double durationSeconds) {
        this.durationSeconds = durationSeconds;
    }

    public Double getFrameRate() {
        return frameRate;
    }

    public void setFrameRate(Double frameRate) {
        this.frameRate = frameRate;
    }

    public Integer getSampleRate() {
        return sampleRate;
    }

    public void setSampleRate(Integer sampleRate) {
        this.sampleRate = sampleRate;
    }

    public Integer getPageCount() {
        return pageCount;
    }

    public void setPageCount(Integer pageCount) {
        this.pageCount = pageCount;
    }

    public String getProcessingStatus() {
        return processingStatus;
    }

    public void setProcessingStatus(String processingStatus) {
        this.processingStatus = processingStatus;
    }

    public String getObjectDetectionStatus() {
        return objectDetectionStatus;
    }

    public void setObjectDetectionStatus(String objectDetectionStatus) {
        this.objectDetectionStatus = objectDetectionStatus;
    }

    public String getObjectDetectionModel() {
        return objectDetectionModel;
    }

    public void setObjectDetectionModel(String objectDetectionModel) {
        this.objectDetectionModel = objectDetectionModel;
    }

    public String getObjectDetectedSha256() {
        return objectDetectedSha256;
    }

    public void setObjectDetectedSha256(String objectDetectedSha256) {
        this.objectDetectedSha256 = objectDetectedSha256;
    }

    public String getObjectDetectionError() {
        return objectDetectionError;
    }

    public void setObjectDetectionError(String objectDetectionError) {
        this.objectDetectionError = objectDetectionError;
    }

    public Instant getObjectDetectedAt() {
        return objectDetectedAt;
    }

    public void setObjectDetectedAt(Instant objectDetectedAt) {
        this.objectDetectedAt = objectDetectedAt;
    }

    public String getDescriptionStatus() {
        return descriptionStatus;
    }

    public void setDescriptionStatus(String descriptionStatus) {
        this.descriptionStatus = descriptionStatus;
    }

    public String getDescriptionError() {
        return descriptionError;
    }

    public void setDescriptionError(String descriptionError) {
        this.descriptionError = descriptionError;
    }

    public Instant getDescribedAt() {
        return describedAt;
    }

    public void setDescribedAt(Instant describedAt) {
        this.describedAt = describedAt;
    }

    public String getFaceDetectionStatus() {
        return faceDetectionStatus;
    }

    public void setFaceDetectionStatus(String faceDetectionStatus) {
        this.faceDetectionStatus = faceDetectionStatus;
    }

    public String getFaceDetectionError() {
        return faceDetectionError;
    }

    public void setFaceDetectionError(String faceDetectionError) {
        this.faceDetectionError = faceDetectionError;
    }

    public Instant getFaceDetectedAt() {
        return faceDetectedAt;
    }

    public void setFaceDetectedAt(Instant faceDetectedAt) {
        this.faceDetectedAt = faceDetectedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
