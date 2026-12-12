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
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "image_detected_objects")
public class DetectedObject {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "media_file_id", nullable = false)
    private MediaFile mediaFile;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(nullable = false, length = 100)
    private String label;

    @Column(nullable = false, length = 64)
    private String category = "objects";

    @Column(nullable = false)
    private double confidence;

    @Column(name = "bbox_x1", nullable = false)
    private double bboxX1;

    @Column(name = "bbox_y1", nullable = false)
    private double bboxY1;

    @Column(name = "bbox_x2", nullable = false)
    private double bboxX2;

    @Column(name = "bbox_y2", nullable = false)
    private double bboxY2;

    @Column(name = "norm_x1", nullable = false)
    private double normX1;

    @Column(name = "norm_y1", nullable = false)
    private double normY1;

    @Column(name = "norm_x2", nullable = false)
    private double normX2;

    @Column(name = "norm_y2", nullable = false)
    private double normY2;

    @Column(name = "image_width")
    private Integer imageWidth;

    @Column(name = "image_height")
    private Integer imageHeight;

    @Column(name = "model_name", nullable = false, length = 80)
    private String modelName;

    @Column(name = "detected_sha256", nullable = false, length = 64)
    private String detectedSha256;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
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

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public double getConfidence() {
        return confidence;
    }

    public void setConfidence(double confidence) {
        this.confidence = confidence;
    }

    public double getBboxX1() {
        return bboxX1;
    }

    public void setBboxX1(double bboxX1) {
        this.bboxX1 = bboxX1;
    }

    public double getBboxY1() {
        return bboxY1;
    }

    public void setBboxY1(double bboxY1) {
        this.bboxY1 = bboxY1;
    }

    public double getBboxX2() {
        return bboxX2;
    }

    public void setBboxX2(double bboxX2) {
        this.bboxX2 = bboxX2;
    }

    public double getBboxY2() {
        return bboxY2;
    }

    public void setBboxY2(double bboxY2) {
        this.bboxY2 = bboxY2;
    }

    public double getNormX1() {
        return normX1;
    }

    public void setNormX1(double normX1) {
        this.normX1 = normX1;
    }

    public double getNormY1() {
        return normY1;
    }

    public void setNormY1(double normY1) {
        this.normY1 = normY1;
    }

    public double getNormX2() {
        return normX2;
    }

    public void setNormX2(double normX2) {
        this.normX2 = normX2;
    }

    public double getNormY2() {
        return normY2;
    }

    public void setNormY2(double normY2) {
        this.normY2 = normY2;
    }

    public Integer getImageWidth() {
        return imageWidth;
    }

    public void setImageWidth(Integer imageWidth) {
        this.imageWidth = imageWidth;
    }

    public Integer getImageHeight() {
        return imageHeight;
    }

    public void setImageHeight(Integer imageHeight) {
        this.imageHeight = imageHeight;
    }

    public String getModelName() {
        return modelName;
    }

    public void setModelName(String modelName) {
        this.modelName = modelName;
    }

    public String getDetectedSha256() {
        return detectedSha256;
    }

    public void setDetectedSha256(String detectedSha256) {
        this.detectedSha256 = detectedSha256;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
