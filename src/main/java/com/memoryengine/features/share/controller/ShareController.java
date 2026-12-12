package com.memoryengine.features.share.controller;

import com.memoryengine.features.media.service.MediaQueryService.ReadableMediaContent;
import com.memoryengine.features.share.dto.ShareDtos.CreateShareRequest;
import com.memoryengine.features.share.dto.ShareDtos.RespondShareRequest;
import com.memoryengine.features.share.dto.ShareDtos.ShareDetailDto;
import com.memoryengine.features.share.dto.ShareDtos.ShareDto;
import com.memoryengine.features.share.dto.ShareDtos.SharesOverviewDto;
import com.memoryengine.features.share.dto.ShareDtos.UpdateShareRequest;
import com.memoryengine.features.share.service.MemoryShareService;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping({"/api/v1/shares", "/api/shares"})
public class ShareController {

    private final MemoryShareService shareService;

    public ShareController(MemoryShareService shareService) {
        this.shareService = shareService;
    }

    @GetMapping
    public ResponseEntity<SharesOverviewDto> listOverview(Authentication authentication) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(shareService.listSharesOverview(userId));
    }

    @PostMapping
    public ResponseEntity<ShareDto> createShare(
            Authentication authentication,
            @RequestBody CreateShareRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.status(HttpStatus.CREATED).body(shareService.createShare(userId, body));
    }

    @PostMapping("/{shareId}/respond")
    public ResponseEntity<ShareDto> respond(
            Authentication authentication,
            @PathVariable UUID shareId,
            @RequestBody RespondShareRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(shareService.respondToShare(userId, shareId, body.accept()));
    }

    @PatchMapping("/{shareId}")
    public ResponseEntity<ShareDto> updateShare(
            Authentication authentication,
            @PathVariable UUID shareId,
            @RequestBody UpdateShareRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(shareService.updateShare(userId, shareId, body));
    }

    @DeleteMapping("/{shareId}")
    public ResponseEntity<Void> revokeShare(
            Authentication authentication,
            @PathVariable UUID shareId
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        shareService.revokeShare(userId, shareId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{shareId}")
    public ResponseEntity<ShareDetailDto> getShareDetail(
            Authentication authentication,
            @PathVariable UUID shareId
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(shareService.getShareDetailForUser(userId, shareId));
    }

    @GetMapping("/{shareId}/media/{mediaId}/thumbnail")
    public ResponseEntity<byte[]> getSharedThumbnail(
            Authentication authentication,
            @PathVariable UUID shareId,
            @PathVariable UUID mediaId
    ) throws IOException {
        UUID userId = UUID.fromString(authentication.getName());
        byte[] bytes = shareService.loadPreviewBytesForUser(userId, shareId, mediaId);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePrivate())
                .body(bytes);
    }

    @GetMapping("/{shareId}/media/{mediaId}/content")
    public ResponseEntity<?> streamSharedMedia(
            Authentication authentication,
            @PathVariable UUID shareId,
            @PathVariable UUID mediaId,
            @RequestHeader HttpHeaders headers
    ) throws IOException {
        UUID userId = UUID.fromString(authentication.getName());
        ReadableMediaContent content = shareService.resolveMediaForUser(userId, shareId, mediaId, false);
        return ShareStreamHelper.buildMediaResponse(content, false, headers);
    }

    @GetMapping("/{shareId}/media/{mediaId}/download")
    public ResponseEntity<?> downloadSharedMedia(
            Authentication authentication,
            @PathVariable UUID shareId,
            @PathVariable UUID mediaId
    ) throws IOException {
        UUID userId = UUID.fromString(authentication.getName());
        ReadableMediaContent content = shareService.resolveMediaForUser(userId, shareId, mediaId, true);
        return ShareStreamHelper.buildMediaResponse(content, true, null);
    }

    @GetMapping("/{shareId}/download-zip")
    public ResponseEntity<StreamingResponseBody> downloadShareZip(
            Authentication authentication,
            @PathVariable UUID shareId
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        String zipFileName = shareService.getShareDownloadFileName(userId, shareId);
        StreamingResponseBody body = out -> shareService.writeZipForUser(userId, shareId, out);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(zipFileName, StandardCharsets.UTF_8).build().toString()
                )
                .body(body);
    }
}
