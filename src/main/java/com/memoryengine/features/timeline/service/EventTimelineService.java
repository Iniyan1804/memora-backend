package com.memoryengine.features.timeline.service;

import com.memoryengine.features.media.dto.MediaDtos.DetectedFaceDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;
import com.memoryengine.features.media.dto.MediaDtos.PersonalNoteDto;
import com.memoryengine.features.media.dto.MediaDtos.SharedPersonDto;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.timeline.dto.TimelineDtos.ReconstructedEventDto;
import com.memoryengine.features.timeline.model.ReconstructedEvent;
import com.memoryengine.features.timeline.model.ReconstructedEventMedia;
import com.memoryengine.features.timeline.repository.ReconstructedEventMediaRepository;
import com.memoryengine.features.timeline.repository.ReconstructedEventRepository;
import com.memoryengine.features.user.model.User;
import com.memoryengine.features.user.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class EventTimelineService {

    private static final long MAX_GAP_HOURS = 6;
    private static final double MAX_DISTANCE_KM = 25.0;
    private static final DateTimeFormatter DATE_TITLE_FMT =
            DateTimeFormatter.ofPattern("MMM d, yyyy").withLocale(Locale.ENGLISH);

    private record TimedMedia(MediaFile entity, MediaFileDto dto, Instant timestamp) {
    }

    private final ReconstructedEventRepository eventRepository;
    private final ReconstructedEventMediaRepository eventMediaRepository;
    private final MediaFileRepository mediaFileRepository;
    private final MediaQueryService mediaQueryService;
    private final UserRepository userRepository;

    public EventTimelineService(
            ReconstructedEventRepository eventRepository,
            ReconstructedEventMediaRepository eventMediaRepository,
            MediaFileRepository mediaFileRepository,
            MediaQueryService mediaQueryService,
            UserRepository userRepository
    ) {
        this.eventRepository = eventRepository;
        this.eventMediaRepository = eventMediaRepository;
        this.mediaFileRepository = mediaFileRepository;
        this.mediaQueryService = mediaQueryService;
        this.userRepository = userRepository;
    }

    @Transactional
    public List<ReconstructedEventDto> listTimelineEvents(UUID userId) {
        List<ReconstructedEvent> existing = eventRepository.findByUserIdOrderByStartedAtDesc(userId);
        if (existing.isEmpty()) {
            List<MediaFile> files = mediaFileRepository.findByUserIdOrderByCreatedAtDesc(userId);
            if (!files.isEmpty()) {
                return rebuildUserEvents(userId);
            }
            return List.of();
        }
        return hydrateEvents(userId, existing);
    }

    @Transactional
    public List<ReconstructedEventDto> rebuildUserEvents(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        eventRepository.deleteByUserIdAndUserVerifiedFalse(userId);

        List<ReconstructedEvent> verifiedEvents = eventRepository.findByUserIdOrderByStartedAtDesc(userId);
        Set<UUID> verifiedMediaIds = new HashSet<>();
        if (!verifiedEvents.isEmpty()) {
            List<UUID> verifiedIds = verifiedEvents.stream().map(ReconstructedEvent::getId).toList();
            for (ReconstructedEventMedia link : eventMediaRepository.findByEventIdInOrderBySortOrderAsc(verifiedIds)) {
                verifiedMediaIds.add(link.getMediaFile().getId());
            }
        }

        List<MediaFile> allFiles = mediaFileRepository.findByUserIdOrderByCreatedAtDesc(userId);
        List<MediaFile> unclusteredFiles = allFiles.stream()
                .filter(f -> !verifiedMediaIds.contains(f.getId()))
                .toList();

        if (!unclusteredFiles.isEmpty()) {
            Map<UUID, MediaFileDto> dtoMap = mediaQueryService.hydrateMediaFileMap(userId, unclusteredFiles);
            List<TimedMedia> sorted = unclusteredFiles.stream()
                    .map(f -> {
                        MediaFileDto dto = dtoMap.get(f.getId());
                        return new TimedMedia(f, dto, resolveTimestamp(f, dto));
                    })
                    .sorted(Comparator.comparing(TimedMedia::timestamp))
                    .toList();

            List<List<TimedMedia>> clusters = clusterChronologically(sorted);
            for (List<TimedMedia> cluster : clusters) {
                saveClusterEvent(user, cluster);
            }
        }

        return hydrateEvents(userId, eventRepository.findByUserIdOrderByStartedAtDesc(userId));
    }

    @Transactional
    public ReconstructedEventDto updateEvent(
            UUID userId,
            UUID eventId,
            String title,
            String summary,
            String placeName
    ) {
        ReconstructedEvent event = eventRepository.findByIdAndUserId(eventId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found"));

        String cleanTitle = title == null ? "" : title.trim();
        if (cleanTitle.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Event title cannot be empty");
        }
        event.setTitle(cleanTitle.length() > 255 ? cleanTitle.substring(0, 255) : cleanTitle);
        event.setSummary(summary != null && !summary.isBlank() ? summary.trim() : null);
        event.setPlaceName(placeName != null && !placeName.isBlank() ? placeName.trim() : null);
        event.setUserVerified(true);
        ReconstructedEvent saved = eventRepository.save(event);

        return hydrateEvents(userId, List.of(saved)).get(0);
    }

    private List<List<TimedMedia>> clusterChronologically(List<TimedMedia> sorted) {
        List<List<TimedMedia>> clusters = new ArrayList<>();
        List<TimedMedia> current = new ArrayList<>();

        for (TimedMedia item : sorted) {
            if (current.isEmpty()) {
                current.add(item);
                continue;
            }
            TimedMedia prev = current.get(current.size() - 1);
            long gapHours = Math.abs(Duration.between(prev.timestamp(), item.timestamp()).toHours());
            boolean farByGps = isFarApart(prev.dto(), item.dto());
            if (gapHours > MAX_GAP_HOURS || farByGps) {
                clusters.add(current);
                current = new ArrayList<>();
            }
            current.add(item);
        }
        if (!current.isEmpty()) {
            clusters.add(current);
        }
        return clusters;
    }

    private void saveClusterEvent(User user, List<TimedMedia> cluster) {
        Instant startedAt = cluster.get(0).timestamp();
        Instant endedAt = cluster.get(cluster.size() - 1).timestamp();

        String placeName = cluster.stream()
                .map(TimedMedia::dto)
                .filter(d -> d != null && d.personalNotes() != null)
                .flatMap(d -> d.personalNotes().stream())
                .map(PersonalNoteDto::placeContext)
                .filter(p -> p != null && !p.isBlank())
                .findFirst()
                .orElse(null);

        Double lat = cluster.stream()
                .map(TimedMedia::dto)
                .filter(d -> d != null && d.gpsLatitude() != null && d.gpsLongitude() != null)
                .map(MediaFileDto::gpsLatitude)
                .findFirst()
                .orElse(null);
        Double lon = cluster.stream()
                .map(TimedMedia::dto)
                .filter(d -> d != null && d.gpsLatitude() != null && d.gpsLongitude() != null)
                .map(MediaFileDto::gpsLongitude)
                .findFirst()
                .orElse(null);

        String title = buildDefaultTitle(startedAt, placeName, cluster);
        String summary = buildDefaultSummary(cluster);

        ReconstructedEvent event = new ReconstructedEvent();
        event.setUser(user);
        event.setTitle(title);
        event.setSummary(summary);
        event.setStartedAt(startedAt);
        event.setEndedAt(endedAt);
        event.setPlaceName(placeName);
        event.setGpsLatitude(lat);
        event.setGpsLongitude(lon);
        event.setUserVerified(false);
        ReconstructedEvent saved = eventRepository.save(event);

        for (int i = 0; i < cluster.size(); i++) {
            ReconstructedEventMedia link = new ReconstructedEventMedia();
            link.setEvent(saved);
            link.setMediaFile(cluster.get(i).entity());
            link.setSortOrder(i);
            eventMediaRepository.save(link);
        }
    }

    private List<ReconstructedEventDto> hydrateEvents(UUID userId, List<ReconstructedEvent> events) {
        if (events.isEmpty()) {
            return List.of();
        }
        List<UUID> eventIds = events.stream().map(ReconstructedEvent::getId).toList();
        List<ReconstructedEventMedia> links = eventMediaRepository.findByEventIdInOrderBySortOrderAsc(eventIds);

        List<MediaFile> allMedia = links.stream().map(ReconstructedEventMedia::getMediaFile).distinct().toList();
        Map<UUID, MediaFileDto> dtoMap = mediaQueryService.hydrateMediaFileMap(userId, allMedia);

        Map<UUID, List<MediaFileDto>> byEvent = new HashMap<>();
        for (ReconstructedEventMedia link : links) {
            MediaFileDto dto = dtoMap.get(link.getMediaFile().getId());
            if (dto != null) {
                byEvent.computeIfAbsent(link.getEvent().getId(), ignored -> new ArrayList<>()).add(dto);
            }
        }

        List<ReconstructedEventDto> result = new ArrayList<>();
        for (ReconstructedEvent ev : events) {
            List<MediaFileDto> items = byEvent.getOrDefault(ev.getId(), List.of());
            List<String> people = items.stream()
                    .flatMap(d -> {
                        java.util.stream.Stream<String> fromFaces = (d.detectedFaces() == null
                                ? List.<DetectedFaceDto>of() : d.detectedFaces()).stream()
                                .map(DetectedFaceDto::personDisplayName);
                        java.util.stream.Stream<String> fromShared = (d.sharedPeople() == null
                                ? List.<SharedPersonDto>of() : d.sharedPeople()).stream()
                                .map(SharedPersonDto::displayName);
                        return java.util.stream.Stream.concat(fromFaces, fromShared);
                    })
                    .filter(n -> n != null && !n.isBlank())
                    .distinct()
                    .toList();

            result.add(new ReconstructedEventDto(
                    ev.getId(),
                    ev.getTitle(),
                    ev.getSummary(),
                    ev.getStartedAt(),
                    ev.getEndedAt(),
                    ev.getPlaceName(),
                    ev.getGpsLatitude(),
                    ev.getGpsLongitude(),
                    ev.isUserVerified(),
                    items.size(),
                    people,
                    items
            ));
        }
        return result;
    }

    private static Instant resolveTimestamp(MediaFile entity, MediaFileDto dto) {
        if (dto != null && dto.exifCapturedAt() != null) {
            return dto.exifCapturedAt();
        }
        if (entity.getExifCapturedAt() != null) {
            return entity.getExifCapturedAt();
        }
        if (entity.getFileModifiedAt() != null) {
            return entity.getFileModifiedAt();
        }
        return entity.getCreatedAt() != null ? entity.getCreatedAt() : Instant.now();
    }

    private static boolean isFarApart(MediaFileDto a, MediaFileDto b) {
        if (a == null || b == null
                || a.gpsLatitude() == null || a.gpsLongitude() == null
                || b.gpsLatitude() == null || b.gpsLongitude() == null) {
            return false;
        }
        return haversineKm(a.gpsLatitude(), a.gpsLongitude(), b.gpsLatitude(), b.gpsLongitude()) > MAX_DISTANCE_KM;
    }

    private static double haversineKm(double lat1, double lon1, double lat2, double lon2) {
        final double earthRadiusKm = 6371.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double sinLat = Math.sin(dLat / 2);
        double sinLon = Math.sin(dLon / 2);
        double a = sinLat * sinLat
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * sinLon * sinLon;
        return earthRadiusKm * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private static String buildDefaultTitle(Instant startedAt, String placeName, List<TimedMedia> cluster) {
        String dateStr = DATE_TITLE_FMT.format(startedAt.atZone(ZoneId.systemDefault()));
        if (placeName != null && !placeName.isBlank()) {
            return placeName + " · " + dateStr;
        }
        Set<String> people = new LinkedHashSet<>();
        for (TimedMedia item : cluster) {
            if (item.dto() != null && item.dto().detectedFaces() != null) {
                for (DetectedFaceDto f : item.dto().detectedFaces()) {
                    if (f.personDisplayName() != null && !f.personDisplayName().isBlank()) {
                        people.add(f.personDisplayName());
                    }
                }
            }
        }
        if (!people.isEmpty()) {
            List<String> names = new ArrayList<>(people);
            String who = names.size() == 1 ? names.get(0) : names.get(0) + " & others";
            return who + " · " + dateStr;
        }
        return "Memories · " + dateStr;
    }

    private static String buildDefaultSummary(List<TimedMedia> cluster) {
        long photos = cluster.stream().filter(c -> "IMAGE".equalsIgnoreCase(c.entity().getMediaCategory())).count();
        long videos = cluster.stream().filter(c -> "VIDEO".equalsIgnoreCase(c.entity().getMediaCategory())).count();
        long audio = cluster.stream().filter(c -> "AUDIO".equalsIgnoreCase(c.entity().getMediaCategory())).count();
        long docs = cluster.stream().filter(c -> "DOCUMENT".equalsIgnoreCase(c.entity().getMediaCategory())).count();

        List<String> counts = new ArrayList<>();
        if (photos > 0) counts.add(photos + (photos == 1 ? " photo" : " photos"));
        if (videos > 0) counts.add(videos + (videos == 1 ? " video" : " videos"));
        if (audio > 0) counts.add(audio + (audio == 1 ? " audio" : " audio files"));
        if (docs > 0) counts.add(docs + (docs == 1 ? " document" : " documents"));

        String firstCaption = cluster.stream()
                .map(TimedMedia::dto)
                .filter(d -> d != null && d.imageDescription() != null && d.imageDescription().shortCaption() != null)
                .map(d -> d.imageDescription().shortCaption())
                .findFirst()
                .orElse(null);

        String base = String.join(", ", counts);
        return firstCaption != null ? base + " — " + firstCaption : base;
    }
}
