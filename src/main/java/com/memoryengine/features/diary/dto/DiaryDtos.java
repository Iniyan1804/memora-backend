package com.memoryengine.features.diary.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class DiaryDtos {

    private DiaryDtos() {
    }

    public record CompileDiaryRequest(
            String title,
            String subtitle,
            String sourceType,
            UUID sourceRefId,
            String narrativeIntro,
            String themeStyle,
            List<UUID> mediaFileIds
    ) {
    }

    public record UpdateDiaryRequest(
            String title,
            String subtitle,
            String narrativeIntro,
            String themeStyle,
            UUID coverMediaFileId
    ) {
    }

    public record AddDiaryEntriesRequest(
            List<UUID> mediaFileIds,
            String entryTitle,
            String captionText,
            String storyNote,
            String memoryDateLabel,
            String locationLabel
    ) {
    }

    public record UpdateDiaryEntryRequest(
            String entryTitle,
            String captionText,
            String storyNote,
            String memoryDateLabel,
            String locationLabel,
            Integer sortOrder
    ) {
    }

    public record MemoryDiaryEntryDto(
            UUID id,
            UUID mediaFileId,
            String fileName,
            String mediaCategory,
            String thumbnailUrl,
            String entryTitle,
            String captionText,
            String storyNote,
            String memoryDateLabel,
            String locationLabel,
            int sortOrder
    ) {
    }

    public record MemoryDiaryDto(
            UUID id,
            String title,
            String subtitle,
            String sourceType,
            UUID sourceRefId,
            String narrativeIntro,
            String themeStyle,
            UUID coverMediaFileId,
            int entryCount,
            Instant createdAt,
            Instant updatedAt,
            List<MemoryDiaryEntryDto> entries
    ) {
    }
}
