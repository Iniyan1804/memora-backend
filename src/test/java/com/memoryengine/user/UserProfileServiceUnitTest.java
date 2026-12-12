package com.memoryengine.user;

import com.memoryengine.features.auth.repository.RefreshTokenRepository;
import com.memoryengine.features.media.dto.MediaDtos.MediaInsightsDto;
import com.memoryengine.features.media.repository.PersonalMemoryNoteRepository;
import com.memoryengine.features.media.repository.PersonClusterRepository;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.memory.model.MemorySource;
import com.memoryengine.features.memory.repository.MemorySourceRepository;
import com.memoryengine.features.search.repository.MediaEmbeddingRepository;
import com.memoryengine.features.story.repository.MemoryAlbumRepository;
import com.memoryengine.features.timeline.repository.ReconstructedEventRepository;
import com.memoryengine.features.user.dto.UserProfileDtos.ChangePasswordRequest;
import com.memoryengine.features.user.dto.UserProfileDtos.UpdateProfileRequest;
import com.memoryengine.features.user.dto.UserProfileDtos.UserProfileDto;
import com.memoryengine.features.user.model.User;
import com.memoryengine.features.user.repository.UserRepository;
import com.memoryengine.features.user.service.UserProfileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserProfileServiceUnitTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private RefreshTokenRepository refreshTokenRepository;
    @Mock
    private MemorySourceRepository sourceRepository;
    @Mock
    private MediaQueryService mediaQueryService;
    @Mock
    private PersonClusterRepository personClusterRepository;
    @Mock
    private MemoryAlbumRepository albumRepository;
    @Mock
    private ReconstructedEventRepository eventRepository;
    @Mock
    private PersonalMemoryNoteRepository noteRepository;
    @Mock
    private MediaEmbeddingRepository embeddingRepository;
    @Mock
    private PasswordEncoder passwordEncoder;

    private UserProfileService service;
    private UUID userId;
    private User user;

    @BeforeEach
    void setUp() {
        service = new UserProfileService(
                userRepository,
                refreshTokenRepository,
                sourceRepository,
                mediaQueryService,
                personClusterRepository,
                albumRepository,
                eventRepository,
                noteRepository,
                embeddingRepository,
                passwordEncoder
        );
        userId = UUID.randomUUID();
        user = new User();
        ReflectionTestUtils.setField(user, "id", userId);
        ReflectionTestUtils.setField(user, "createdAt", Instant.now());
        ReflectionTestUtils.setField(user, "updatedAt", Instant.now());
        user.setFullName("Iniyan M");
        user.setEmail("iniyan@memora.local");
        user.setUsername("iniyan");
        user.setPasswordHash("encoded-old");
        user.setPreferredLanguage("en");
    }

    @Test
    void aggregatesMemoryStatsAndUpdatesProfileDetails() {
        MemorySource src = new MemorySource();
        src.setTotalBytes(2_500_000L);

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(userRepository.existsByUsernameIgnoreCase("iniyan_dev")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(sourceRepository.findByUserIdOrderByCreatedAtAsc(userId)).thenReturn(List.of(src));
        when(mediaQueryService.getMediaInsights(userId)).thenReturn(
                new MediaInsightsDto(20, 14, 4, 1, 1, 10, 6, 14, 0, List.of())
        );
        when(personClusterRepository.findByUserIdAndHiddenFalseOrderByConfirmedDescFaceCountDescUpdatedAtDesc(userId))
                .thenReturn(List.of());
        when(albumRepository.countByUserId(userId)).thenReturn(3L);
        when(eventRepository.countByUserId(userId)).thenReturn(5L);
        when(noteRepository.countByUserId(userId)).thenReturn(8L);
        when(embeddingRepository.countByUserId(userId)).thenReturn(19L);
        when(refreshTokenRepository.countByUserIdAndRevokedFalseAndExpiresAtAfter(eq(userId), any())).thenReturn(2L);

        UserProfileDto updated = service.updateProfile(
                userId,
                new UpdateProfileRequest("Iniyan Murugan", "iniyan_dev", "Preserving college & travel memories", "Coimbatore", "ta")
        );

        assertEquals("Iniyan Murugan", updated.fullName());
        assertEquals("iniyan_dev", updated.username());
        assertEquals("Coimbatore", updated.location());
        assertEquals("ta", updated.preferredLanguage());
        assertEquals(20L, updated.stats().totalIndexedFiles());
        assertEquals(2_500_000L, updated.stats().totalBytes());
        assertEquals(19L, updated.stats().embeddedCount());
    }

    @Test
    void rejectsDuplicateUsernameAndIncorrectPassword() {
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(userRepository.existsByUsernameIgnoreCase("taken_name")).thenReturn(true);

        ResponseStatusException dupEx = assertThrows(
                ResponseStatusException.class,
                () -> service.updateProfile(userId, new UpdateProfileRequest("Iniyan", "taken_name", "", "", "en"))
        );
        assertEquals(HttpStatus.CONFLICT, dupEx.getStatusCode());

        when(passwordEncoder.matches("wrongpass", "encoded-old")).thenReturn(false);
        ResponseStatusException pwdEx = assertThrows(
                ResponseStatusException.class,
                () -> service.changePassword(userId, new ChangePasswordRequest("wrongpass", "newsecure123"))
        );
        assertEquals(HttpStatus.BAD_REQUEST, pwdEx.getStatusCode());

        when(passwordEncoder.matches("oldsecure1", "encoded-old")).thenReturn(true);
        when(passwordEncoder.encode("newsecure123")).thenReturn("encoded-new");
        service.changePassword(userId, new ChangePasswordRequest("oldsecure1", "newsecure123"));
        assertEquals("encoded-new", user.getPasswordHash());
        verify(userRepository).save(user);
    }
}
