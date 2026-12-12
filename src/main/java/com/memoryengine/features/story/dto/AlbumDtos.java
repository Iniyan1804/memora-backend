package com.memoryengine.features.story.dto;

import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AlbumDtos {

    private AlbumDtos() {
    }

    public record CreateAlbumRequest(
            String title,
            String description,
            String category,
            List<UUID> mediaFileIds
    ) {
    }

    public record UpdateAlbumRequest(
            String title,
            String description,
            String category,
            UUID coverMediaFileId
    ) {
    }

    public record AlbumMediaRequest(
            List<UUID> mediaFileIds
    ) {
    }

    public record MemoryAlbumDto(
            UUID id,
            String title,
            String description,
            String category,
            UUID coverMediaFileId,
            int mediaCount,
            Instant createdAt,
            Instant updatedAt,
            List<MediaFileDto> items
    ) {
    }
}
