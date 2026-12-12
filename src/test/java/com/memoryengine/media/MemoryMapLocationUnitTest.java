package com.memoryengine.media;

import com.memoryengine.features.media.controller.MediaFileController;
import com.memoryengine.features.media.controller.MediaFileController.UpdateFileLocationRequest;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDetailDto;
import com.memoryengine.features.media.entity.ImageMetadata;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.ImageMetadataRepository;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.repository.SourceMediaLinkRepository;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.memory.repository.MemorySourceRepository;
import com.memoryengine.features.user.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MemoryMapLocationUnitTest {

    @Mock
    private MemorySourceRepository sourceRepository;
    @Mock
    private SourceMediaLinkRepository linkRepository;
    @Mock
    private MediaFileRepository mediaFileRepository;
    @Mock
    private ImageMetadataRepository imageMetadataRepository;

    private MediaFileController controller;
    private UUID userId;
    private UUID fileId;

    @BeforeEach
    void setUp() {
        MediaQueryService queryService = new MediaQueryService(
                sourceRepository,
                linkRepository,
                mediaFileRepository,
                imageMetadataRepository,
                null,
                null,
                null,
                null,
                null,
                new ObjectMapper()
        );
        controller = new MediaFileController(queryService);
        userId = UUID.randomUUID();
        fileId = UUID.randomUUID();
    }

    @Test
    void updatesGpsCoordinatesOnMediaFileAndImageMetadata() {
        User user = new User();
        ReflectionTestUtils.setField(user, "id", userId);

        MediaFile media = new MediaFile();
        ReflectionTestUtils.setField(media, "id", fileId);
        media.setUser(user);
        media.setFileName("campus.jpg");
        media.setNormalizedPath("C:\\Memories\\campus.jpg");
        media.setExtension("jpg");
        media.setMediaCategory("IMAGE");
        media.setMimeType("image/jpeg");
        media.setSha256Hash("a".repeat(64));

        ImageMetadata meta = new ImageMetadata();
        meta.setMediaFile(media);
        meta.setUser(user);

        when(mediaFileRepository.findByIdAndUserId(fileId, userId)).thenReturn(Optional.of(media));
        when(mediaFileRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(imageMetadataRepository.findByMediaFileIdAndUserId(fileId, userId)).thenReturn(Optional.of(meta));
        when(imageMetadataRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(linkRepository.findByMediaFileIdAndUserId(fileId, userId)).thenReturn(List.of());

        ResponseEntity<MediaFileDetailDto> resp = controller.updateFileLocation(
                new UsernamePasswordAuthenticationToken(userId.toString(), null),
                fileId,
                new UpdateFileLocationRequest(11.0247, 77.0028)
        );

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertEquals(11.0247, resp.getBody().file().gpsLatitude());
        assertEquals(77.0028, resp.getBody().file().gpsLongitude());
        assertEquals(11.0247, meta.getGpsLatitude());
        verify(imageMetadataRepository).save(meta);
    }

    @Test
    void rejectsOutOfRangeCoordinates() {
        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> controller.updateFileLocation(
                        new UsernamePasswordAuthenticationToken(userId.toString(), null),
                        fileId,
                        new UpdateFileLocationRequest(120.0, 77.0)
                )
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }
}
