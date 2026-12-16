package com.memoryengine.features.media.controller;

import com.memoryengine.features.media.dto.MediaDtos.DetectedFaceDto;
import com.memoryengine.features.media.dto.MediaDtos.FaceDetectionBatchSummaryDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDetailDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;
import com.memoryengine.features.media.dto.MediaDtos.MergeSuggestionDto;
import com.memoryengine.features.media.dto.MediaDtos.PersonClusterDto;
import com.memoryengine.features.media.dto.MediaDtos.ReclusterSummaryDto;
import com.memoryengine.features.media.service.FaceGroupingService;
import com.memoryengine.features.media.service.FaceGroupingService.SingleFaceDetectionResult;
import com.memoryengine.features.media.service.MediaQueryService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.CacheControl;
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
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping({"/api/v1/people", "/api/people"})
public class PeopleController {

    public record UpdatePersonRequest(String displayName, String category, Boolean hidden) {
    }

    public record MergePeopleRequest(UUID sourceClusterId, UUID targetClusterId) {
    }

    public record MergeBatchRequest(List<UUID> sourceClusterIds, UUID targetClusterId) {
    }

    public record ReassignFaceRequest(UUID targetClusterId) {
    }

    private final FaceGroupingService faceGroupingService;
    private final MediaQueryService mediaQueryService;

    public PeopleController(FaceGroupingService faceGroupingService, MediaQueryService mediaQueryService) {
        this.faceGroupingService = faceGroupingService;
        this.mediaQueryService = mediaQueryService;
    }

    @GetMapping
    public ResponseEntity<List<PersonClusterDto>> listPeople(
            Authentication authentication,
            @RequestParam(defaultValue = "false") boolean includeHidden
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(faceGroupingService.listPeopleClusters(userId, includeHidden));
    }

    @GetMapping("/media")
    public ResponseEntity<Page<MediaFileDto>> listMediaByPeople(
            Authentication authentication,
            @RequestParam List<UUID> clusterIds,
            @RequestParam(defaultValue = "true") boolean matchAll,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "24") int size
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 0);
        return ResponseEntity.ok(
                mediaQueryService.listMediaByPeopleClusters(userId, clusterIds, matchAll, PageRequest.of(safePage, safeSize))
        );
    }

    @PostMapping("/detect")
    public ResponseEntity<FaceDetectionBatchSummaryDto> detectFacesBatch(
            Authentication authentication,
            @RequestParam(required = false) UUID sourceId,
            @RequestParam(defaultValue = "false") boolean force
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(faceGroupingService.detectFacesForRegisteredMedia(userId, sourceId, force));
    }

    @PostMapping("/media/{mediaId}/detect")
    public ResponseEntity<Map<String, Object>> detectFacesSingleMedia(
            Authentication authentication,
            @PathVariable UUID mediaId,
            @RequestParam(defaultValue = "false") boolean force,
            @RequestPart(value = "file", required = false) MultipartFile file
    ) throws IOException {
        UUID userId = UUID.fromString(authentication.getName());
        byte[] bytes = (file != null && !file.isEmpty()) ? file.getBytes() : null;
        SingleFaceDetectionResult res = faceGroupingService.detectFacesSingleFile(userId, mediaId, bytes, force);
        MediaFileDetailDto detail = mediaQueryService.getFileDetail(userId, mediaId);
        return ResponseEntity.ok(Map.of(
                "outcome", res.outcome().name(),
                "detectedCount", res.detectedCount(),
                "detail", detail
        ));
    }

    @PatchMapping("/{clusterId}")
    public ResponseEntity<PersonClusterDto> updatePerson(
            Authentication authentication,
            @PathVariable UUID clusterId,
            @RequestBody UpdatePersonRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(
                faceGroupingService.updatePersonCluster(
                        userId, clusterId, body.displayName(), body.category(), body.hidden()
                )
        );
    }

    @GetMapping("/{clusterId}/faces")
    public ResponseEntity<List<DetectedFaceDto>> listFacesForPerson(
            Authentication authentication,
            @PathVariable UUID clusterId
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(faceGroupingService.listFacesForPerson(userId, clusterId));
    }

    @PostMapping("/{clusterId}/media/{mediaFileId}")
    public ResponseEntity<PersonClusterDto> linkPersonToMedia(
            Authentication authentication,
            @PathVariable UUID clusterId,
            @PathVariable UUID mediaFileId
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(faceGroupingService.linkPersonToMedia(userId, clusterId, mediaFileId));
    }

    @DeleteMapping("/{clusterId}/media/{mediaFileId}")
    public ResponseEntity<PersonClusterDto> unlinkPersonFromMedia(
            Authentication authentication,
            @PathVariable UUID clusterId,
            @PathVariable UUID mediaFileId
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(faceGroupingService.unlinkPersonFromMedia(userId, clusterId, mediaFileId));
    }

    @PostMapping("/recluster")
    public ResponseEntity<ReclusterSummaryDto> reclusterPeople(Authentication authentication) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(faceGroupingService.reclusterUnverifiedClusters(userId));
    }

    @GetMapping("/merge-suggestions")
    public ResponseEntity<List<MergeSuggestionDto>> listMergeSuggestions(Authentication authentication) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(faceGroupingService.findMergeSuggestions(userId));
    }

    @PostMapping("/merge")
    public ResponseEntity<PersonClusterDto> mergePeople(
            Authentication authentication,
            @RequestBody MergePeopleRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(
                faceGroupingService.mergePersonClusters(userId, body.sourceClusterId(), body.targetClusterId())
        );
    }

    @PostMapping("/merge-batch")
    public ResponseEntity<PersonClusterDto> mergePeopleBatch(
            Authentication authentication,
            @RequestBody MergeBatchRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(
                faceGroupingService.mergeBatchClusters(userId, body.sourceClusterIds(), body.targetClusterId())
        );
    }

    @PostMapping("/faces/{faceId}/reassign")
    public ResponseEntity<DetectedFaceDto> reassignFace(
            Authentication authentication,
            @PathVariable UUID faceId,
            @RequestBody(required = false) ReassignFaceRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        UUID target = body != null ? body.targetClusterId() : null;
        return ResponseEntity.ok(faceGroupingService.reassignFace(userId, faceId, target));
    }

    @GetMapping("/faces/{faceId}/thumbnail")
    public ResponseEntity<byte[]> getFaceThumbnail(
            Authentication authentication,
            @PathVariable UUID faceId
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        byte[] bytes = faceGroupingService.loadFaceThumbnailBytes(userId, faceId);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePrivate())
                .body(bytes);
    }
}
