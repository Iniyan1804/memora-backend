package com.memoryengine.story;

import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.story.dto.AlbumDtos.CreateAlbumRequest;
import com.memoryengine.features.story.dto.AlbumDtos.MemoryAlbumDto;
import com.memoryengine.features.story.model.AlbumMediaLink;
import com.memoryengine.features.story.model.MemoryAlbum;
import com.memoryengine.features.story.repository.AlbumMediaLinkRepository;
import com.memoryengine.features.story.repository.MemoryAlbumRepository;
import com.memoryengine.features.story.service.MemoryAlbumService;
import com.memoryengine.features.user.model.User;
import com.memoryengine.features.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MemoryAlbumServiceUnitTest {

    @Mock
    private MemoryAlbumRepository albumRepository;
    @Mock
    private AlbumMediaLinkRepository linkRepository;
    @Mock
    private MediaFileRepository mediaFileRepository;
    @Mock
    private MediaQueryService mediaQueryService;
    @Mock
    private UserRepository userRepository;

    private MemoryAlbumService service;
    private UUID userId;
    private User user;

    @BeforeEach
    void setUp() {
        service = new MemoryAlbumService(
                albumRepository,
                linkRepository,
                mediaFileRepository,
                mediaQueryService,
                userRepository
        );
        userId = UUID.randomUUID();
        user = new User();
        ReflectionTestUtils.setField(user, "id", userId);
    }

    @Test
    void rejectsBlankTitleWhenCreatingAlbum() {
        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.createAlbum(userId, new CreateAlbumRequest("   ", null, null, List.of()))
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void createsAlbumWithDeduplicatedMediaAndAutoCover() {
        UUID albumId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        MediaFile media = buildMedia(mediaId, "mysore_palace.jpg");

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(mediaFileRepository.findByIdAndUserId(mediaId, userId)).thenReturn(Optional.of(media));

        List<AlbumMediaLink> storedLinks = new ArrayList<>();
        when(albumRepository.save(any(MemoryAlbum.class))).thenAnswer(inv -> {
            MemoryAlbum album = inv.getArgument(0);
            if (album.getId() == null) {
                album.setId(albumId);
            }
            return album;
        });
        when(linkRepository.findByAlbumIdOrderBySortOrderAsc(albumId)).thenAnswer(inv -> List.copyOf(storedLinks));
        when(linkRepository.save(any(AlbumMediaLink.class))).thenAnswer(inv -> {
            AlbumMediaLink link = inv.getArgument(0);
            storedLinks.add(link);
            return link;
        });
        when(linkRepository.findByAlbumIdInOrderBySortOrderAsc(List.of(albumId)))
                .thenAnswer(inv -> List.copyOf(storedLinks));
        when(mediaQueryService.hydrateMediaFileMap(eq(userId), anyList()))
                .thenReturn(Map.of(mediaId, buildMediaDto(mediaId, "mysore_palace.jpg")));

        MemoryAlbumDto result = service.createAlbum(
                userId,
                new CreateAlbumRequest("Mysore Trip", "College tour memories", "Travel", List.of(mediaId, mediaId))
        );

        assertEquals("Mysore Trip", result.title());
        assertEquals("Travel", result.category());
        assertEquals(mediaId, result.coverMediaFileId());
        assertEquals(1, result.mediaCount());
        verify(linkRepository, times(1)).save(any(AlbumMediaLink.class));
    }

    @Test
    void detachesCoverMediaAndReassignsRemainingCover() {
        UUID albumId = UUID.randomUUID();
        UUID firstMediaId = UUID.randomUUID();
        UUID secondMediaId = UUID.randomUUID();

        MediaFile firstMedia = buildMedia(firstMediaId, "first.jpg");
        MediaFile secondMedia = buildMedia(secondMediaId, "second.jpg");

        MemoryAlbum album = new MemoryAlbum();
        album.setId(albumId);
        album.setUser(user);
        album.setTitle("Semester Archive");
        album.setCoverMediaFile(firstMedia);

        AlbumMediaLink firstLink = new AlbumMediaLink();
        firstLink.setAlbum(album);
        firstLink.setMediaFile(firstMedia);
        firstLink.setSortOrder(0);

        AlbumMediaLink secondLink = new AlbumMediaLink();
        secondLink.setAlbum(album);
        secondLink.setMediaFile(secondMedia);
        secondLink.setSortOrder(1);

        when(albumRepository.findByIdAndUserId(albumId, userId)).thenReturn(Optional.of(album));
        when(linkRepository.findByAlbumIdAndMediaFileId(albumId, firstMediaId)).thenReturn(Optional.of(firstLink));
        when(linkRepository.findByAlbumIdOrderBySortOrderAsc(albumId)).thenReturn(List.of(secondLink));
        when(linkRepository.findByAlbumIdInOrderBySortOrderAsc(List.of(albumId))).thenReturn(List.of(secondLink));
        when(albumRepository.save(any(MemoryAlbum.class))).thenAnswer(inv -> inv.getArgument(0));
        when(mediaQueryService.hydrateMediaFileMap(eq(userId), anyList()))
                .thenReturn(Map.of(secondMediaId, buildMediaDto(secondMediaId, "second.jpg")));

        MemoryAlbumDto updated = service.removeMediaFromAlbum(userId, albumId, firstMediaId);

        verify(linkRepository).delete(firstLink);
        assertEquals(secondMediaId, updated.coverMediaFileId());
        assertEquals(1, updated.mediaCount());
    }

    @Test
    void clearsCoverWhenLastMediaRemoved() {
        UUID albumId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        MediaFile media = buildMedia(mediaId, "only.jpg");

        MemoryAlbum album = new MemoryAlbum();
        album.setId(albumId);
        album.setUser(user);
        album.setTitle("Solo Album");
        album.setCoverMediaFile(media);

        AlbumMediaLink onlyLink = new AlbumMediaLink();
        onlyLink.setAlbum(album);
        onlyLink.setMediaFile(media);
        onlyLink.setSortOrder(0);

        when(albumRepository.findByIdAndUserId(albumId, userId)).thenReturn(Optional.of(album));
        when(linkRepository.findByAlbumIdAndMediaFileId(albumId, mediaId)).thenReturn(Optional.of(onlyLink));
        when(linkRepository.findByAlbumIdOrderBySortOrderAsc(albumId)).thenReturn(List.of(onlyLink));
        when(linkRepository.findByAlbumIdInOrderBySortOrderAsc(List.of(albumId))).thenReturn(List.of());
        when(albumRepository.save(any(MemoryAlbum.class))).thenAnswer(inv -> inv.getArgument(0));

        MemoryAlbumDto updated = service.removeMediaFromAlbum(userId, albumId, mediaId);

        assertNull(updated.coverMediaFileId());
        assertEquals(0, updated.mediaCount());
    }

    private MediaFile buildMedia(UUID id, String fileName) {
        MediaFile media = new MediaFile();
        ReflectionTestUtils.setField(media, "id", id);
        media.setUser(user);
        media.setFileName(fileName);
        media.setNormalizedPath("C:\\Memories\\" + fileName);
        media.setExtension("jpg");
        media.setMediaCategory("IMAGE");
        media.setMimeType("image/jpeg");
        media.setSha256Hash("b".repeat(64));
        return media;
    }

    private MediaFileDto buildMediaDto(UUID id, String fileName) {
        return new MediaFileDto(
                id,
                fileName,
                "C:\\Memories\\" + fileName,
                "jpg",
                "IMAGE",
                "image/jpeg",
                1024L,
                Instant.now(),
                Instant.now(),
                "b".repeat(64),
                false,
                1000,
                800,
                Instant.now(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                "INDEXED",
                Instant.now(),
                null,
                null,
                "COMPLETED",
                null,
                null,
                Instant.now(),
                List.of(),
                null,
                "COMPLETED",
                null,
                Instant.now(),
                "NONE",
                null,
                null,
                List.of(),
                List.of(),
                List.of()
        );
    }
}
