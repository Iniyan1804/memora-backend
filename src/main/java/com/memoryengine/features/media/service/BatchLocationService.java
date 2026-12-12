package com.memoryengine.features.media.service;

import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.memory.repository.MemorySourceRepository;
import com.memoryengine.features.story.model.AlbumMediaLink;
import com.memoryengine.features.story.repository.AlbumMediaLinkRepository;
import com.memoryengine.features.story.repository.MemoryAlbumRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class BatchLocationService {

    public record BatchLocationRequest(
            List<UUID> mediaFileIds,
            UUID albumId,
            UUID sourceId,
            Double gpsLatitude,
            Double gpsLongitude,
            String placeName
    ) {
    }

    public record BatchLocationResult(
            int updatedCount,
            List<UUID> updatedFileIds
    ) {
    }

    private final MediaQueryService mediaQueryService;
    private final MediaFileRepository mediaFileRepository;
    private final MemoryAlbumRepository albumRepository;
    private final AlbumMediaLinkRepository albumMediaLinkRepository;
    private final MemorySourceRepository sourceRepository;
    private final PersonalNoteService personalNoteService;

    public BatchLocationService(
            MediaQueryService mediaQueryService,
            MediaFileRepository mediaFileRepository,
            MemoryAlbumRepository albumRepository,
            AlbumMediaLinkRepository albumMediaLinkRepository,
            MemorySourceRepository sourceRepository,
            PersonalNoteService personalNoteService
    ) {
        this.mediaQueryService = mediaQueryService;
        this.mediaFileRepository = mediaFileRepository;
        this.albumRepository = albumRepository;
        this.albumMediaLinkRepository = albumMediaLinkRepository;
        this.sourceRepository = sourceRepository;
        this.personalNoteService = personalNoteService;
    }

    @Transactional
    public BatchLocationResult updateBatchLocation(UUID userId, BatchLocationRequest req) {
        if (req == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Location request body is required");
        }
        MediaQueryService.validateCoordinates(req.gpsLatitude(), req.gpsLongitude());

        Map<UUID, MediaFile> targetsById = new LinkedHashMap<>();
        if (req.albumId() != null) {
            albumRepository.findByIdAndUserId(req.albumId(), userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Album not found"));
            for (AlbumMediaLink link : albumMediaLinkRepository.findByAlbumIdOrderBySortOrderAsc(req.albumId())) {
                targetsById.put(link.getMediaFile().getId(), link.getMediaFile());
            }
        }
        if (req.sourceId() != null) {
            sourceRepository.findByIdAndUserId(req.sourceId(), userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory source folder not found"));
            for (MediaFile file : mediaFileRepository.findRegisteredFilesBySourceId(userId, req.sourceId())) {
                targetsById.put(file.getId(), file);
            }
        }
        if (req.mediaFileIds() != null) {
            for (UUID id : req.mediaFileIds()) {
                if (id == null || targetsById.containsKey(id)) continue;
                MediaFile file = mediaFileRepository.findByIdAndUserId(id, userId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Media file not found"));
                targetsById.put(file.getId(), file);
            }
        }

        if (targetsById.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Select one or more memories, an album, or a folder to pin"
            );
        }

        List<MediaFile> targetFiles = List.copyOf(targetsById.values());
        for (MediaFile file : targetFiles) {
            mediaQueryService.applyCoordinatesToFile(userId, file, req.gpsLatitude(), req.gpsLongitude());
        }

        if (req.placeName() != null && !req.placeName().trim().isEmpty() && personalNoteService != null) {
            String cleanPlace = req.placeName().trim();
            String noteText = String.format(
                    Locale.ROOT,
                    "Pinned on map at %s (%.4f, %.4f).",
                    cleanPlace,
                    req.gpsLatitude(),
                    req.gpsLongitude()
            );
            personalNoteService.attachSharedNoteToFiles(userId, targetFiles, cleanPlace, noteText, cleanPlace);
        }

        List<UUID> updatedIds = targetFiles.stream().map(MediaFile::getId).toList();
        return new BatchLocationResult(updatedIds.size(), updatedIds);
    }
}
