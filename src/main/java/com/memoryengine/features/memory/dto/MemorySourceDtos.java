package com.memoryengine.features.memory.dto;

import com.memoryengine.features.scan.dto.ScanDtos.ScanJobDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class MemorySourceDtos {

    private MemorySourceDtos() {
    }

    public record DriveInfo(
            String name,
            String path,
            long totalBytes,
            long usableBytes
    ) {
    }

    public record QuickLocation(
            String name,
            String path
    ) {
    }

    public record DirectoryEntry(
            String name,
            String path,
            boolean hasSubfolders
    ) {
    }

    public record BrowseResponse(
            String currentPath,
            String parentPath,
            List<DriveInfo> drives,
            List<QuickLocation> quickLocations,
            List<DirectoryEntry> folders
    ) {
    }

    public record InspectRequest(
            @NotBlank(message = "Folder or drive path is required")
            String path
    ) {
    }

    public record SourceCounts(
            long photoCount,
            long videoCount,
            long audioCount,
            long documentCount,
            long otherCount,
            long totalFiles,
            long totalBytes
    ) {
    }

    public record InspectResponse(
            String folderName,
            String rootPath,
            boolean drive,
            boolean accessible,
            SourceCounts counts
    ) {
    }

    public record RegisterSourceRequest(
            String sourceMode,
            @NotBlank(message = "Folder name is required")
            String folderName,
            @NotBlank(message = "Folder path is required")
            String rootPath,
            boolean drive
    ) {
    }

    public record ConnectSourceItem(
            String sourceMode,
            @NotBlank(message = "Folder name is required")
            String folderName,
            @NotBlank(message = "Folder path is required")
            String rootPath,
            boolean drive,
            Long photoCount,
            Long videoCount,
            Long audioCount,
            Long documentCount,
            Long otherCount,
            Long totalBytes
    ) {
    }

    public record ConnectAndScanRequest(
            @NotEmpty(message = "Please select at least one folder or drive")
            @Valid
            List<ConnectSourceItem> sources
    ) {
    }

    public record MemorySourceDto(
            UUID id,
            String sourceMode,
            String folderName,
            String rootPath,
            boolean drive,
            boolean enabled,
            SourceCounts counts,
            long duplicateCount,
            long skippedCount,
            long errorCount,
            String scanStatus,
            Instant lastScannedAt,
            Instant createdAt,
            ScanJobDto latestScanJob
    ) {
    }

    public record MemorySourceDetailDto(
            MemorySourceDto source,
            List<ScanJobDto> recentJobs
    ) {
    }

    public record ScanResultResponse(
            List<MemorySourceDto> sources,
            SourceCounts totals,
            long newlyIndexedFiles
    ) {
    }

    public record DashboardSummaryResponse(
            boolean hasSources,
            int sourceCount,
            SourceCounts totals,
            List<MemorySourceDto> sources
    ) {
    }
}
