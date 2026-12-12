package com.memoryengine.features.share.controller;

import com.memoryengine.features.media.service.MediaQueryService.ReadableMediaContent;
import com.memoryengine.features.share.dto.ShareDtos.ShareDetailDto;
import com.memoryengine.features.share.service.MemoryShareService;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/v1/shared-links/{token}")
public class PublicShareLinkController {

    private final MemoryShareService shareService;

    public PublicShareLinkController(MemoryShareService shareService) {
        this.shareService = shareService;
    }

    @GetMapping
    public ResponseEntity<ShareDetailDto> getSharedLink(@PathVariable String token) {
        return ResponseEntity.ok(shareService.getShareDetailByToken(token));
    }

    @GetMapping("/media/{mediaId}/thumbnail")
    public ResponseEntity<byte[]> getPreviewThumbnail(
            @PathVariable String token,
            @PathVariable UUID mediaId
    ) throws IOException {
        byte[] bytes = shareService.loadPreviewBytesByToken(token, mediaId);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePublic())
                .body(bytes);
    }

    @GetMapping("/media/{mediaId}/content")
    public ResponseEntity<?> streamContent(
            @PathVariable String token,
            @PathVariable UUID mediaId,
            @RequestHeader HttpHeaders headers
    ) throws IOException {
        ReadableMediaContent content = shareService.resolveMediaByToken(token, mediaId, false);
        return ShareStreamHelper.buildMediaResponse(content, false, headers);
    }

    @GetMapping("/media/{mediaId}/download")
    public ResponseEntity<?> downloadFile(
            @PathVariable String token,
            @PathVariable UUID mediaId
    ) throws IOException {
        ReadableMediaContent content = shareService.resolveMediaByToken(token, mediaId, true);
        return ShareStreamHelper.buildMediaResponse(content, true, null);
    }

    @GetMapping("/download-zip")
    public ResponseEntity<StreamingResponseBody> downloadAllZip(@PathVariable String token) {
        String zipFileName = shareService.getShareDownloadFileNameByToken(token);
        StreamingResponseBody body = out -> shareService.writeZipByToken(token, out);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(zipFileName, StandardCharsets.UTF_8).build().toString()
                )
                .body(body);
    }
}
