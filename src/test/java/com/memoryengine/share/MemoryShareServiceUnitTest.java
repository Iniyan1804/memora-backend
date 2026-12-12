package com.memoryengine.share;

import com.memoryengine.features.media.dto.MediaDtos.ImageDescriptionDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;
import com.memoryengine.features.media.dto.MediaDtos.PersonalNoteDto;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.media.service.PlayableVideoService;
import com.memoryengine.features.memory.repository.MemorySourceRepository;
import com.memoryengine.features.share.dto.ShareDtos.CreateShareRequest;
import com.memoryengine.features.share.dto.ShareDtos.ShareDetailDto;
import com.memoryengine.features.share.dto.ShareDtos.ShareDto;
import com.memoryengine.features.share.model.MemoryShare;
import com.memoryengine.features.share.repository.MemoryShareRepository;
import com.memoryengine.features.share.service.MemoryShareService;
import com.memoryengine.features.story.model.AlbumMediaLink;
import com.memoryengine.features.story.model.MemoryAlbum;
import com.memoryengine.features.story.repository.AlbumMediaLinkRepository;
import com.memoryengine.features.story.repository.MemoryAlbumRepository;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MemoryShareServiceUnitTest {

    @Mock
    private MemoryShareRepository shareRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private MemoryAlbumRepository albumRepository;
    @Mock
    private AlbumMediaLinkRepository albumMediaLinkRepository;
    @Mock
    private MemorySourceRepository sourceRepository;
    @Mock
    private MediaFileRepository mediaFileRepository;
    @Mock
    private MediaQueryService mediaQueryService;
    @Mock
    private PlayableVideoService playableVideoService;

    private MemoryShareService service;
    private UUID ownerId;
    private UUID recipientId;
    private User owner;
    private User recipient;

    @BeforeEach
    void setUp() {
        service = new MemoryShareService(
                shareRepository,
                userRepository,
                albumRepository,
                albumMediaLinkRepository,
                sourceRepository,
                mediaFileRepository,
                mediaQueryService,
                playableVideoService
        );
        ownerId = UUID.randomUUID();
        recipientId = UUID.randomUUID();

        owner = new User();
        ReflectionTestUtils.setField(owner, "id", ownerId);
        owner.setFullName("Iniyan M");
        owner.setUsername("iniyan");

        recipient = new User();
        ReflectionTestUtils.setField(recipient, "id", recipientId);
        recipient.setFullName("Arjun K");
        recipient.setUsername("arjun");
    }

    @Test
    void enforcesRequestAndAcceptPolicyBeforeRecipientCanViewOrDownload() {
        UUID albumId = UUID.randomUUID();
        UUID shareId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();

        MemoryAlbum album = new MemoryAlbum();
        album.setId(albumId);
        album.setUser(owner);
        album.setTitle("Mysore Trip");

        MediaFile photo = new MediaFile();
        ReflectionTestUtils.setField(photo, "id", mediaId);
        photo.setUser(owner);
        photo.setFileName("palace.jpg");
        photo.setMediaCategory("IMAGE");
        photo.setMimeType("image/jpeg");
        photo.setExtension("jpg");
        photo.setFileSize(2048L);
        photo.setNormalizedPath("C:\\Secret\\palace.jpg");

        AlbumMediaLink link = new AlbumMediaLink();
        link.setAlbum(album);
        link.setMediaFile(photo);

        when(userRepository.findById(ownerId)).thenReturn(Optional.of(owner));
        when(albumRepository.findByIdAndUserId(albumId, ownerId)).thenReturn(Optional.of(album));
        when(userRepository.findByEmailOrUsername("arjun")).thenReturn(Optional.of(recipient));
        when(shareRepository.findByOwnerIdAndRecipientIdAndResourceTypeAndResourceIdAndStatusIn(
                any(), any(), any(), any(), any())).thenReturn(Optional.empty());
        when(shareRepository.save(any(MemoryShare.class))).thenAnswer(inv -> {
            MemoryShare s = inv.getArgument(0);
            if (s.getId() == null) {
                s.setId(shareId);
            }
            return s;
        });

        ShareDto created = service.createShare(
                ownerId,
                new CreateShareRequest("ALBUM", albumId, "@arjun", "VIEW", false, "Check these photos!")
        );
        assertEquals("PENDING", created.status());

        MemoryShare persisted = new MemoryShare();
        persisted.setId(shareId);
        persisted.setOwner(owner);
        persisted.setRecipient(recipient);
        persisted.setResourceType("ALBUM");
        persisted.setResourceId(albumId);
        persisted.setPermission("VIEW");
        persisted.setStatus("PENDING");
        when(shareRepository.findById(shareId)).thenReturn(Optional.of(persisted));

        // Recipient cannot view while PENDING
        ResponseStatusException blocked = assertThrows(
                ResponseStatusException.class,
                () -> service.getShareDetailForUser(recipientId, shareId)
        );
        assertEquals(HttpStatus.FORBIDDEN, blocked.getStatusCode());

        // Recipient accepts -> now unlocked
        ShareDto accepted = service.respondToShare(recipientId, shareId, true);
        assertEquals("ACCEPTED", accepted.status());

        MediaFileDto hydrated = new MediaFileDto(
                mediaId, "palace.jpg", "C:\\Secret\\palace.jpg", "jpg", "IMAGE", "image/jpeg", 2048L,
                Instant.now(), Instant.now(), "a".repeat(64), false, 1000, 800, Instant.now(),
                12.3, 76.6, null, null, null, null, null, null, "INDEXED", Instant.now(),
                "/images/" + mediaId + "/thumbnail", null, "COMPLETED", null, null, Instant.now(), List.of(),
                new ImageDescriptionDto(UUID.randomUUID(), "Sandstone palace", "Sandstone palace", "florence", "local", true, Instant.now()),
                "COMPLETED", null, Instant.now(), "COMPLETED", null, Instant.now(), List.of(),
                List.of(new PersonalNoteDto(UUID.randomUUID(), "Private", "My private diary note", null, Instant.now(), Instant.now())),
                List.of()
        );
        when(albumMediaLinkRepository.findByAlbumIdOrderBySortOrderAsc(albumId)).thenReturn(List.of(link));
        when(mediaQueryService.hydrateMediaFileMap(ownerId, List.of(photo))).thenReturn(Map.of(mediaId, hydrated));

        ShareDetailDto detail = service.getShareDetailForUser(recipientId, shareId);
        assertEquals(1, detail.items().size());
        assertEquals("palace.jpg", detail.items().get(0).fileName());
        assertTrue(detail.items().get(0).hasPreview());

        // VIEW-only share rejects download requests
        ResponseStatusException noDownload = assertThrows(
                ResponseStatusException.class,
                () -> service.resolveMediaForUser(recipientId, shareId, mediaId, true)
        );
        assertEquals(HttpStatus.FORBIDDEN, noDownload.getStatusCode());
    }
}
