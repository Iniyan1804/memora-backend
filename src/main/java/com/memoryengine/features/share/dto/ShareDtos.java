package com.memoryengine.features.share.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ShareDtos {

    private ShareDtos() {
    }

    public record CreateShareRequest(
            String resourceType,
            UUID resourceId,
            String recipientIdentifier,
            String permission,
            Boolean generateLink,
            String message
    ) {
    }

    public record RespondShareRequest(
            boolean accept
    ) {
    }

    public record UpdateShareRequest(
            String permission,
            Boolean enableLink
    ) {
    }

    public record ShareParticipantDto(
            UUID id,
            String fullName,
            String username
    ) {
    }

    public record SharedMediaItemDto(
            UUID id,
            String fileName,
            String extension,
            String mediaCategory,
            String mimeType,
            long fileSize,
            Instant capturedAt,
            String caption,
            boolean hasPreview
    ) {
    }

    public record ShareDto(
            UUID id,
            String resourceType,
            UUID resourceId,
            String resourceTitle,
            String permission,
            String status,
            String shareToken,
            String message,
            int itemCount,
            ShareParticipantDto owner,
            ShareParticipantDto recipient,
            Instant respondedAt,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record ShareDetailDto(
            ShareDto share,
            List<SharedMediaItemDto> items
    ) {
    }

    public record SharesOverviewDto(
            List<ShareDto> incomingPending,
            List<ShareDto> sharedWithMe,
            List<ShareDto> sharedByMe
    ) {
    }
}
