package com.memoryengine.features.scan.dto;

import java.time.Instant;
import java.util.UUID;

public final class ScanDtos {

    private ScanDtos() {
    }

    public record ScanJobDto(
            UUID id,
            UUID sourceId,
            String status,
            long totalDiscovered,
            long processedFiles,
            long newlyIndexed,
            long updatedFiles,
            long duplicateFiles,
            long skippedFiles,
            long errorCount,
            String currentFile,
            String errorMessage,
            Instant startedAt,
            Instant completedAt,
            Instant createdAt
    ) {
    }

    public record StartBrowserScanRequest(
            long totalDiscovered
    ) {
    }

    public record CompleteBrowserScanRequest(
            long skippedFiles,
            long errorCount
    ) {
    }
}
