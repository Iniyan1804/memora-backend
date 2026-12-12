package com.memoryengine.media;

import com.memoryengine.features.ingestion.metadata.ImageThumbnailService;
import com.memoryengine.features.media.controller.MediaFileController;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.repository.SourceMediaLinkRepository;
import com.memoryengine.features.media.service.AiVisionClient;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.media.service.PlayableVideoService;
import com.memoryengine.features.user.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.support.ResourceRegion;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PlayableVideoServiceAndControllerUnitTest {

    @TempDir
    Path tempDir;

    @Mock
    private MediaFileRepository mediaFileRepository;
    @Mock
    private SourceMediaLinkRepository linkRepository;
    @Mock
    private AiVisionClient aiVisionClient;
    @Mock
    private MediaQueryService mediaQueryService;

    private ImageThumbnailService thumbnailService;
    private PlayableVideoService playableVideoService;
    private MediaFileController controller;
    private UUID userId;
    private UUID fileId;

    @BeforeEach
    void setUp() {
        thumbnailService = new ImageThumbnailService(tempDir.resolve("thumbs").toString());
        playableVideoService = new PlayableVideoService(
                mediaFileRepository,
                linkRepository,
                thumbnailService,
                aiVisionClient
        );
        controller = new MediaFileController(mediaQueryService, null, null, playableVideoService);
        userId = UUID.randomUUID();
        fileId = UUID.randomUUID();
    }

    private MediaFile buildVideoEntity(String path, String sha256) {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", userId);
        MediaFile media = new MediaFile();
        ReflectionTestUtils.setField(media, "id", fileId);
        media.setUser(user);
        media.setFileName("clip.mp4");
        media.setNormalizedPath(path);
        media.setMediaCategory("VIDEO");
        media.setMimeType("video/mp4");
        media.setSha256Hash(sha256);
        return media;
    }

    @Test
    void cacheHitSkipsTranscodeCall() throws Exception {
        String sha = "a".repeat(64);
        Path cached = thumbnailService.saveCachedVideoMp4(userId, sha, "cached-mp4".getBytes(StandardCharsets.UTF_8));
        MediaFile media = new MediaFile();
        ReflectionTestUtils.setField(media, "id", fileId);
        media.setMediaCategory("VIDEO");
        media.setSha256Hash(sha);
        when(mediaFileRepository.findByIdAndUserId(fileId, userId)).thenReturn(Optional.of(media));

        Path resolved = playableVideoService.getOrTranscodePlayableVideo(userId, fileId, null);

        assertEquals(cached, resolved);
        verifyNoInteractions(aiVisionClient);
    }

    @Test
    void localVideoMissTranscodesViaLocalPathAndCaches() throws Exception {
        Path videoPath = tempDir.resolve("clip.mp4");
        Files.writeString(videoPath, "hevc-placeholder");
        String sha = "b".repeat(64);
        MediaFile media = buildVideoEntity(videoPath.toString(), sha);
        byte[] mp4Output = "h264-aac-mp4".getBytes(StandardCharsets.UTF_8);

        when(mediaFileRepository.findByIdAndUserId(fileId, userId)).thenReturn(Optional.of(media));
        when(aiVisionClient.transcodeVideoToMp4(eq("clip.mp4"), eq("video/mp4"), eq(videoPath.toAbsolutePath().normalize().toString()), isNull()))
                .thenReturn(mp4Output);

        Path resolved = playableVideoService.getOrTranscodePlayableVideo(userId, fileId, null);

        assertArrayEquals(mp4Output, Files.readAllBytes(resolved));
        verify(aiVisionClient).transcodeVideoToMp4(any(), any(), any(), isNull());
    }

    @Test
    void browserLinkedVideoRequiresBytesAndCachesAfterPost() throws Exception {
        String sha = "c".repeat(64);
        MediaFile media = buildVideoEntity("folder://Videos/clip.mkv", sha);
        when(mediaFileRepository.findByIdAndUserId(fileId, userId)).thenReturn(Optional.of(media));
        when(linkRepository.findByMediaFileIdAndUserId(fileId, userId)).thenReturn(List.of());

        ResponseStatusException missingBytesEx = assertThrows(
                ResponseStatusException.class,
                () -> playableVideoService.getOrTranscodePlayableVideo(userId, fileId, null)
        );
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, missingBytesEx.getStatusCode());

        byte[] uploaded = "raw-mkv".getBytes(StandardCharsets.UTF_8);
        byte[] mp4Output = "browser-h264-mp4".getBytes(StandardCharsets.UTF_8);
        when(aiVisionClient.transcodeVideoToMp4(eq("clip.mp4"), eq("video/mp4"), isNull(), eq(uploaded)))
                .thenReturn(mp4Output);

        ResponseEntity<?> response = controller.transcodeAndStreamPlayableVideo(
                new UsernamePasswordAuthenticationToken(userId.toString(), null),
                fileId,
                new MockMultipartFile("file", "clip.mkv", "video/x-matroska", uploaded),
                new HttpHeaders()
        );
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("video/mp4", response.getHeaders().getContentType().toString());
        assertEquals("bytes", response.getHeaders().getFirst(HttpHeaders.ACCEPT_RANGES));

        HttpHeaders rangeHeaders = new HttpHeaders();
        rangeHeaders.add(HttpHeaders.RANGE, "bytes=0-3");
        ResponseEntity<?> rangeResponse = controller.streamPlayableVideo(
                new UsernamePasswordAuthenticationToken(userId.toString(), null),
                fileId,
                rangeHeaders
        );
        assertEquals(HttpStatus.PARTIAL_CONTENT, rangeResponse.getStatusCode());
        assertInstanceOf(ResourceRegion.class, rangeResponse.getBody());
    }

    @Test
    void videoThumbnailExtractsCachesAndServesJpeg() throws Exception {
        Path videoPath = tempDir.resolve("clip.webm");
        Files.writeString(videoPath, "webm-placeholder");
        String sha = "d".repeat(64);
        MediaFile media = buildVideoEntity(videoPath.toString(), sha);
        byte[] fakeJpeg = new byte[]{(byte) 0xff, (byte) 0xd8, 0x01, 0x02};

        when(mediaFileRepository.findByIdAndUserId(fileId, userId)).thenReturn(Optional.of(media));
        when(aiVisionClient.extractVideoThumbnailJpeg(
                eq("clip.mp4"),
                eq("video/mp4"),
                eq(videoPath.toAbsolutePath().normalize().toString()),
                isNull()
        )).thenReturn(fakeJpeg);

        ResponseEntity<byte[]> first = controller.getVideoThumbnail(
                new UsernamePasswordAuthenticationToken(userId.toString(), null),
                fileId
        );
        assertEquals(HttpStatus.OK, first.getStatusCode());
        assertArrayEquals(fakeJpeg, first.getBody());

        ResponseEntity<byte[]> cached = controller.getVideoThumbnail(
                new UsernamePasswordAuthenticationToken(userId.toString(), null),
                fileId
        );
        assertEquals(HttpStatus.OK, cached.getStatusCode());
        assertArrayEquals(fakeJpeg, cached.getBody());
        verify(aiVisionClient).extractVideoThumbnailJpeg(any(), any(), any(), isNull());
    }
}
