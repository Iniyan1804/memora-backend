package com.memoryengine.features.scan.entity;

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
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "scan_jobs")
public class ScanJob {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "source_id", nullable = false)
    private MemorySource source;

    @Column(nullable = false, length = 24)
    private String status = "PENDING";

    @Column(name = "total_discovered", nullable = false)
    private long totalDiscovered = 0;

    @Column(name = "processed_files", nullable = false)
    private long processedFiles = 0;

    @Column(name = "newly_indexed", nullable = false)
    private long newlyIndexed = 0;

    @Column(name = "updated_files", nullable = false)
    private long updatedFiles = 0;

    @Column(name = "duplicate_files", nullable = false)
    private long duplicateFiles = 0;

    @Column(name = "skipped_files", nullable = false)
    private long skippedFiles = 0;

    @Column(name = "error_count", nullable = false)
    private long errorCount = 0;

    @Column(name = "current_file", length = 512)
    private String currentFile;

    @Column(name = "error_message")
    private String errorMessage;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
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

    public MemorySource getSource() {
        return source;
    }

    public void setSource(MemorySource source) {
        this.source = source;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public long getTotalDiscovered() {
        return totalDiscovered;
    }

    public void setTotalDiscovered(long totalDiscovered) {
        this.totalDiscovered = totalDiscovered;
    }

    public long getProcessedFiles() {
        return processedFiles;
    }

    public void setProcessedFiles(long processedFiles) {
        this.processedFiles = processedFiles;
    }

    public long getNewlyIndexed() {
        return newlyIndexed;
    }

    public void setNewlyIndexed(long newlyIndexed) {
        this.newlyIndexed = newlyIndexed;
    }

    public long getUpdatedFiles() {
        return updatedFiles;
    }

    public void setUpdatedFiles(long updatedFiles) {
        this.updatedFiles = updatedFiles;
    }

    public long getDuplicateFiles() {
        return duplicateFiles;
    }

    public void setDuplicateFiles(long duplicateFiles) {
        this.duplicateFiles = duplicateFiles;
    }

    public long getSkippedFiles() {
        return skippedFiles;
    }

    public void setSkippedFiles(long skippedFiles) {
        this.skippedFiles = skippedFiles;
    }

    public long getErrorCount() {
        return errorCount;
    }

    public void setErrorCount(long errorCount) {
        this.errorCount = errorCount;
    }

    public String getCurrentFile() {
        return currentFile;
    }

    public void setCurrentFile(String currentFile) {
        this.currentFile = currentFile;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(Instant completedAt) {
        this.completedAt = completedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
