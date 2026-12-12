package com.memoryengine.features.timeline.dto;

import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class TimelineDtos {

    private TimelineDtos() {
    }

    public record UpdateEventRequest(
            String title,
            String summary,
            String placeName
    ) {
    }

    public record ReconstructedEventDto(
            UUID id,
            String title,
            String summary,
            Instant startedAt,
            Instant endedAt,
            String placeName,
            Double gpsLatitude,
            Double gpsLongitude,
            boolean userVerified,
            int mediaCount,
            List<String> peopleNames,
            List<MediaFileDto> items
    ) {
    }
}
