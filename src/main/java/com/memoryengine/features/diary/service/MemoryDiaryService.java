package com.memoryengine.features.diary.service;

import com.memoryengine.features.diary.dto.DiaryDtos.AddDiaryEntriesRequest;
import com.memoryengine.features.diary.dto.DiaryDtos.CompileDiaryRequest;
import com.memoryengine.features.diary.dto.DiaryDtos.MemoryDiaryDto;
import com.memoryengine.features.diary.dto.DiaryDtos.MemoryDiaryEntryDto;
import com.memoryengine.features.diary.dto.DiaryDtos.UpdateDiaryEntryRequest;
import com.memoryengine.features.diary.dto.DiaryDtos.UpdateDiaryRequest;
import com.memoryengine.features.diary.model.MemoryDiary;
import com.memoryengine.features.diary.model.MemoryDiaryEntry;
import com.memoryengine.features.diary.repository.MemoryDiaryEntryRepository;
import com.memoryengine.features.diary.repository.MemoryDiaryRepository;
import com.memoryengine.features.ingestion.metadata.ImageThumbnailService;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.story.model.AlbumMediaLink;
import com.memoryengine.features.story.model.MemoryAlbum;
import com.memoryengine.features.story.repository.AlbumMediaLinkRepository;
import com.memoryengine.features.story.repository.MemoryAlbumRepository;
import com.memoryengine.features.timeline.model.ReconstructedEvent;
import com.memoryengine.features.timeline.model.ReconstructedEventMedia;
import com.memoryengine.features.timeline.repository.ReconstructedEventMediaRepository;
import com.memoryengine.features.timeline.repository.ReconstructedEventRepository;
import com.memoryengine.features.user.model.User;
import com.memoryengine.features.user.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class MemoryDiaryService {

    private static final DateTimeFormatter ENTRY_DATE_FMT =
            DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH).withZone(ZoneOffset.UTC);

    private static final Set<String> VALID_SOURCE_TYPES = Set.of("CUSTOM", "EVENT", "ALBUM", "RAG");
    private static final Set<String> VALID_THEMES = Set.of("WARM_JOURNAL", "CLASSIC_MONO", "FOREST_CHRONICLE");

    private final MemoryDiaryRepository diaryRepository;
    private final MemoryDiaryEntryRepository entryRepository;
    private final MediaFileRepository mediaFileRepository;
    private final MediaQueryService mediaQueryService;
    private final UserRepository userRepository;
    private final MemoryAlbumRepository albumRepository;
    private final AlbumMediaLinkRepository albumMediaLinkRepository;
    private final ReconstructedEventRepository eventRepository;
    private final ReconstructedEventMediaRepository eventMediaRepository;
    private final ImageThumbnailService thumbnailService;
    private final DiaryPdfRenderer pdfRenderer;

    @Autowired
    public MemoryDiaryService(
            MemoryDiaryRepository diaryRepository,
            MemoryDiaryEntryRepository entryRepository,
            MediaFileRepository mediaFileRepository,
            MediaQueryService mediaQueryService,
            UserRepository userRepository,
            MemoryAlbumRepository albumRepository,
            AlbumMediaLinkRepository albumMediaLinkRepository,
            ReconstructedEventRepository eventRepository,
            ReconstructedEventMediaRepository eventMediaRepository,
            ImageThumbnailService thumbnailService,
            DiaryPdfRenderer pdfRenderer
    ) {
        this.diaryRepository = diaryRepository;
        this.entryRepository = entryRepository;
        this.mediaFileRepository = mediaFileRepository;
        this.mediaQueryService = mediaQueryService;
        this.userRepository = userRepository;
        this.albumRepository = albumRepository;
        this.albumMediaLinkRepository = albumMediaLinkRepository;
        this.eventRepository = eventRepository;
        this.eventMediaRepository = eventMediaRepository;
        this.thumbnailService = thumbnailService;
        this.pdfRenderer = pdfRenderer;
    }

    @Transactional(readOnly = true)
    public List<MemoryDiaryDto> listDiaries(UUID userId) {
        List<MemoryDiary> diaries = diaryRepository.findByUserIdOrderByUpdatedAtDesc(userId);
        return hydrateDiaries(userId, diaries);
    }

    @Transactional(readOnly = true)
    public MemoryDiaryDto getDiary(UUID userId, UUID diaryId) {
        MemoryDiary diary = diaryRepository.findByIdAndUserId(diaryId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory diary not found"));
        return hydrateDiaries(userId, List.of(diary)).get(0);
    }

    @Transactional
    public MemoryDiaryDto compileDiary(UUID userId, CompileDiaryRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        String sourceType = normalizeSourceType(request != null ? request.sourceType() : null);
        UUID sourceRefId = request != null ? request.sourceRefId() : null;
        String title = normalizeOptionalText(request != null ? request.title() : null);
        String subtitle = normalizeOptionalText(request != null ? request.subtitle() : null);
        String narrativeIntro = normalizeOptionalText(request != null ? request.narrativeIntro() : null);
        String themeStyle = normalizeThemeStyle(request != null ? request.themeStyle() : null);

        List<UUID> resolvedMediaIds = new ArrayList<>();
        if (request != null && request.mediaFileIds() != null) {
            for (UUID mediaId : request.mediaFileIds()) {
                if (mediaId != null && !resolvedMediaIds.contains(mediaId)) {
                    resolvedMediaIds.add(mediaId);
                }
            }
        }

        MediaFile defaultCover = null;
        if ("EVENT".equals(sourceType) && sourceRefId != null) {
            ReconstructedEvent event = eventRepository.findByIdAndUserId(sourceRefId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Timeline event not found"));
            if (title == null) {
                title = event.getTitle();
            }
            if (subtitle == null) {
                String range = formatRange(event.getStartedAt(), event.getEndedAt());
                subtitle = combineMeta(event.getPlaceName(), range);
            }
            if (narrativeIntro == null) {
                narrativeIntro = normalizeOptionalText(event.getSummary());
            }
            if (resolvedMediaIds.isEmpty()) {
                List<ReconstructedEventMedia> links = eventMediaRepository.findByEventIdOrderBySortOrderAsc(sourceRefId);
                for (ReconstructedEventMedia link : links) {
                    if (link.getMediaFile() != null && !resolvedMediaIds.contains(link.getMediaFile().getId())) {
                        resolvedMediaIds.add(link.getMediaFile().getId());
                    }
                }
            }
        } else if ("ALBUM".equals(sourceType) && sourceRefId != null) {
            MemoryAlbum album = albumRepository.findByIdAndUserId(sourceRefId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Album not found"));
            if (title == null) {
                title = album.getTitle();
            }
            if (subtitle == null) {
                subtitle = normalizeOptionalText(album.getCategory());
            }
            if (narrativeIntro == null) {
                narrativeIntro = normalizeOptionalText(album.getDescription());
            }
            defaultCover = album.getCoverMediaFile();
            if (resolvedMediaIds.isEmpty()) {
                List<AlbumMediaLink> links = albumMediaLinkRepository.findByAlbumIdOrderBySortOrderAsc(sourceRefId);
                for (AlbumMediaLink link : links) {
                    if (link.getMediaFile() != null && !resolvedMediaIds.contains(link.getMediaFile().getId())) {
                        resolvedMediaIds.add(link.getMediaFile().getId());
                    }
                }
            }
        }

        if (title == null || title.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Diary title is required");
        }

        MemoryDiary diary = new MemoryDiary();
        diary.setUser(user);
        diary.setTitle(title);
        diary.setSubtitle(subtitle);
        diary.setSourceType(sourceType);
        diary.setSourceRefId(sourceRefId);
        diary.setNarrativeIntro(narrativeIntro);
        diary.setThemeStyle(themeStyle);
        diary.setCoverMediaFile(defaultCover);
        MemoryDiary saved = diaryRepository.save(diary);

        if (!resolvedMediaIds.isEmpty()) {
            appendMediaEntries(userId, saved, resolvedMediaIds);
            saved = diaryRepository.save(saved);
        }

        return hydrateDiaries(userId, List.of(saved)).get(0);
    }

    @Transactional
    public MemoryDiaryDto updateDiary(UUID userId, UUID diaryId, UpdateDiaryRequest request) {
        MemoryDiary diary = diaryRepository.findByIdAndUserId(diaryId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory diary not found"));

        if (request != null && request.title() != null) {
            String nextTitle = request.title().trim();
            if (nextTitle.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Diary title cannot be blank");
            }
            diary.setTitle(nextTitle);
        }
        if (request != null && request.subtitle() != null) {
            diary.setSubtitle(normalizeOptionalText(request.subtitle()));
        }
        if (request != null && request.narrativeIntro() != null) {
            diary.setNarrativeIntro(normalizeOptionalText(request.narrativeIntro()));
        }
        if (request != null && request.themeStyle() != null) {
            diary.setThemeStyle(normalizeThemeStyle(request.themeStyle()));
        }
        if (request != null && request.coverMediaFileId() != null) {
            MediaFile cover = mediaFileRepository.findByIdAndUserId(request.coverMediaFileId(), userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Cover media file not found"));
            diary.setCoverMediaFile(cover);
        }

        diary.touchUpdatedAt();
        MemoryDiary saved = diaryRepository.save(diary);
        return hydrateDiaries(userId, List.of(saved)).get(0);
    }

    @Transactional
    public MemoryDiaryDto addEntries(UUID userId, UUID diaryId, AddDiaryEntriesRequest request) {
        MemoryDiary diary = diaryRepository.findByIdAndUserId(diaryId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory diary not found"));

        List<UUID> requestedIds = request != null && request.mediaFileIds() != null
                ? request.mediaFileIds()
                : List.of();
        boolean hasCustomText = request != null
                && (normalizeOptionalText(request.entryTitle()) != null
                || normalizeOptionalText(request.captionText()) != null
                || normalizeOptionalText(request.storyNote()) != null);

        if (requestedIds.isEmpty() && !hasCustomText) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select memories or write a diary entry");
        }

        if (!requestedIds.isEmpty()) {
            appendMediaEntries(userId, diary, requestedIds);
        } else {
            List<MemoryDiaryEntry> existing = entryRepository.findByDiaryIdOrderBySortOrderAscCreatedAtAsc(diaryId);
            int nextOrder = existing.stream().mapToInt(MemoryDiaryEntry::getSortOrder).max().orElse(-1) + 1;

            MemoryDiaryEntry entry = new MemoryDiaryEntry();
            entry.setDiary(diary);
            entry.setEntryTitle(normalizeOptionalText(request.entryTitle()));
            entry.setCaptionText(normalizeOptionalText(request.captionText()));
            entry.setStoryNote(normalizeOptionalText(request.storyNote()));
            entry.setMemoryDateLabel(normalizeOptionalText(request.memoryDateLabel()));
            entry.setLocationLabel(normalizeOptionalText(request.locationLabel()));
            entry.setSortOrder(nextOrder);
            entryRepository.save(entry);
        }

        diary.touchUpdatedAt();
        MemoryDiary saved = diaryRepository.save(diary);
        return hydrateDiaries(userId, List.of(saved)).get(0);
    }

    @Transactional
    public MemoryDiaryDto updateEntry(UUID userId, UUID diaryId, UUID entryId, UpdateDiaryEntryRequest request) {
        MemoryDiary diary = diaryRepository.findByIdAndUserId(diaryId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory diary not found"));
        MemoryDiaryEntry entry = entryRepository.findByIdAndDiaryId(entryId, diaryId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Diary entry not found"));

        if (request != null && request.entryTitle() != null) {
            entry.setEntryTitle(normalizeOptionalText(request.entryTitle()));
        }
        if (request != null && request.captionText() != null) {
            entry.setCaptionText(normalizeOptionalText(request.captionText()));
        }
        if (request != null && request.storyNote() != null) {
            entry.setStoryNote(normalizeOptionalText(request.storyNote()));
        }
        if (request != null && request.memoryDateLabel() != null) {
            entry.setMemoryDateLabel(normalizeOptionalText(request.memoryDateLabel()));
        }
        if (request != null && request.locationLabel() != null) {
            entry.setLocationLabel(normalizeOptionalText(request.locationLabel()));
        }
        if (request != null && request.sortOrder() != null) {
            entry.setSortOrder(Math.max(0, request.sortOrder()));
        }

        entryRepository.save(entry);
        diary.touchUpdatedAt();
        MemoryDiary saved = diaryRepository.save(diary);
        return hydrateDiaries(userId, List.of(saved)).get(0);
    }

    @Transactional
    public MemoryDiaryDto removeEntry(UUID userId, UUID diaryId, UUID entryId) {
        MemoryDiary diary = diaryRepository.findByIdAndUserId(diaryId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory diary not found"));
        MemoryDiaryEntry entry = entryRepository.findByIdAndDiaryId(entryId, diaryId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Diary entry not found"));

        entryRepository.delete(entry);
        diary.touchUpdatedAt();
        MemoryDiary saved = diaryRepository.save(diary);
        return hydrateDiaries(userId, List.of(saved)).get(0);
    }

    @Transactional
    public void deleteDiary(UUID userId, UUID diaryId) {
        MemoryDiary diary = diaryRepository.findByIdAndUserId(diaryId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory diary not found"));
        diaryRepository.delete(diary);
    }

    @Transactional(readOnly = true)
    public PdfExportPayload exportDiaryPdf(UUID userId, UUID diaryId) {
        MemoryDiaryDto diary = getDiary(userId, diaryId);
        Map<UUID, byte[]> thumbBytesByMediaId = new HashMap<>();

        Set<UUID> mediaIds = new LinkedHashSet<>();
        if (diary.coverMediaFileId() != null) {
            mediaIds.add(diary.coverMediaFileId());
        }
        for (MemoryDiaryEntryDto entry : diary.entries()) {
            if (entry.mediaFileId() != null) {
                mediaIds.add(entry.mediaFileId());
            }
        }

        for (UUID mediaId : mediaIds) {
            byte[] resolved = tryResolveThumbnailBytes(userId, mediaId);
            if (resolved != null && resolved.length > 0) {
                thumbBytesByMediaId.put(mediaId, resolved);
            }
        }

        try {
            byte[] pdfBytes = pdfRenderer.render(diary, thumbBytesByMediaId);
            String filename = toSafePdfFilename(diary.title());
            return new PdfExportPayload(filename, pdfBytes);
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Unable to export diary PDF", ex);
        }
    }

    private void appendMediaEntries(UUID userId, MemoryDiary diary, List<UUID> requestedIds) {
        List<MemoryDiaryEntry> existingEntries = entryRepository.findByDiaryIdOrderBySortOrderAscCreatedAtAsc(diary.getId());
        Set<UUID> existingMediaIds = new LinkedHashSet<>();
        int nextOrder = 0;
        for (MemoryDiaryEntry existing : existingEntries) {
            if (existing.getMediaFile() != null) {
                existingMediaIds.add(existing.getMediaFile().getId());
            }
            nextOrder = Math.max(nextOrder, existing.getSortOrder() + 1);
        }

        List<MediaFile> loadedMedia = new ArrayList<>();
        for (UUID rawId : requestedIds) {
            if (rawId == null || !existingMediaIds.add(rawId)) {
                continue;
            }
            MediaFile file = mediaFileRepository.findByIdAndUserId(rawId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Media file not found"));
            loadedMedia.add(file);
        }
        if (loadedMedia.isEmpty()) {
            return;
        }

        Map<UUID, MediaFileDto> hydratedMap = mediaQueryService.hydrateMediaFileMap(userId, loadedMedia);
        for (MediaFile media : loadedMedia) {
            MediaFileDto dto = hydratedMap.get(media.getId());

            MemoryDiaryEntry entry = new MemoryDiaryEntry();
            entry.setDiary(diary);
            entry.setMediaFile(media);
            entry.setEntryTitle(resolveDefaultEntryTitle(media, dto));
            entry.setCaptionText(resolveDefaultCaption(dto));
            entry.setStoryNote(resolveDefaultStoryNote(dto));
            entry.setMemoryDateLabel(resolveDefaultDateLabel(media));
            entry.setLocationLabel(resolveDefaultLocationLabel(media, dto));
            entry.setSortOrder(nextOrder++);
            entryRepository.save(entry);

            if (diary.getCoverMediaFile() == null) {
                diary.setCoverMediaFile(media);
            }
        }
    }

    private List<MemoryDiaryDto> hydrateDiaries(UUID userId, List<MemoryDiary> diaries) {
        if (diaries.isEmpty()) {
            return List.of();
        }
        List<UUID> diaryIds = diaries.stream().map(MemoryDiary::getId).toList();
        List<MemoryDiaryEntry> entries = entryRepository.findByDiaryIdInOrderBySortOrderAscCreatedAtAsc(diaryIds);

        List<MediaFile> referencedMedia = entries.stream()
                .map(MemoryDiaryEntry::getMediaFile)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();
        Map<UUID, MediaFileDto> mediaDtoMap = referencedMedia.isEmpty()
                ? Map.of()
                : mediaQueryService.hydrateMediaFileMap(userId, referencedMedia);

        Map<UUID, List<MemoryDiaryEntryDto>> byDiary = new HashMap<>();
        for (MemoryDiaryEntry entry : entries) {
            MediaFile media = entry.getMediaFile();
            MediaFileDto mediaDto = media != null ? mediaDtoMap.get(media.getId()) : null;
            MemoryDiaryEntryDto entryDto = new MemoryDiaryEntryDto(
                    entry.getId(),
                    media != null ? media.getId() : null,
                    mediaDto != null ? mediaDto.fileName() : (media != null ? media.getFileName() : null),
                    mediaDto != null ? mediaDto.mediaCategory() : (media != null ? media.getMediaCategory() : "NOTE"),
                    mediaDto != null ? mediaDto.thumbnailUrl() : null,
                    entry.getEntryTitle(),
                    entry.getCaptionText(),
                    entry.getStoryNote(),
                    entry.getMemoryDateLabel(),
                    entry.getLocationLabel(),
                    entry.getSortOrder()
            );
            byDiary.computeIfAbsent(entry.getDiary().getId(), ignored -> new ArrayList<>()).add(entryDto);
        }

        List<MemoryDiaryDto> result = new ArrayList<>(diaries.size());
        for (MemoryDiary diary : diaries) {
            List<MemoryDiaryEntryDto> itemEntries = byDiary.getOrDefault(diary.getId(), List.of());
            UUID coverId = diary.getCoverMediaFile() != null
                    ? diary.getCoverMediaFile().getId()
                    : itemEntries.stream().map(MemoryDiaryEntryDto::mediaFileId).filter(java.util.Objects::nonNull).findFirst().orElse(null);
            Instant createdAt = diary.getCreatedAt() != null ? diary.getCreatedAt() : Instant.now();
            Instant updatedAt = diary.getUpdatedAt() != null ? diary.getUpdatedAt() : createdAt;

            result.add(new MemoryDiaryDto(
                    diary.getId(),
                    diary.getTitle(),
                    diary.getSubtitle(),
                    diary.getSourceType(),
                    diary.getSourceRefId(),
                    diary.getNarrativeIntro(),
                    diary.getThemeStyle(),
                    coverId,
                    itemEntries.size(),
                    createdAt,
                    updatedAt,
                    itemEntries
            ));
        }
        return result;
    }

    private byte[] tryResolveThumbnailBytes(UUID userId, UUID mediaId) {
        try {
            return mediaQueryService.loadThumbnailBytes(userId, mediaId);
        } catch (Exception ignored) {
            // Try cached video thumbnail if this media item is a video without ImageMetadata
        }
        if (thumbnailService == null) {
            return null;
        }
        try {
            MediaFile media = mediaFileRepository.findByIdAndUserId(mediaId, userId).orElse(null);
            if (media == null || media.getSha256Hash() == null) {
                return null;
            }
            Path videoThumb = thumbnailService.resolveCachedVideoThumbPath(userId, media.getSha256Hash());
            if (videoThumb != null && Files.isRegularFile(videoThumb)) {
                return Files.readAllBytes(videoThumb);
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String resolveDefaultEntryTitle(MediaFile media, MediaFileDto dto) {
        if (dto != null && dto.personalNotes() != null && !dto.personalNotes().isEmpty()) {
            String noteTitle = normalizeOptionalText(dto.personalNotes().get(0).title());
            if (noteTitle != null) {
                return noteTitle;
            }
        }
        String fileName = media.getFileName();
        if (fileName == null || fileName.isBlank()) {
            return "Memory";
        }
        int dotIdx = fileName.lastIndexOf('.');
        String base = dotIdx > 0 ? fileName.substring(0, dotIdx) : fileName;
        return base.length() > 140 ? base.substring(0, 140) : base;
    }

    private static String resolveDefaultCaption(MediaFileDto dto) {
        if (dto == null || dto.imageDescription() == null) {
            return null;
        }
        String detailed = normalizeOptionalText(dto.imageDescription().descriptionText());
        String shortCap = normalizeOptionalText(dto.imageDescription().shortCaption());
        return detailed != null ? detailed : shortCap;
    }

    private static String resolveDefaultStoryNote(MediaFileDto dto) {
        if (dto == null || dto.personalNotes() == null || dto.personalNotes().isEmpty()) {
            return null;
        }
        List<String> notes = dto.personalNotes().stream()
                .map(n -> normalizeOptionalText(n.noteText()))
                .filter(java.util.Objects::nonNull)
                .toList();
        return notes.isEmpty() ? null : String.join("\n", notes);
    }

    private static String resolveDefaultDateLabel(MediaFile media) {
        Instant captured = media.getExifCapturedAt() != null
                ? media.getExifCapturedAt()
                : (media.getFileModifiedAt() != null ? media.getFileModifiedAt() : media.getCreatedAt());
        return captured != null ? ENTRY_DATE_FMT.format(captured) : null;
    }

    private static String resolveDefaultLocationLabel(MediaFile media, MediaFileDto dto) {
        if (dto != null && dto.personalNotes() != null) {
            for (var note : dto.personalNotes()) {
                String place = normalizeOptionalText(note.placeContext());
                if (place != null) {
                    return place;
                }
            }
        }
        if (media.getGpsLatitude() != null && media.getGpsLongitude() != null) {
            return String.format(Locale.US, "%.4f, %.4f", media.getGpsLatitude(), media.getGpsLongitude());
        }
        return null;
    }

    private static String formatRange(Instant start, Instant end) {
        if (start == null && end == null) {
            return null;
        }
        if (start != null && end != null) {
            String left = ENTRY_DATE_FMT.format(start);
            String right = ENTRY_DATE_FMT.format(end);
            return left.equals(right) ? left : left + " - " + right;
        }
        return ENTRY_DATE_FMT.format(start != null ? start : end);
    }

    private static String combineMeta(String first, String second) {
        String a = normalizeOptionalText(first);
        String b = normalizeOptionalText(second);
        if (a != null && b != null) {
            return a + " | " + b;
        }
        return a != null ? a : b;
    }

    private static String normalizeSourceType(String raw) {
        String upper = raw != null ? raw.trim().toUpperCase(Locale.ROOT) : "CUSTOM";
        return VALID_SOURCE_TYPES.contains(upper) ? upper : "CUSTOM";
    }

    private static String normalizeThemeStyle(String raw) {
        String upper = raw != null ? raw.trim().toUpperCase(Locale.ROOT) : "WARM_JOURNAL";
        return VALID_THEMES.contains(upper) ? upper : "WARM_JOURNAL";
    }

    private static String normalizeOptionalText(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String toSafePdfFilename(String title) {
        String clean = title == null ? "" : title.replaceAll("[^a-zA-Z0-9._-]+", "-").replaceAll("(^-+|-+$)", "");
        if (clean.isBlank()) {
            clean = "memora-diary";
        }
        return clean.toLowerCase(Locale.ROOT) + ".pdf";
    }

    public record PdfExportPayload(String filename, byte[] bytes) {
    }
}
