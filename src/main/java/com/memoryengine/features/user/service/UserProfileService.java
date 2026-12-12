package com.memoryengine.features.user.service;

import com.memoryengine.features.auth.model.RefreshToken;
import com.memoryengine.features.auth.repository.RefreshTokenRepository;
import com.memoryengine.features.media.dto.MediaDtos.MediaInsightsDto;
import com.memoryengine.features.media.dto.MediaDtos.PersonClusterDto;
import com.memoryengine.features.media.entity.PersonCluster;
import com.memoryengine.features.media.repository.PersonalMemoryNoteRepository;
import com.memoryengine.features.media.repository.PersonClusterRepository;
import com.memoryengine.features.media.service.FaceGroupingService;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.memory.model.MemorySource;
import com.memoryengine.features.memory.repository.MemorySourceRepository;
import com.memoryengine.features.search.repository.MediaEmbeddingRepository;
import com.memoryengine.features.story.repository.MemoryAlbumRepository;
import com.memoryengine.features.timeline.repository.ReconstructedEventRepository;
import com.memoryengine.features.user.dto.UserProfileDtos.ChangePasswordRequest;
import com.memoryengine.features.user.dto.UserProfileDtos.ProfileStatsDto;
import com.memoryengine.features.user.dto.UserProfileDtos.UpdateProfileRequest;
import com.memoryengine.features.user.dto.UserProfileDtos.UserProfileDto;
import com.memoryengine.features.user.model.User;
import com.memoryengine.features.user.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class UserProfileService {

    private static final String USERNAME_REGEX = "^[a-zA-Z0-9_.-]{3,40}$";

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final MemorySourceRepository sourceRepository;
    private final MediaQueryService mediaQueryService;
    private final PersonClusterRepository personClusterRepository;
    private final MemoryAlbumRepository albumRepository;
    private final ReconstructedEventRepository eventRepository;
    private final PersonalMemoryNoteRepository noteRepository;
    private final MediaEmbeddingRepository embeddingRepository;
    private final PasswordEncoder passwordEncoder;

    public UserProfileService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            MemorySourceRepository sourceRepository,
            MediaQueryService mediaQueryService,
            PersonClusterRepository personClusterRepository,
            MemoryAlbumRepository albumRepository,
            ReconstructedEventRepository eventRepository,
            PersonalMemoryNoteRepository noteRepository,
            MediaEmbeddingRepository embeddingRepository,
            PasswordEncoder passwordEncoder
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.sourceRepository = sourceRepository;
        this.mediaQueryService = mediaQueryService;
        this.personClusterRepository = personClusterRepository;
        this.albumRepository = albumRepository;
        this.eventRepository = eventRepository;
        this.noteRepository = noteRepository;
        this.embeddingRepository = embeddingRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional(readOnly = true)
    public UserProfileDto getProfile(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        return buildProfileDto(user);
    }

    @Transactional
    public UserProfileDto updateProfile(UUID userId, UpdateProfileRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Profile payload is required");
        }

        if (request.fullName() != null) {
            String cleanName = request.fullName().trim();
            if (cleanName.isEmpty() || cleanName.length() > 120) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Full name must be 1 to 120 characters");
            }
            user.setFullName(cleanName);
        }

        if (request.username() != null) {
            String cleanUsername = request.username().trim().toLowerCase(Locale.ROOT);
            if (!cleanUsername.matches(USERNAME_REGEX)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Username must be 3-40 characters using letters, numbers, '.', '_' or '-'"
                );
            }
            String existingUsername = user.getUsername() != null ? user.getUsername().toLowerCase(Locale.ROOT) : "";
            if (!cleanUsername.equals(existingUsername) && userRepository.existsByUsernameIgnoreCase(cleanUsername)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "That username is already taken");
            }
            user.setUsername(cleanUsername);
        }

        if (request.bio() != null) {
            String cleanBio = request.bio().trim();
            if (cleanBio.length() > 500) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bio must be 500 characters or less");
            }
            user.setBio(cleanBio.isEmpty() ? null : cleanBio);
        }

        if (request.location() != null) {
            String cleanLoc = request.location().trim();
            user.setLocation(cleanLoc.isEmpty() ? null : cleanLoc.substring(0, Math.min(120, cleanLoc.length())));
        }

        if (request.preferredLanguage() != null) {
            String cleanLang = request.preferredLanguage().trim();
            if (!cleanLang.isEmpty()) {
                user.setPreferredLanguage(cleanLang.substring(0, Math.min(40, cleanLang.length())));
            }
        }

        User saved = userRepository.save(user);
        return buildProfileDto(saved);
    }

    @Transactional
    public void changePassword(UUID userId, ChangePasswordRequest request) {
        if (request == null || request.currentPassword() == null || request.newPassword() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Current and new password are required");
        }
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Current password is incorrect");
        }
        if (request.newPassword().length() < 8) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "New password must be at least 8 characters");
        }
        if (request.newPassword().equals(request.currentPassword())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "New password must differ from current password");
        }

        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        userRepository.save(user);
    }

    @Transactional
    public long revokeActiveSessions(UUID userId) {
        List<RefreshToken> active = refreshTokenRepository.findByUserIdAndRevokedFalse(userId);
        for (RefreshToken token : active) {
            token.setRevoked(true);
        }
        if (!active.isEmpty()) {
            refreshTokenRepository.saveAll(active);
        }
        return active.size();
    }

    private UserProfileDto buildProfileDto(User user) {
        UUID userId = user.getId();
        List<MemorySource> sources = sourceRepository.findByUserIdOrderByCreatedAtAsc(userId);
        long totalBytes = sources.stream().mapToLong(MemorySource::getTotalBytes).sum();

        MediaInsightsDto insights = mediaQueryService.getMediaInsights(userId);
        List<PersonCluster> clusters = personClusterRepository
                .findByUserIdAndHiddenFalseOrderByConfirmedDescFaceCountDescUpdatedAtDesc(userId);
        long namedPeopleCount = clusters.stream()
                .filter(c -> c.getDisplayName() != null && !c.getDisplayName().isBlank())
                .count();

        List<PersonClusterDto> topPeople = clusters.stream()
                .limit(6)
                .map(FaceGroupingService::toClusterDto)
                .toList();

        ProfileStatsDto stats = new ProfileStatsDto(
                sources.size(),
                insights.totalIndexedFiles(),
                totalBytes,
                insights.photoCount(),
                insights.videoCount(),
                insights.audioCount(),
                insights.documentCount(),
                insights.gpsTaggedCount(),
                clusters.size(),
                namedPeopleCount,
                albumRepository.countByUserId(userId),
                eventRepository.countByUserId(userId),
                noteRepository.countByUserId(userId),
                embeddingRepository.countByUserId(userId),
                refreshTokenRepository.countByUserIdAndRevokedFalseAndExpiresAtAfter(userId, Instant.now())
        );

        return new UserProfileDto(
                user.getId(),
                user.getFullName(),
                user.getEmail(),
                user.getUsername(),
                user.getRole(),
                user.getBio(),
                user.getLocation(),
                user.getPreferredLanguage(),
                user.getCreatedAt(),
                user.getUpdatedAt(),
                stats,
                topPeople
        );
    }
}
