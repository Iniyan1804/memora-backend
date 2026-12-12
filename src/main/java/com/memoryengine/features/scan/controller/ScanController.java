package com.memoryengine.features.scan.controller;

import com.memoryengine.features.media.dto.MediaDtos.BrowserFileCheckItem;
import com.memoryengine.features.media.dto.MediaDtos.BrowserFileMetadataItem;
import com.memoryengine.features.media.dto.MediaDtos.BrowserIncrementalCheckResponse;
import com.memoryengine.features.media.service.MediaIngestionService.BrowserUploadPayload;
import com.memoryengine.features.scan.dto.ScanDtos.CompleteBrowserScanRequest;
import com.memoryengine.features.scan.dto.ScanDtos.ScanJobDto;
import com.memoryengine.features.scan.dto.ScanDtos.StartBrowserScanRequest;
import com.memoryengine.features.scan.service.ScanJobService;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping({"/api/v1", "/api"})
public class ScanController {

    private final ScanJobService scanJobService;
    private final ObjectMapper objectMapper;

    public ScanController(ScanJobService scanJobService, ObjectMapper objectMapper) {
        this.scanJobService = scanJobService;
        this.objectMapper = objectMapper;
    }

    @PostMapping("/sources/{sourceId}/scan")
    public ResponseEntity<ScanJobDto> startDesktopScan(
            Authentication authentication,
            @PathVariable UUID sourceId
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.accepted().body(scanJobService.startDesktopScan(userId, sourceId));
    }

    @PostMapping("/sources/{sourceId}/scan/start-browser")
    public ResponseEntity<ScanJobDto> startBrowserScan(
            Authentication authentication,
            @PathVariable UUID sourceId,
            @RequestBody StartBrowserScanRequest request
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(scanJobService.startBrowserScan(userId, sourceId, request.totalDiscovered()));
    }

    @PostMapping("/sources/{sourceId}/scan/{jobId}/check-incremental")
    public ResponseEntity<BrowserIncrementalCheckResponse> checkIncremental(
            Authentication authentication,
            @PathVariable UUID sourceId,
            @PathVariable UUID jobId,
            @RequestBody List<BrowserFileCheckItem> items
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(scanJobService.checkBrowserIncremental(userId, sourceId, jobId, items));
    }

    @PostMapping(value = "/sources/{sourceId}/scan/{jobId}/ingest-batch", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ScanJobDto> ingestBrowserBatch(
            Authentication authentication,
            @PathVariable UUID sourceId,
            @PathVariable UUID jobId,
            @RequestPart("metadata") String metadataJson,
            @RequestPart(value = "files", required = false) List<MultipartFile> files
    ) throws IOException {
        UUID userId = UUID.fromString(authentication.getName());
        List<BrowserFileMetadataItem> items = objectMapper.readValue(metadataJson, new TypeReference<>() {});
        List<BrowserUploadPayload> payloads = new ArrayList<>(items.size());

        for (int i = 0; i < items.size(); i++) {
            byte[] bytes = (files != null && i < files.size() && files.get(i) != null)
                    ? files.get(i).getBytes()
                    : new byte[0];
            payloads.add(new BrowserUploadPayload(items.get(i), bytes));
        }

        return ResponseEntity.ok(scanJobService.ingestBrowserBatch(userId, sourceId, jobId, payloads));
    }

    @PostMapping("/sources/{sourceId}/scan/{jobId}/complete-browser")
    public ResponseEntity<ScanJobDto> completeBrowserScan(
            Authentication authentication,
            @PathVariable UUID sourceId,
            @PathVariable UUID jobId,
            @RequestBody(required = false) CompleteBrowserScanRequest request,
            @RequestParam(required = false) List<String> activePaths
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        long skipped = request != null ? request.skippedFiles() : 0;
        long errors = request != null ? request.errorCount() : 0;
        return ResponseEntity.ok(scanJobService.completeBrowserScan(userId, sourceId, jobId, skipped, errors, activePaths));
    }

    @GetMapping("/scans/{jobId}")
    public ResponseEntity<ScanJobDto> getJob(
            Authentication authentication,
            @PathVariable UUID jobId
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(scanJobService.getJob(userId, jobId));
    }

    @PostMapping("/scans/{jobId}/cancel")
    public ResponseEntity<ScanJobDto> cancelJob(
            Authentication authentication,
            @PathVariable UUID jobId
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(scanJobService.cancelJob(userId, jobId));
    }
}
