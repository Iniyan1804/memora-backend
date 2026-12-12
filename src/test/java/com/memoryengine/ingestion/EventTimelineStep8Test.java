package com.memoryengine.ingestion;

import com.memoryengine.features.media.dto.MediaDtos.ImageDescriptionDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;
import com.memoryengine.features.media.dto.MediaDtos.PersonalNoteDto;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.timeline.dto.TimelineDtos.ReconstructedEventDto;
import com.memoryengine.features.timeline.model.ReconstructedEvent;
import com.memoryengine.features.timeline.model.ReconstructedEventMedia;
import com.memoryengine.features.timeline.repository.ReconstructedEventMediaRepository;
import com.memoryengine.features.timeline.repository.ReconstructedEventRepository;
import com.memoryengine.features.timeline.service.EventTimelineService;
import com.memoryengine.features.user.model.User;
import com.memoryengine.features.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EventTimelineStep8Test {

    @Mock
    private ReconstructedEventRepository eventRepository;
    @Mock
    private ReconstructedEventMediaRepository eventMediaRepository;
    @Mock
    private MediaFileRepository mediaFileRepository;
    @Mock
    private MediaQueryService mediaQueryService;
    @Mock
    private UserRepository userRepository;

    private EventTimelineService timelineService;
    private UUID userId;
    private User user;

    @BeforeEach
    void setUp() {
        timelineService = new EventTimelineService(
                eventRepository,
                eventMediaRepository,
                mediaFileRepository,
                mediaQueryService,
                userRepository
        );
        userId = UUID.randomUUID();
        user = new User();
        ReflectionTestUtils.setField(user, "id", userId);
    }

    private MediaFile file(UUID id, String name, String cat, Instant ts) {
        MediaFile f = new MediaFile();
        ReflectionTestUtils.setField(f, "id", id);
        f.setUser(user);
        f.setFileName(name);
        f.setNormalizedPath("C:\\Memories\\" + name);
        f.setExtension("jpg");
        f.setMediaCategory(cat);
        f.setMimeType("image/jpeg");
        f.setSha256Hash("a".repeat(64));
        f.setExifCapturedAt(ts);
        return f;
    }

    private MediaFileDto dto(UUID id, String name, String cat, Instant ts, String place, String caption) {
        return new MediaFileDto(
                id, name, "C:\\Memories\\" + name, "jpg", cat, "image/jpeg",
                1000L, ts, ts, "a".repeat(64), false, 800, 600, ts,
                null, null, null, null, null, null, null, null,
                "INDEXED", ts, null, null, "COMPLETED", "yolo", null, ts,
                List.of(),
                caption != null ? new ImageDescriptionDto(UUID.randomUUID(), caption, caption, "florence", "local", true, ts) : null,
                "COMPLETED", null, ts, "COMPLETED", null, ts, List.of(),
                place != null ? List.of(new PersonalNoteDto(UUID.randomUUID(), null, "Visited " + place, place, ts, ts)) : List.of(),
                List.of()
        );
    }

    @Test
    void clustersMemoriesByTimeGapIntoChronologicalEvents() {
        UUID morning1 = UUID.randomUUID();
        UUID morning2 = UUID.randomUUID();
        UUID nextWeek = UUID.randomUUID();

        Instant t1 = Instant.parse("2026-03-14T08:30:00Z");
        Instant t2 = Instant.parse("2026-03-14T10:15:00Z");
        Instant t3 = Instant.parse("2026-03-22T17:00:00Z");

        MediaFile f1 = file(morning1, "bus.jpg", "IMAGE", t1);
        MediaFile f2 = file(morning2, "expo.mp4", "VIDEO", t2);
        MediaFile f3 = file(nextWeek, "beach.jpg", "IMAGE", t3);

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(mediaFileRepository.findByUserIdOrderByCreatedAtDesc(userId)).thenReturn(List.of(f3, f2, f1));
        when(mediaQueryService.hydrateMediaFileMap(eq(userId), anyList())).thenReturn(Map.of(
                morning1, dto(morning1, "bus.jpg", "IMAGE", t1, "PSG Campus", "Bus arrival"),
                morning2, dto(morning2, "expo.mp4", "VIDEO", t2, null, "Hardware demo"),
                nextWeek, dto(nextWeek, "beach.jpg", "IMAGE", t3, "Marina Beach", "Evening sunset")
        ));

        List<ReconstructedEvent> savedEvents = new ArrayList<>();
        List<ReconstructedEventMedia> savedLinks = new ArrayList<>();
        when(eventRepository.save(any())).thenAnswer(inv -> {
            ReconstructedEvent ev = inv.getArgument(0);
            if (ev.getId() == null) {
                ReflectionTestUtils.setField(ev, "id", UUID.randomUUID());
            }
            savedEvents.add(ev);
            return ev;
        });
        when(eventMediaRepository.save(any())).thenAnswer(inv -> {
            ReconstructedEventMedia m = inv.getArgument(0);
            savedLinks.add(m);
            return m;
        });
        when(eventRepository.findByUserIdOrderByStartedAtDesc(userId))
                .thenReturn(List.of()) // initial verified check
                .thenAnswer(inv -> savedEvents.stream()
                        .sorted((a, b) -> b.getStartedAt().compareTo(a.getStartedAt()))
                        .toList());
        when(eventMediaRepository.findByEventIdInOrderBySortOrderAsc(anyList()))
                .thenAnswer(inv -> savedLinks);

        List<ReconstructedEventDto> timeline = timelineService.rebuildUserEvents(userId);
        assertEquals(2, timeline.size());
        // Newest event first (Marina Beach on March 22)
        assertTrue(timeline.get(0).title().contains("Marina Beach"));
        assertEquals(1, timeline.get(0).mediaCount());
        // Earlier event (PSG Campus on March 14 grouped bus + expo together)
        assertTrue(timeline.get(1).title().contains("PSG Campus"));
        assertEquals(2, timeline.get(1).mediaCount());
    }
}
