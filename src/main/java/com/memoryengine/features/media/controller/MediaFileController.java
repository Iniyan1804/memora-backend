package com.memoryengine.features.media.controller;

import com.memoryengine.features.media.dto.MediaDtos.ImageDescriptionBatchSummaryDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDetailDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaInsightsDto;
import com.memoryengine.features.media.dto.MediaDtos.PersonalNoteDto;
import com.memoryengine.features.media.service.BatchLocationService;
import com.memoryengine.features.media.service.BatchLocationService.BatchLocationRequest;
import com.memoryengine.features.media.service.BatchLocationService.BatchLocationResult;
import com.memoryengine.features.media.service.ImageDescriptionService;
import com.memoryengine.features.media.service.ImageDescriptionService.DescriptionOutcome;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.media.service.MediaQueryService.ReadableMediaContent;
import com.memoryengine.features.media.service.PersonalNoteService;
import com.memoryengine.features.media.service.PlayableVideoService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourceRegion;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRange;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping({"/api/v1", "/api"})
public class MediaFileController {

    public record SavePersonalNoteRequest(String title, String noteText, String placeContext) {
    }

    public record UpdateFileLocationRequest(Double gpsLatitude, Double gpsLongitude) {
    }

    private static final long STREAM_CHUNK_SIZE = 2 * 1024 * 1024L;

    private final MediaQueryService mediaQueryService;
    private final ImageDescriptionService imageDescriptionService;
    private final PersonalNoteService personalNoteService;
    private final PlayableVideoService playableVideoService;
    private final BatchLocationService batchLocationService;

    public MediaFileController(MediaQueryService mediaQueryService) {
        this(mediaQueryService, null, null, null, null);
    }

    public MediaFileController(
            MediaQueryService mediaQueryService,
            ImageDescriptionService imageDescriptionService
    ) {
        this(mediaQueryService, imageDescriptionService, null, null, null);
    }

    public MediaFileController(
            MediaQueryService mediaQueryService,
            ImageDescriptionService imageDescriptionService,
            PersonalNoteService personalNoteService
    ) {
        this(mediaQueryService, imageDescriptionService, personalNoteService, null, null);
    }

    public MediaFileController(
            MediaQueryService mediaQueryService,
            ImageDescriptionService imageDescriptionService,
            PersonalNoteService personalNoteService,
            PlayableVideoService playableVideoService
    ) {
        this(mediaQueryService, imageDescriptionService, personalNoteService, playableVideoService, null);
    }

    @Autowired
    public MediaFileController(
            MediaQueryService mediaQueryService,
            ImageDescriptionService imageDescriptionService,
            PersonalNoteService personalNoteService,
            PlayableVideoService playableVideoService,
            BatchLocationService batchLocationService
    ) {
        this.mediaQueryService = mediaQueryService;
        this.imageDescriptionService = imageDescriptionService;
        this.personalNoteService = personalNoteService;
        this.playableVideoService = playableVideoService;
        this.batchLocationService = batchLocationService;
    }

    @GetMapping("/files")
    public ResponseEntity<Page<MediaFileDto>> listRegisteredMedia(
            Authentication authentication,
            @RequestParam(defaultValue = "MEDIA") String category,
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
                mediaQueryService.listRegisteredMedia(userId, category, sourceId, filter, object, q, PageRequest.of(safePage, safeSize))
        );
    }

    @GetMapping("/files/insights")
    public ResponseEntity<MediaInsightsDto> getMediaInsights(Authentication authentication) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(mediaQueryService.getMediaInsights(userId));
    }

    @GetMapping("/sources/{sourceId}/files")
    public ResponseEntity<Page<MediaFileDto>> listSourceFiles(
            Authentication authentication,
            @PathVariable UUID sourceId,
            @RequestParam(required = false) String category,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "24") int size
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 0);
        return ResponseEntity.ok(
                mediaQueryService.listSourceFiles(userId, sourceId, category, PageRequest.of(safePage, safeSize))
        );
    }

    @GetMapping("/files/{id}")
    public ResponseEntity<MediaFileDetailDto> getFileDetail(
            Authentication authentication,
            @PathVariable UUID id
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(mediaQueryService.getFileDetail(userId, id));
    }

    @GetMapping("/files/{id}/content")
    public ResponseEntity<?> streamFileContent(
            Authentication authentication,
            @PathVariable UUID id,
            @RequestHeader HttpHeaders headers
    ) throws IOException {
        UUID userId = UUID.fromString(authentication.getName());
        ReadableMediaContent content = mediaQueryService.resolveReadableContent(userId, id);
        return streamPathWithRange(content.path(), content.fileName(), content.mimeType(), headers);
    }

    @GetMapping("/files/{id}/playable-video")
    public ResponseEntity<?> streamPlayableVideo(
            Authentication authentication,
            @PathVariable UUID id,
            @RequestHeader HttpHeaders headers
    ) throws IOException {
        if (playableVideoService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        UUID userId = UUID.fromString(authentication.getName());
        Path playablePath = playableVideoService.getOrTranscodePlayableVideo(userId, id, null);
        return streamPathWithRange(playablePath, id + ".mp4", "video/mp4", headers);
    }

    @PostMapping("/files/{id}/playable-video")
    public ResponseEntity<?> transcodeAndStreamPlayableVideo(
            Authentication authentication,
            @PathVariable UUID id,
            @RequestPart(value = "file", required = false) MultipartFile file,
            @RequestHeader HttpHeaders headers
    ) throws IOException {
        if (playableVideoService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        UUID userId = UUID.fromString(authentication.getName());
        byte[] bytes = (file != null && !file.isEmpty()) ? file.getBytes() : null;
        Path playablePath = playableVideoService.getOrTranscodePlayableVideo(userId, id, bytes);
        return streamPathWithRange(playablePath, id + ".mp4", "video/mp4", headers);
    }

    @GetMapping("/files/{id}/video-thumbnail")
    public ResponseEntity<byte[]> getVideoThumbnail(
            Authentication authentication,
            @PathVariable UUID id
    ) throws IOException {
        if (playableVideoService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        UUID userId = UUID.fromString(authentication.getName());
        Path thumbPath = playableVideoService.getOrExtractVideoThumbnail(userId, id, null);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(24, TimeUnit.HOURS).cachePrivate())
                .body(java.nio.file.Files.readAllBytes(thumbPath));
    }

    @PostMapping("/files/{id}/video-thumbnail")
    public ResponseEntity<byte[]> extractVideoThumbnailFromUpload(
            Authentication authentication,
            @PathVariable UUID id,
            @RequestPart(value = "file", required = false) MultipartFile file
    ) throws IOException {
        if (playableVideoService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        UUID userId = UUID.fromString(authentication.getName());
        byte[] bytes = (file != null && !file.isEmpty()) ? file.getBytes() : null;
        Path thumbPath = playableVideoService.getOrExtractVideoThumbnail(userId, id, bytes);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(24, TimeUnit.HOURS).cachePrivate())
                .body(java.nio.file.Files.readAllBytes(thumbPath));
    }

    private ResponseEntity<?> streamPathWithRange(
            Path path,
            String fileName,
            String fallbackMimeType,
            HttpHeaders headers
    ) throws IOException {
        Resource resource = new FileSystemResource(path);
        long contentLength = resource.contentLength();

        MediaType mediaType = MediaTypeFactory.getMediaType(fileName)
                .orElseGet(() -> {
                    try {
                        return MediaType.parseMediaType(fallbackMimeType);
                    } catch (Exception ex) {
                        return MediaType.APPLICATION_OCTET_STREAM;
                    }
                });

        List<HttpRange> ranges = headers.getRange();
        if (!ranges.isEmpty()) {
            HttpRange range = ranges.get(0);
            long start = range.getRangeStart(contentLength);
            long end = range.getRangeEnd(contentLength);
            long rangeLength = Math.min(STREAM_CHUNK_SIZE, end - start + 1);
            ResourceRegion region = new ResourceRegion(resource, start, rangeLength);
            return ResponseEntity.status(HttpStatus.PARTIAL_CONTENT)
                    .contentType(mediaType)
                    .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                    .body(region);
        }

        return ResponseEntity.ok()
                .contentType(mediaType)
                .contentLength(contentLength)
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePrivate())
                .body(resource);
    }

    @PostMapping("/files/describe")
    public ResponseEntity<ImageDescriptionBatchSummaryDto> describeRegisteredFiles(
            Authentication authentication,
            @RequestParam(defaultValue = "ALL") String category,
            @RequestParam(required = false) UUID sourceId,
            @RequestParam(defaultValue = "false") boolean force,
            @RequestParam(defaultValue = "both") String detailLevel
    ) {
        if (imageDescriptionService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(
                imageDescriptionService.describeRegisteredFiles(userId, category, sourceId, force, detailLevel)
        );
    }

    @PostMapping("/files/{id}/describe")
    public ResponseEntity<Map<String, Object>> describeSingleFile(
            Authentication authentication,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "false") boolean force,
            @RequestParam(defaultValue = "both") String detailLevel,
            @RequestPart(value = "file", required = false) MultipartFile file
    ) throws IOException {
        if (imageDescriptionService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        UUID userId = UUID.fromString(authentication.getName());
        byte[] bytes = (file != null && !file.isEmpty()) ? file.getBytes() : null;
        DescriptionOutcome outcome = imageDescriptionService.describeSingleFile(userId, id, bytes, force, detailLevel);
        MediaFileDetailDto detail = mediaQueryService.getFileDetail(userId, id);
        return ResponseEntity.ok(Map.of(
                "outcome", outcome.name(),
                "detail", detail
        ));
    }

    @PostMapping("/files/{id}/notes")
    public ResponseEntity<PersonalNoteDto> createPersonalNote(
            Authentication authentication,
            @PathVariable UUID id,
            @RequestBody SavePersonalNoteRequest body
    ) {
        if (personalNoteService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(
                personalNoteService.createNoteForMedia(userId, id, body.title(), body.noteText(), body.placeContext())
        );
    }

    @PutMapping("/files/notes/{noteId}")
    public ResponseEntity<PersonalNoteDto> updatePersonalNote(
            Authentication authentication,
            @PathVariable UUID noteId,
            @RequestBody SavePersonalNoteRequest body
    ) {
        if (personalNoteService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(
                personalNoteService.updateNote(userId, noteId, body.title(), body.noteText(), body.placeContext())
        );
    }

    @DeleteMapping("/files/{id}/notes/{noteId}")
    public ResponseEntity<Void> deletePersonalNote(
            Authentication authentication,
            @PathVariable UUID id,
            @PathVariable UUID noteId
    ) {
        if (personalNoteService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        UUID userId = UUID.fromString(authentication.getName());
        personalNoteService.deleteOrDetachNote(userId, id, noteId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/files/{id}/location")
    public ResponseEntity<MediaFileDetailDto> updateFileLocation(
            Authentication authentication,
            @PathVariable UUID id,
            @RequestBody UpdateFileLocationRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(
                mediaQueryService.updateFileLocation(userId, id, body.gpsLatitude(), body.gpsLongitude())
        );
    }

    @PutMapping("/files/batch-location")
    public ResponseEntity<BatchLocationResult> updateBatchFileLocation(
            Authentication authentication,
            @RequestBody BatchLocationRequest body
    ) {
        if (batchLocationService == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(batchLocationService.updateBatchLocation(userId, body));
    }
}
