package com.memoryengine.features.memory.controller;

import com.memoryengine.features.memory.dto.MemorySourceDtos.BrowseResponse;
import com.memoryengine.features.memory.dto.MemorySourceDtos.ConnectAndScanRequest;
import com.memoryengine.features.memory.dto.MemorySourceDtos.DashboardSummaryResponse;
import com.memoryengine.features.memory.dto.MemorySourceDtos.InspectRequest;
import com.memoryengine.features.memory.dto.MemorySourceDtos.InspectResponse;
import com.memoryengine.features.memory.dto.MemorySourceDtos.MemorySourceDetailDto;
import com.memoryengine.features.memory.dto.MemorySourceDtos.MemorySourceDto;
import com.memoryengine.features.memory.dto.MemorySourceDtos.RegisterSourceRequest;
import com.memoryengine.features.memory.dto.MemorySourceDtos.ScanResultResponse;
import com.memoryengine.features.memory.repository.MemorySourceRepository;
import com.memoryengine.features.memory.service.MemoryFolderWatcherService;
import com.memoryengine.features.memory.service.MemorySourceService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping({"/api/v1/sources", "/api/sources"})
public class MemorySourceController {

    private final MemorySourceService sourceService;
    private final MemoryFolderWatcherService watcherService;
    private final MemorySourceRepository sourceRepository;

    public MemorySourceController(
            MemorySourceService sourceService,
            MemoryFolderWatcherService watcherService,
            MemorySourceRepository sourceRepository
    ) {
        this.sourceService = sourceService;
        this.watcherService = watcherService;
        this.sourceRepository = sourceRepository;
    }

    @GetMapping("/browse")
    public ResponseEntity<BrowseResponse> browse(@RequestParam(required = false) String path) {
        return ResponseEntity.ok(sourceService.browse(path));
    }

    @PostMapping("/inspect")
    public ResponseEntity<InspectResponse> inspect(@Valid @RequestBody InspectRequest request) {
        return ResponseEntity.ok(sourceService.inspectPath(request.path()));
    }

    @PostMapping
    public ResponseEntity<MemorySourceDto> registerSource(
            Authentication authentication,
            @Valid @RequestBody RegisterSourceRequest request
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        MemorySourceDto created = sourceService.registerSource(userId, request);
        watcherService.notifyUserSourcesUpdated(userId);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping
    public ResponseEntity<List<MemorySourceDto>> list(Authentication authentication) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(sourceService.listUserSources(userId));
    }

    @GetMapping("/{id}")
    public ResponseEntity<MemorySourceDetailDto> detail(
            Authentication authentication,
            @PathVariable UUID id
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(sourceService.getSourceDetail(userId, id));
    }

    @PatchMapping("/{id}/toggle")
    public ResponseEntity<MemorySourceDto> toggle(
            Authentication authentication,
            @PathVariable UUID id
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        MemorySourceDto updated = sourceService.toggleSourceEnabled(userId, id);
        watcherService.notifyUserSourcesUpdated(userId);
        return ResponseEntity.ok(updated);
    }

    @GetMapping("/summary")
    public ResponseEntity<DashboardSummaryResponse> summary(Authentication authentication) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(sourceService.getDashboardSummary(userId));
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(Authentication authentication) {
        UUID userId = UUID.fromString(authentication.getName());
        return watcherService.registerEmitter(userId);
    }

    @PostMapping("/scan")
    public ResponseEntity<ScanResultResponse> scan(
            Authentication authentication,
            @Valid @RequestBody ConnectAndScanRequest request
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        ScanResultResponse result = sourceService.connectAndScan(userId, request);
        sourceRepository.findByUserIdOrderByCreatedAtAsc(userId).forEach(watcherService::watchSource);
        watcherService.notifyUserSourcesUpdated(userId);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/{id}/rescan")
    public ResponseEntity<ScanResultResponse> rescan(
            Authentication authentication,
            @PathVariable UUID id
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        ScanResultResponse result = sourceService.rescanSource(userId, id);
        sourceRepository.findByIdAndUserId(id, userId).ifPresent(watcherService::watchSource);
        watcherService.notifyUserSourcesUpdated(userId);
        return ResponseEntity.ok(result);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> disconnect(
            Authentication authentication,
            @PathVariable UUID id
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        watcherService.unwatchSource(id);
        sourceService.disconnectSource(userId, id);
        watcherService.notifyUserSourcesUpdated(userId);
        return ResponseEntity.noContent().build();
    }
}
