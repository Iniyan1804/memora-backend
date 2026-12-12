package com.memoryengine.features.media.controller;

import com.memoryengine.features.media.dto.MediaDtos.ImageDescriptionBatchSummaryDto;
import com.memoryengine.features.media.dto.MediaDtos.ImageProcessSummaryDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDetailDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;
import com.memoryengine.features.media.dto.MediaDtos.ObjectDetectionBatchSummaryDto;
import com.memoryengine.features.media.dto.MediaDtos.ObjectLabelSummaryDto;
import com.memoryengine.features.media.service.ImageDescriptionService;
import com.memoryengine.features.media.service.ImageDescriptionService.DescriptionOutcome;
import com.memoryengine.features.media.service.ImageProcessingService;
import com.memoryengine.features.media.service.ImageProcessingService.ProcessOutcome;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.media.service.ObjectDetectionService;
import com.memoryengine.features.media.service.ObjectDetectionService.SingleDetectionResult;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping({"/api/v1/images", "/api/images"})
public class ImageController {

    private final MediaQueryService mediaQueryService;
    private final ImageProcessingService imageProcessingService;
    private final ObjectDetectionService objectDetectionService;
    private final ImageDescriptionService imageDescriptionService;

    public ImageController(
            MediaQueryService mediaQueryService,
            ImageProcessingService imageProcessingService,
            ObjectDetectionService objectDetectionService,
            ImageDescriptionService imageDescriptionService
    ) {
        this.mediaQueryService = mediaQueryService;
        this.imageProcessingService = imageProcessingService;
        this.objectDetectionService = objectDetectionService;
        this.imageDescriptionService = imageDescriptionService;
    }

    @GetMapping
    public ResponseEntity<Page<MediaFileDto>> listRegisteredImages(
            Authentication authentication,
            @RequestParam(required = false) UUID sourceId,
            @RequestParam(defaultValue = "ALL") String filter,
            @RequestParam(required = false) String object,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "24") int size
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 0);
        return ResponseEntity.ok(
                mediaQueryService.listRegisteredImages(userId, sourceId, filter, object, q, PageRequest.of(safePage, safeSize))
        );
    }

    @GetMapping("/objects")
    public ResponseEntity<List<ObjectLabelSummaryDto>> listDetectedObjectLabels(Authentication authentication) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(objectDetectionService.listDetectedObjectLabels(userId));
    }

    @GetMapping("/{id}")
    public ResponseEntity<MediaFileDetailDto> getImageDetail(
            Authentication authentication,
            @PathVariable UUID id
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(mediaQueryService.getImageDetail(userId, id));
    }

    @GetMapping("/{id}/thumbnail")
    public ResponseEntity<byte[]> getThumbnail(
            Authentication authentication,
            @PathVariable UUID id
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        byte[] bytes = mediaQueryService.loadThumbnailBytes(userId, id);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePrivate())
                .body(bytes);
    }

    @PostMapping("/process")
    public ResponseEntity<ImageProcessSummaryDto> processAllRegisteredImages(
            Authentication authentication,
            @RequestParam(required = false) UUID sourceId,
            @RequestParam(defaultValue = "false") boolean force
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(imageProcessingService.processRegisteredImages(userId, sourceId, force));
    }

    @PostMapping("/{id}/process")
    public ResponseEntity<Map<String, Object>> processSingleImage(
            Authentication authentication,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "false") boolean force,
            @RequestPart(value = "file", required = false) MultipartFile file
    ) throws IOException {
        UUID userId = UUID.fromString(authentication.getName());
        byte[] bytes = (file != null && !file.isEmpty()) ? file.getBytes() : null;
        ProcessOutcome outcome = imageProcessingService.processSingleRegisteredImage(userId, id, bytes, force);
        MediaFileDetailDto detail = mediaQueryService.getImageDetail(userId, id);
        return ResponseEntity.ok(Map.of(
                "outcome", outcome.name(),
                "detail", detail
        ));
    }

    @PostMapping("/detect-objects")
    public ResponseEntity<ObjectDetectionBatchSummaryDto> detectObjectsBatch(
            Authentication authentication,
            @RequestParam(required = false) UUID sourceId,
            @RequestParam(defaultValue = "false") boolean force
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(objectDetectionService.detectObjectsForRegisteredImages(userId, sourceId, force));
    }

    @PostMapping("/{id}/detect-objects")
    public ResponseEntity<Map<String, Object>> detectObjectsSingle(
            Authentication authentication,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "false") boolean force,
            @RequestPart(value = "file", required = false) MultipartFile file
    ) throws IOException {
        UUID userId = UUID.fromString(authentication.getName());
        byte[] bytes = (file != null && !file.isEmpty()) ? file.getBytes() : null;
        SingleDetectionResult result = objectDetectionService.detectSingleImage(userId, id, bytes, force);
        MediaFileDetailDto detail = mediaQueryService.getImageDetail(userId, id);
        return ResponseEntity.ok(Map.of(
                "outcome", result.outcome().name(),
                "detectedCount", result.detectedCount(),
                "detail", detail
        ));
    }

    @PostMapping("/describe")
    public ResponseEntity<ImageDescriptionBatchSummaryDto> describeImagesBatch(
            Authentication authentication,
            @RequestParam(required = false) UUID sourceId,
            @RequestParam(defaultValue = "false") boolean force,
            @RequestParam(defaultValue = "both") String detailLevel
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(imageDescriptionService.describeRegisteredImages(userId, sourceId, force, detailLevel));
    }

    @PostMapping("/{id}/describe")
    public ResponseEntity<Map<String, Object>> describeImageSingle(
            Authentication authentication,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "false") boolean force,
            @RequestParam(defaultValue = "both") String detailLevel,
            @RequestPart(value = "file", required = false) MultipartFile file
    ) throws IOException {
        UUID userId = UUID.fromString(authentication.getName());
        byte[] bytes = (file != null && !file.isEmpty()) ? file.getBytes() : null;
        DescriptionOutcome outcome = imageDescriptionService.describeSingleImage(userId, id, bytes, force, detailLevel);
        MediaFileDetailDto detail = mediaQueryService.getImageDetail(userId, id);
        return ResponseEntity.ok(Map.of(
                "outcome", outcome.name(),
                "detail", detail
        ));
    }
}
