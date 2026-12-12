package com.memoryengine.features.user.dto;

import com.memoryengine.features.media.dto.MediaDtos.PersonClusterDto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class UserProfileDtos {

    private UserProfileDtos() {
    }

    public record ProfileStatsDto(
            long sourceCount,
            long totalIndexedFiles,
            long totalBytes,
            long photoCount,
            long videoCount,
            long audioCount,
            long documentCount,
            long gpsTaggedCount,
            long peopleCount,
            long namedPeopleCount,
            long albumCount,
            long eventCount,
            long noteCount,
            long embeddedCount,
            long activeSessionCount
    ) {
    }

    public record UserProfileDto(
            UUID id,
            String fullName,
            String email,
            String username,
            String role,
            String bio,
            String location,
            String preferredLanguage,
            Instant createdAt,
            Instant updatedAt,
            ProfileStatsDto stats,
            List<PersonClusterDto> topPeople
    ) {
    }

    public record UpdateProfileRequest(
            String fullName,
            String username,
            String bio,
            String location,
            String preferredLanguage
    ) {
    }

    public record ChangePasswordRequest(
            String currentPassword,
            String newPassword
    ) {
    }
}
