package com.memoryengine.features.diary.model;

import com.memoryengine.features.media.entity.MediaFile;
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
@Table(name = "memory_diaries")
public class MemoryDiary {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(length = 255)
    private String subtitle;

    @Column(name = "source_type", nullable = false, length = 32)
    private String sourceType = "CUSTOM";

    @Column(name = "source_ref_id")
    private UUID sourceRefId;

    @Column(name = "narrative_intro", columnDefinition = "TEXT")
    private String narrativeIntro;

    @Column(name = "theme_style", nullable = false, length = 32)
    private String themeStyle = "WARM_JOURNAL";

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cover_media_file_id")
    private MediaFile coverMediaFile;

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

    public void touchUpdatedAt() {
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

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getSubtitle() {
        return subtitle;
    }

    public void setSubtitle(String subtitle) {
        this.subtitle = subtitle;
    }

    public String getSourceType() {
        return sourceType;
    }

    public void setSourceType(String sourceType) {
        this.sourceType = sourceType;
    }

    public UUID getSourceRefId() {
        return sourceRefId;
    }

    public void setSourceRefId(UUID sourceRefId) {
        this.sourceRefId = sourceRefId;
    }

    public String getNarrativeIntro() {
        return narrativeIntro;
    }

    public void setNarrativeIntro(String narrativeIntro) {
        this.narrativeIntro = narrativeIntro;
    }

    public String getThemeStyle() {
        return themeStyle;
    }

    public void setThemeStyle(String themeStyle) {
        this.themeStyle = themeStyle;
    }

    public MediaFile getCoverMediaFile() {
        return coverMediaFile;
    }

    public void setCoverMediaFile(MediaFile coverMediaFile) {
        this.coverMediaFile = coverMediaFile;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
