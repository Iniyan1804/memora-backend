package com.memoryengine.features.story.service;

import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.story.dto.AlbumDtos.CreateAlbumRequest;
import com.memoryengine.features.story.dto.AlbumDtos.MemoryAlbumDto;
import com.memoryengine.features.story.dto.AlbumDtos.UpdateAlbumRequest;
import com.memoryengine.features.story.model.AlbumMediaLink;
import com.memoryengine.features.story.model.MemoryAlbum;
import com.memoryengine.features.story.repository.AlbumMediaLinkRepository;
import com.memoryengine.features.story.repository.MemoryAlbumRepository;
import com.memoryengine.features.user.model.User;
import com.memoryengine.features.user.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class MemoryAlbumService {

    private final MemoryAlbumRepository albumRepository;
    private final AlbumMediaLinkRepository linkRepository;
    private final MediaFileRepository mediaFileRepository;
    private final MediaQueryService mediaQueryService;
    private final UserRepository userRepository;

    public MemoryAlbumService(
            MemoryAlbumRepository albumRepository,
            AlbumMediaLinkRepository linkRepository,
            MediaFileRepository mediaFileRepository,
            MediaQueryService mediaQueryService,
            UserRepository userRepository
    ) {
        this.albumRepository = albumRepository;
        this.linkRepository = linkRepository;
        this.mediaFileRepository = mediaFileRepository;
        this.mediaQueryService = mediaQueryService;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public List<MemoryAlbumDto> listAlbums(UUID userId) {
        List<MemoryAlbum> albums = albumRepository.findByUserIdOrderByUpdatedAtDesc(userId);
        return hydrateAlbums(userId, albums);
    }

    @Transactional
    public MemoryAlbumDto createAlbum(UUID userId, CreateAlbumRequest request) {
        String title = request != null && request.title() != null ? request.title().trim() : "";
        if (title.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Album title is required");
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        MemoryAlbum album = new MemoryAlbum();
        album.setUser(user);
        album.setTitle(title);
        album.setDescription(normalizeOptionalText(request != null ? request.description() : null));
        album.setCategory(normalizeOptionalText(request != null ? request.category() : null));
        MemoryAlbum saved = albumRepository.save(album);

        if (request != null && request.mediaFileIds() != null && !request.mediaFileIds().isEmpty()) {
            attachMediaFiles(userId, saved, request.mediaFileIds());
            saved = albumRepository.save(saved);
        }

        return hydrateAlbums(userId, List.of(saved)).get(0);
    }

    @Transactional
    public MemoryAlbumDto updateAlbum(UUID userId, UUID albumId, UpdateAlbumRequest request) {
        MemoryAlbum album = albumRepository.findByIdAndUserId(albumId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Album not found"));

        if (request != null && request.title() != null) {
            String title = request.title().trim();
            if (title.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Album title cannot be blank");
            }
            album.setTitle(title);
        }
        if (request != null && request.description() != null) {
            album.setDescription(normalizeOptionalText(request.description()));
        }
        if (request != null && request.category() != null) {
            album.setCategory(normalizeOptionalText(request.category()));
        }
        if (request != null && request.coverMediaFileId() != null) {
            MediaFile cover = mediaFileRepository.findByIdAndUserId(request.coverMediaFileId(), userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Cover media file not found"));
            album.setCoverMediaFile(cover);
        }

        album.touchUpdatedAt();
        MemoryAlbum saved = albumRepository.save(album);
        return hydrateAlbums(userId, List.of(saved)).get(0);
    }

    @Transactional
    public MemoryAlbumDto addMediaToAlbum(UUID userId, UUID albumId, List<UUID> mediaFileIds) {
        MemoryAlbum album = albumRepository.findByIdAndUserId(albumId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Album not found"));

        if (mediaFileIds == null || mediaFileIds.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select at least one memory to add");
        }

        attachMediaFiles(userId, album, mediaFileIds);
        album.touchUpdatedAt();
        MemoryAlbum saved = albumRepository.save(album);
        return hydrateAlbums(userId, List.of(saved)).get(0);
    }

    @Transactional
    public MemoryAlbumDto removeMediaFromAlbum(UUID userId, UUID albumId, UUID mediaFileId) {
        MemoryAlbum album = albumRepository.findByIdAndUserId(albumId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Album not found"));

        AlbumMediaLink link = linkRepository.findByAlbumIdAndMediaFileId(albumId, mediaFileId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory is not in this album"));

        linkRepository.delete(link);

        if (album.getCoverMediaFile() != null && album.getCoverMediaFile().getId().equals(mediaFileId)) {
            List<AlbumMediaLink> remaining = linkRepository.findByAlbumIdOrderBySortOrderAsc(albumId).stream()
                    .filter(item -> !item.getMediaFile().getId().equals(mediaFileId))
                    .toList();
            album.setCoverMediaFile(remaining.isEmpty() ? null : remaining.get(0).getMediaFile());
        }

        album.touchUpdatedAt();
        MemoryAlbum saved = albumRepository.save(album);
        return hydrateAlbums(userId, List.of(saved)).get(0);
    }

    @Transactional
    public void deleteAlbum(UUID userId, UUID albumId) {
        MemoryAlbum album = albumRepository.findByIdAndUserId(albumId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Album not found"));
        albumRepository.delete(album);
    }

    private void attachMediaFiles(UUID userId, MemoryAlbum album, List<UUID> requestedIds) {
        List<AlbumMediaLink> existingLinks = linkRepository.findByAlbumIdOrderBySortOrderAsc(album.getId());
        Set<UUID> existingMediaIds = new LinkedHashSet<>();
        int nextSortOrder = 0;
        for (AlbumMediaLink existing : existingLinks) {
            existingMediaIds.add(existing.getMediaFile().getId());
            nextSortOrder = Math.max(nextSortOrder, existing.getSortOrder() + 1);
        }

        for (UUID rawMediaId : requestedIds) {
            if (rawMediaId == null || !existingMediaIds.add(rawMediaId)) {
                continue;
            }
            MediaFile mediaFile = mediaFileRepository.findByIdAndUserId(rawMediaId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Media file not found"));

            AlbumMediaLink link = new AlbumMediaLink();
            link.setAlbum(album);
            link.setMediaFile(mediaFile);
            link.setSortOrder(nextSortOrder++);
            linkRepository.save(link);

            if (album.getCoverMediaFile() == null) {
                album.setCoverMediaFile(mediaFile);
            }
        }
    }

    private List<MemoryAlbumDto> hydrateAlbums(UUID userId, List<MemoryAlbum> albums) {
        if (albums.isEmpty()) {
            return List.of();
        }
        List<UUID> albumIds = albums.stream().map(MemoryAlbum::getId).toList();
        List<AlbumMediaLink> links = linkRepository.findByAlbumIdInOrderBySortOrderAsc(albumIds);

        List<MediaFile> allMedia = links.stream()
                .map(AlbumMediaLink::getMediaFile)
                .distinct()
                .toList();
        Map<UUID, MediaFileDto> dtoMap = allMedia.isEmpty()
                ? Map.of()
                : mediaQueryService.hydrateMediaFileMap(userId, allMedia);

        Map<UUID, List<MediaFileDto>> byAlbum = new HashMap<>();
        for (AlbumMediaLink link : links) {
            MediaFileDto dto = dtoMap.get(link.getMediaFile().getId());
            if (dto != null) {
                byAlbum.computeIfAbsent(link.getAlbum().getId(), ignored -> new ArrayList<>()).add(dto);
            }
        }

        List<MemoryAlbumDto> result = new ArrayList<>(albums.size());
        for (MemoryAlbum album : albums) {
            List<MediaFileDto> items = byAlbum.getOrDefault(album.getId(), List.of());
            UUID coverId = album.getCoverMediaFile() != null
                    ? album.getCoverMediaFile().getId()
                    : (items.isEmpty() ? null : items.get(0).id());
            Instant createdAt = album.getCreatedAt() != null ? album.getCreatedAt() : Instant.now();
            Instant updatedAt = album.getUpdatedAt() != null ? album.getUpdatedAt() : createdAt;
            result.add(new MemoryAlbumDto(
                    album.getId(),
                    album.getTitle(),
                    album.getDescription(),
                    album.getCategory(),
                    coverId,
                    items.size(),
                    createdAt,
                    updatedAt,
                    items
            ));
        }
        return result;
    }

    private static String normalizeOptionalText(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
