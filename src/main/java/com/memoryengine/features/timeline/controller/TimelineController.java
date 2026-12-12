package com.memoryengine.features.timeline.controller;

import com.memoryengine.features.timeline.dto.TimelineDtos.ReconstructedEventDto;
import com.memoryengine.features.timeline.dto.TimelineDtos.UpdateEventRequest;
import com.memoryengine.features.timeline.service.EventTimelineService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping({"/api/v1", "/api"})
public class TimelineController {

    private final EventTimelineService timelineService;

    public TimelineController(EventTimelineService timelineService) {
        this.timelineService = timelineService;
    }

    @GetMapping("/timeline/events")
    public ResponseEntity<List<ReconstructedEventDto>> listTimelineEvents(Authentication authentication) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(timelineService.listTimelineEvents(userId));
    }

    @PostMapping("/timeline/rebuild")
    public ResponseEntity<List<ReconstructedEventDto>> rebuildTimelineEvents(Authentication authentication) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(timelineService.rebuildUserEvents(userId));
    }

    @PutMapping("/timeline/events/{eventId}")
    public ResponseEntity<ReconstructedEventDto> updateEvent(
            Authentication authentication,
            @PathVariable UUID eventId,
            @RequestBody UpdateEventRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(
                timelineService.updateEvent(userId, eventId, body.title(), body.summary(), body.placeName())
        );
    }
}
