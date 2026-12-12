package com.memoryengine.features.share.controller;

import com.memoryengine.features.media.service.MediaQueryService.ReadableMediaContent;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourceRegion;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRange;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

final class ShareStreamHelper {

    private static final long STREAM_CHUNK_SIZE = 2 * 1024 * 1024L;

    private ShareStreamHelper() {
    }

    static ResponseEntity<?> buildMediaResponse(
            ReadableMediaContent content,
            boolean asAttachment,
            HttpHeaders requestHeaders
    ) throws IOException {
        Resource resource = new FileSystemResource(content.path());
        long contentLength = resource.contentLength();
        MediaType mediaType = MediaTypeFactory.getMediaType(content.fileName())
                .orElseGet(() -> {
                    try {
                        return MediaType.parseMediaType(content.mimeType());
                    } catch (Exception ex) {
                        return MediaType.APPLICATION_OCTET_STREAM;
                    }
                });

        if (!asAttachment && requestHeaders != null && !requestHeaders.getRange().isEmpty()) {
            List<HttpRange> ranges = requestHeaders.getRange();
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

        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .contentType(mediaType)
                .contentLength(contentLength)
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePrivate());

        if (asAttachment) {
            builder.header(
                    HttpHeaders.CONTENT_DISPOSITION,
                    ContentDisposition.attachment().filename(content.fileName(), StandardCharsets.UTF_8).build().toString()
            );
        }

        return builder.body(resource);
    }
}
