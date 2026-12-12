package com.memoryengine.features.media.entity;

import com.memoryengine.features.user.model.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "image_metadata")
public class ImageMetadata {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "media_file_id", nullable = false, unique = true)
    private MediaFile mediaFile;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    private Integer width;
    private Integer height;
    private Integer orientation;

    @Column(name = "orientation_label", length = 64)
    private String orientationLabel;

    @Column(name = "captured_at")
    private Instant capturedAt;

    @Column(name = "capture_timezone_offset", length = 16)
    private String captureTimezoneOffset;

    @Column(name = "camera_make", length = 120)
    private String cameraMake;

    @Column(name = "camera_model", length = 120)
    private String cameraModel;

    @Column(name = "lens_make", length = 120)
    private String lensMake;

    @Column(name = "lens_model", length = 120)
    private String lensModel;

    @Column(name = "iso_speed")
    private Integer isoSpeed;

    @Column(length = 32)
    private String aperture;

    @Column(name = "shutter_speed", length = 48)
    private String shutterSpeed;

    @Column(name = "focal_length_mm")
    private Double focalLengthMm;

    @Column(name = "flash_fired")
    private Boolean flashFired;

    @Column(name = "flash_description", length = 120)
    private String flashDescription;

    @Column(name = "white_balance", length = 64)
    private String whiteBalance;

    @Column(name = "color_space", length = 64)
    private String colorSpace;

    @Column(name = "gps_latitude")
    private Double gpsLatitude;

    @Column(name = "gps_longitude")
    private Double gpsLongitude;

    @Column(name = "gps_altitude")
    private Double gpsAltitude;

    @Column(name = "exif_status", nullable = false, length = 24)
    private String exifStatus = "PENDING";

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "exif_raw_json", columnDefinition = "jsonb")
    @ColumnTransformer(write = "CAST(? AS jsonb)")
    private String exifRawJson;

    @Column(name = "thumbnail_path", length = 512)
    private String thumbnailPath;

    @Column(name = "thumbnail_width")
    private Integer thumbnailWidth;

    @Column(name = "thumbnail_height")
    private Integer thumbnailHeight;

    @Column(name = "thumbnail_status", nullable = false, length = 24)
    private String thumbnailStatus = "PENDING";

    @Column(name = "processed_sha256", nullable = false, length = 64)
    private String processedSha256;

    @Column(name = "processing_error")
    private String processingError;

    @Column(name = "extracted_at", nullable = false)
    private Instant extractedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
        if (this.extractedAt == null) {
            this.extractedAt = now;
        }
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public MediaFile getMediaFile() {
        return mediaFile;
    }

    public void setMediaFile(MediaFile mediaFile) {
        this.mediaFile = mediaFile;
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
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

    public Integer getOrientation() {
        return orientation;
    }

    public void setOrientation(Integer orientation) {
        this.orientation = orientation;
    }

    public String getOrientationLabel() {
        return orientationLabel;
    }

    public void setOrientationLabel(String orientationLabel) {
        this.orientationLabel = orientationLabel;
    }

    public Instant getCapturedAt() {
        return capturedAt;
    }

    public void setCapturedAt(Instant capturedAt) {
        this.capturedAt = capturedAt;
    }

    public String getCaptureTimezoneOffset() {
        return captureTimezoneOffset;
    }

    public void setCaptureTimezoneOffset(String captureTimezoneOffset) {
        this.captureTimezoneOffset = captureTimezoneOffset;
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

    public String getLensMake() {
        return lensMake;
    }

    public void setLensMake(String lensMake) {
        this.lensMake = lensMake;
    }

    public String getLensModel() {
        return lensModel;
    }

    public void setLensModel(String lensModel) {
        this.lensModel = lensModel;
    }

    public Integer getIsoSpeed() {
        return isoSpeed;
    }

    public void setIsoSpeed(Integer isoSpeed) {
        this.isoSpeed = isoSpeed;
    }

    public String getAperture() {
        return aperture;
    }

    public void setAperture(String aperture) {
        this.aperture = aperture;
    }

    public String getShutterSpeed() {
        return shutterSpeed;
    }

    public void setShutterSpeed(String shutterSpeed) {
        this.shutterSpeed = shutterSpeed;
    }

    public Double getFocalLengthMm() {
        return focalLengthMm;
    }

    public void setFocalLengthMm(Double focalLengthMm) {
        this.focalLengthMm = focalLengthMm;
    }

    public Boolean getFlashFired() {
        return flashFired;
    }

    public void setFlashFired(Boolean flashFired) {
        this.flashFired = flashFired;
    }

    public String getFlashDescription() {
        return flashDescription;
    }

    public void setFlashDescription(String flashDescription) {
        this.flashDescription = flashDescription;
    }

    public String getWhiteBalance() {
        return whiteBalance;
    }

    public void setWhiteBalance(String whiteBalance) {
        this.whiteBalance = whiteBalance;
    }

    public String getColorSpace() {
        return colorSpace;
    }

    public void setColorSpace(String colorSpace) {
        this.colorSpace = colorSpace;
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

    public Double getGpsAltitude() {
        return gpsAltitude;
    }

    public void setGpsAltitude(Double gpsAltitude) {
        this.gpsAltitude = gpsAltitude;
    }

    public String getExifStatus() {
        return exifStatus;
    }

    public void setExifStatus(String exifStatus) {
        this.exifStatus = exifStatus;
    }

    public String getExifRawJson() {
        return exifRawJson;
    }

    public void setExifRawJson(String exifRawJson) {
        this.exifRawJson = exifRawJson;
    }

    public String getThumbnailPath() {
        return thumbnailPath;
    }

    public void setThumbnailPath(String thumbnailPath) {
        this.thumbnailPath = thumbnailPath;
    }

    public Integer getThumbnailWidth() {
        return thumbnailWidth;
    }

    public void setThumbnailWidth(Integer thumbnailWidth) {
        this.thumbnailWidth = thumbnailWidth;
    }

    public Integer getThumbnailHeight() {
        return thumbnailHeight;
    }

    public void setThumbnailHeight(Integer thumbnailHeight) {
        this.thumbnailHeight = thumbnailHeight;
    }

    public String getThumbnailStatus() {
        return thumbnailStatus;
    }

    public void setThumbnailStatus(String thumbnailStatus) {
        this.thumbnailStatus = thumbnailStatus;
    }

    public String getProcessedSha256() {
        return processedSha256;
    }

    public void setProcessedSha256(String processedSha256) {
        this.processedSha256 = processedSha256;
    }

    public String getProcessingError() {
        return processingError;
    }

    public void setProcessingError(String processingError) {
        this.processingError = processingError;
    }

    public Instant getExtractedAt() {
        return extractedAt;
    }

    public void setExtractedAt(Instant extractedAt) {
        this.extractedAt = extractedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
