package com.memoryengine.media;

import com.memoryengine.features.media.dto.MediaDtos.PersonalNoteDto;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.ImageMetadataRepository;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.repository.SourceMediaLinkRepository;
import com.memoryengine.features.media.service.BatchLocationService;
import com.memoryengine.features.media.service.BatchLocationService.BatchLocationRequest;
import com.memoryengine.features.media.service.BatchLocationService.BatchLocationResult;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.media.service.PersonalNoteService;
import com.memoryengine.features.memory.repository.MemorySourceRepository;
import com.memoryengine.features.story.model.AlbumMediaLink;
import com.memoryengine.features.story.model.MemoryAlbum;
import com.memoryengine.features.story.repository.AlbumMediaLinkRepository;
import com.memoryengine.features.story.repository.MemoryAlbumRepository;
import com.memoryengine.features.user.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BatchLocationServiceUnitTest {

    @Mock
    private MemorySourceRepository sourceRepository;
    @Mock
    private SourceMediaLinkRepository linkRepository;
    @Mock
    private MediaFileRepository mediaFileRepository;
    @Mock
    private ImageMetadataRepository imageMetadataRepository;
    @Mock
    private MemoryAlbumRepository albumRepository;
    @Mock
    private AlbumMediaLinkRepository albumMediaLinkRepository;
    @Mock
    private PersonalNoteService personalNoteService;

    private BatchLocationService service;
    private UUID userId;
    private User user;

    @BeforeEach
    void setUp() {
        MediaQueryService mediaQueryService = new MediaQueryService(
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
        service = new BatchLocationService(
                mediaQueryService,
                mediaFileRepository,
                albumRepository,
                albumMediaLinkRepository,
                sourceRepository,
                personalNoteService
        );
        userId = UUID.randomUUID();
        user = new User();
        ReflectionTestUtils.setField(user, "id", userId);
    }

    @Test
    void pinsEntireAlbumAndDeduplicatedExtraFilesInOneRequest() {
        UUID albumId = UUID.randomUUID();
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();

        MediaFile f1 = buildMedia(id1, "spot_photo.jpg", "IMAGE");
        MediaFile f2 = buildMedia(id2, "spot_clip.mp4", "VIDEO");

        MemoryAlbum album = new MemoryAlbum();
        album.setId(albumId);
        album.setUser(user);
        album.setTitle("Samalapuram Trip");

        AlbumMediaLink l1 = new AlbumMediaLink();
        l1.setAlbum(album);
        l1.setMediaFile(f1);
        AlbumMediaLink l2 = new AlbumMediaLink();
        l2.setAlbum(album);
        l2.setMediaFile(f2);

        when(albumRepository.findByIdAndUserId(albumId, userId)).thenReturn(Optional.of(album));
        when(albumMediaLinkRepository.findByAlbumIdOrderBySortOrderAsc(albumId)).thenReturn(List.of(l1, l2));
        when(mediaFileRepository.save(any(MediaFile.class))).thenAnswer(inv -> inv.getArgument(0));
        when(imageMetadataRepository.findByMediaFileIdAndUserId(any(), eq(userId))).thenReturn(Optional.empty());
        when(personalNoteService.attachSharedNoteToFiles(eq(userId), any(), eq("Samalapuram, Palladam"), any(), eq("Samalapuram, Palladam")))
                .thenReturn(new PersonalNoteDto(UUID.randomUUID(), "Samalapuram, Palladam", "Pinned", "Samalapuram, Palladam", Instant.now(), Instant.now()));

        BatchLocationResult res = service.updateBatchLocation(
                userId,
                new BatchLocationRequest(List.of(id1), albumId, null, 11.0740, 77.1938, "Samalapuram, Palladam")
        );

        assertEquals(2, res.updatedCount());
        assertEquals(11.0740, f1.getGpsLatitude());
        assertEquals(77.1938, f2.getGpsLongitude());
        verify(personalNoteService).attachSharedNoteToFiles(eq(userId), eq(List.of(f1, f2)), eq("Samalapuram, Palladam"), any(), eq("Samalapuram, Palladam"));
    }

    private MediaFile buildMedia(UUID id, String name, String cat) {
        MediaFile m = new MediaFile();
        ReflectionTestUtils.setField(m, "id", id);
        m.setUser(user);
        m.setFileName(name);
        m.setNormalizedPath("D:\\Memories\\" + name);
        m.setExtension(name.substring(name.lastIndexOf('.') + 1));
        m.setMediaCategory(cat);
        m.setMimeType("IMAGE".equals(cat) ? "image/jpeg" : "video/mp4");
        m.setSha256Hash("a".repeat(64));
        return m;
    }
}
