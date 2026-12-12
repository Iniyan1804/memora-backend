package com.memoryengine.features.media.service;

import com.memoryengine.features.ingestion.metadata.ImageThumbnailService;
import com.memoryengine.features.media.dto.MediaDtos.DetectedFaceDto;
import com.memoryengine.features.media.dto.MediaDtos.DetectedObjectDto;
import com.memoryengine.features.media.dto.MediaDtos.ImageDescriptionDto;
import com.memoryengine.features.media.dto.MediaDtos.ImageMetadataDto;
import com.memoryengine.features.media.dto.MediaDtos.LinkedSourceSummary;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDetailDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaInsightsDto;
import com.memoryengine.features.media.dto.MediaDtos.PersonalNoteDto;
import com.memoryengine.features.media.dto.MediaDtos.SharedPersonDto;
import com.memoryengine.features.media.dto.MediaDtos.TimelinePreviewItem;
import com.memoryengine.features.media.dto.MediaDtos.TimelineYearBucket;
import com.memoryengine.features.media.entity.DetectedFace;
import com.memoryengine.features.media.entity.DetectedObject;
import com.memoryengine.features.media.entity.ImageDescription;
import com.memoryengine.features.media.entity.ImageMetadata;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.entity.MediaPersonLink;
import com.memoryengine.features.media.entity.PersonCluster;
import com.memoryengine.features.media.entity.SourceMediaLink;
import com.memoryengine.features.media.repository.DetectedFaceRepository;
import com.memoryengine.features.media.repository.DetectedObjectRepository;
import com.memoryengine.features.media.repository.ImageDescriptionRepository;
import com.memoryengine.features.media.repository.ImageMetadataRepository;
import com.memoryengine.features.media.repository.MediaFileNoteLinkRepository;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.repository.MediaPersonLinkRepository;
import com.memoryengine.features.media.repository.SourceMediaLinkRepository;
import com.memoryengine.features.memory.repository.MemorySourceRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class MediaQueryService {

    private static final Set<String> ALLOWED_FILTERS = Set.of(
            "ALL", "WITH_GPS", "WITH_EXIF", "MISSING_EXIF", "NEEDS_PROCESSING",
            "WITH_OBJECTS", "NEEDS_OBJECT_DETECTION", "WITH_DESCRIPTIONS", "NEEDS_DESCRIPTION",
            "WITH_FACES", "NEEDS_FACE_DETECTION"
    );

    private final MemorySourceRepository sourceRepository;
    private final SourceMediaLinkRepository linkRepository;
    private final MediaFileRepository mediaFileRepository;
    private final ImageMetadataRepository imageMetadataRepository;
    private final DetectedObjectRepository detectedObjectRepository;
    private final ImageDescriptionRepository imageDescriptionRepository;
    private final DetectedFaceRepository detectedFaceRepository;
    private final MediaFileNoteLinkRepository noteLinkRepository;
    private final MediaPersonLinkRepository personLinkRepository;
    private final ImageThumbnailService thumbnailService;
    private final ObjectMapper objectMapper;

    public MediaQueryService(
            MemorySourceRepository sourceRepository,
            SourceMediaLinkRepository linkRepository,
            MediaFileRepository mediaFileRepository
    ) {
        this(sourceRepository, linkRepository, mediaFileRepository, null, null, null, null, null, null, new ObjectMapper());
    }

    public MediaQueryService(
            MemorySourceRepository sourceRepository,
            SourceMediaLinkRepository linkRepository,
            MediaFileRepository mediaFileRepository,
            ImageMetadataRepository imageMetadataRepository,
            DetectedObjectRepository detectedObjectRepository,
            ImageThumbnailService thumbnailService,
            ObjectMapper objectMapper
    ) {
        this(sourceRepository, linkRepository, mediaFileRepository, imageMetadataRepository, detectedObjectRepository, null, null, null, thumbnailService, objectMapper);
    }

    public MediaQueryService(
            MemorySourceRepository sourceRepository,
            SourceMediaLinkRepository linkRepository,
            MediaFileRepository mediaFileRepository,
            ImageMetadataRepository imageMetadataRepository,
            DetectedObjectRepository detectedObjectRepository,
            ImageDescriptionRepository imageDescriptionRepository,
            ImageThumbnailService thumbnailService,
            ObjectMapper objectMapper
    ) {
        this(sourceRepository, linkRepository, mediaFileRepository, imageMetadataRepository, detectedObjectRepository, imageDescriptionRepository, null, null, thumbnailService, objectMapper);
    }

    public MediaQueryService(
            MemorySourceRepository sourceRepository,
            SourceMediaLinkRepository linkRepository,
            MediaFileRepository mediaFileRepository,
            ImageMetadataRepository imageMetadataRepository,
            DetectedObjectRepository detectedObjectRepository,
            ImageDescriptionRepository imageDescriptionRepository,
            DetectedFaceRepository detectedFaceRepository,
            ImageThumbnailService thumbnailService,
            ObjectMapper objectMapper
    ) {
        this(sourceRepository, linkRepository, mediaFileRepository, imageMetadataRepository, detectedObjectRepository, imageDescriptionRepository, detectedFaceRepository, null, thumbnailService, objectMapper);
    }

    public MediaQueryService(
            MemorySourceRepository sourceRepository,
            SourceMediaLinkRepository linkRepository,
            MediaFileRepository mediaFileRepository,
            ImageMetadataRepository imageMetadataRepository,
            DetectedObjectRepository detectedObjectRepository,
            ImageDescriptionRepository imageDescriptionRepository,
            DetectedFaceRepository detectedFaceRepository,
            MediaFileNoteLinkRepository noteLinkRepository,
            ImageThumbnailService thumbnailService,
            ObjectMapper objectMapper
    ) {
        this(sourceRepository, linkRepository, mediaFileRepository, imageMetadataRepository, detectedObjectRepository, imageDescriptionRepository, detectedFaceRepository, noteLinkRepository, null, thumbnailService, objectMapper);
    }

    @Autowired
    public MediaQueryService(
            MemorySourceRepository sourceRepository,
            SourceMediaLinkRepository linkRepository,
            MediaFileRepository mediaFileRepository,
            ImageMetadataRepository imageMetadataRepository,
            DetectedObjectRepository detectedObjectRepository,
            ImageDescriptionRepository imageDescriptionRepository,
            DetectedFaceRepository detectedFaceRepository,
            MediaFileNoteLinkRepository noteLinkRepository,
            MediaPersonLinkRepository personLinkRepository,
            ImageThumbnailService thumbnailService,
            ObjectMapper objectMapper
    ) {
        this.sourceRepository = sourceRepository;
        this.linkRepository = linkRepository;
        this.mediaFileRepository = mediaFileRepository;
        this.imageMetadataRepository = imageMetadataRepository;
        this.detectedObjectRepository = detectedObjectRepository;
        this.imageDescriptionRepository = imageDescriptionRepository;
        this.detectedFaceRepository = detectedFaceRepository;
        this.noteLinkRepository = noteLinkRepository;
        this.personLinkRepository = personLinkRepository;
        this.thumbnailService = thumbnailService;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public Page<MediaFileDto> listSourceFiles(UUID userId, UUID sourceId, String category, Pageable pageable) {
        sourceRepository.findByIdAndUserId(sourceId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory source not found"));

        Page<SourceMediaLink> page = (category != null && !category.isBlank())
                ? linkRepository.findBySourceAndCategory(sourceId, userId, category.trim().toUpperCase(Locale.ROOT), pageable)
                : linkRepository.findBySourceIdAndUserIdOrderByCreatedAtDesc(sourceId, userId, pageable);

        List<UUID> mediaIds = page.getContent().stream().map(link -> link.getMediaFile().getId()).toList();
        Map<UUID, ImageMetadata> imageMetaMap = loadImageMetaMap(mediaIds, userId);
        Map<UUID, List<DetectedObjectDto>> detectedMap = loadDetectedObjectsMap(mediaIds, userId);
        Map<UUID, ImageDescription> descMap = loadImageDescriptionsMap(mediaIds, userId);
        Map<UUID, List<DetectedFaceDto>> facesMap = loadDetectedFacesMap(mediaIds, userId);
        Map<UUID, List<PersonalNoteDto>> notesMap = loadPersonalNotesMap(mediaIds, userId);
        Map<UUID, List<SharedPersonDto>> sharedPeopleMap = loadSharedPeopleMap(mediaIds, userId);

        return page.map(link -> {
            MediaFile media = link.getMediaFile();
            List<DetectedFaceDto> fileFaces = facesMap.getOrDefault(media.getId(), List.of());
            List<SharedPersonDto> mergedShared = mergeSharedPeople(
                    fileFaces,
                    sharedPeopleMap.getOrDefault(media.getId(), List.of())
            );
            return toDto(
                    media,
                    link.getSourceFilePath(),
                    link.isDuplicate(),
                    imageMetaMap.get(media.getId()),
                    detectedMap.getOrDefault(media.getId(), List.of()),
                    descMap.get(media.getId()),
                    fileFaces,
                    notesMap.getOrDefault(media.getId(), List.of()),
                    mergedShared
            );
        });
    }

    @Transactional(readOnly = true)
    public Page<MediaFileDto> listRegisteredImages(
            UUID userId,
            UUID sourceId,
            String filter,
            String objectLabel,
            String search,
            Pageable pageable
    ) {
        if (sourceId != null) {
            sourceRepository.findByIdAndUserId(sourceId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory source not found"));
        }

        String normalizedFilter = normalizeFilter(filter);
        String normalizedObject = normalizeObjectLabel(objectLabel);
        String searchPattern = normalizeSearchPattern(search);

        Page<MediaFile> page = mediaFileRepository.findRegisteredImages(
                userId, sourceId, normalizedFilter, normalizedObject, searchPattern, pageable
        );

        return mapMediaPage(userId, page);
    }

    @Transactional(readOnly = true)
    public Page<MediaFileDto> listRegisteredMedia(
            UUID userId,
            String category,
            UUID sourceId,
            String filter,
            String objectLabel,
            String search,
            Pageable pageable
    ) {
        if (sourceId != null) {
            sourceRepository.findByIdAndUserId(sourceId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory source not found"));
        }

        String normalizedCat = (category == null || category.isBlank())
                ? "MEDIA"
                : category.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("MEDIA", "ALL", "IMAGE", "VIDEO", "AUDIO", "DOCUMENT").contains(normalizedCat)) {
            normalizedCat = "MEDIA";
        }

        String normalizedFilter = normalizeFilter(filter);
        String normalizedObject = normalizeObjectLabel(objectLabel);
        String searchPattern = normalizeSearchPattern(search);

        Page<MediaFile> page = mediaFileRepository.findRegisteredMedia(
                userId, normalizedCat, sourceId, normalizedFilter, normalizedObject, searchPattern, pageable
        );

        return mapMediaPage(userId, page);
    }

    @Transactional(readOnly = true)
    public Page<MediaFileDto> listMediaByPeopleClusters(
            UUID userId,
            List<UUID> clusterIds,
            boolean matchAll,
            Pageable pageable
    ) {
        if (clusterIds == null || clusterIds.isEmpty()) {
            return Page.empty(pageable);
        }
        Page<MediaFile> page = (matchAll && clusterIds.size() > 1)
                ? mediaFileRepository.findByAllPersonClusters(userId, clusterIds, clusterIds.size(), pageable)
                : mediaFileRepository.findByAnyPersonCluster(userId, clusterIds, pageable);
        return mapMediaPage(userId, page);
    }

    @Transactional(readOnly = true)
    public Map<UUID, MediaFileDto> hydrateMediaFileMap(UUID userId, List<MediaFile> files) {
        if (files == null || files.isEmpty()) {
            return Map.of();
        }
        List<UUID> mediaIds = files.stream().map(MediaFile::getId).toList();
        Map<UUID, ImageMetadata> imageMetaMap = loadImageMetaMap(mediaIds, userId);
        Map<UUID, List<DetectedObjectDto>> detectedMap = loadDetectedObjectsMap(mediaIds, userId);
        Map<UUID, ImageDescription> descMap = loadImageDescriptionsMap(mediaIds, userId);
        Map<UUID, List<DetectedFaceDto>> facesMap = loadDetectedFacesMap(mediaIds, userId);
        Map<UUID, List<PersonalNoteDto>> notesMap = loadPersonalNotesMap(mediaIds, userId);
        Map<UUID, List<SharedPersonDto>> sharedPeopleMap = loadSharedPeopleMap(mediaIds, userId);

        Map<UUID, MediaFileDto> result = new LinkedHashMap<>();
        for (MediaFile file : files) {
            List<DetectedFaceDto> fileFaces = facesMap.getOrDefault(file.getId(), List.of());
            List<SharedPersonDto> mergedShared = mergeSharedPeople(
                    fileFaces,
                    sharedPeopleMap.getOrDefault(file.getId(), List.of())
            );
            result.put(file.getId(), toDto(
                    file,
                    file.getNormalizedPath(),
                    false,
                    imageMetaMap.get(file.getId()),
                    detectedMap.getOrDefault(file.getId(), List.of()),
                    descMap.get(file.getId()),
                    fileFaces,
                    notesMap.getOrDefault(file.getId(), List.of()),
                    mergedShared
            ));
        }
        return result;
    }

    private Page<MediaFileDto> mapMediaPage(UUID userId, Page<MediaFile> page) {
        Map<UUID, MediaFileDto> dtoMap = hydrateMediaFileMap(userId, page.getContent());
        return page.map(file -> dtoMap.get(file.getId()));
    }

    public record ReadableMediaContent(Path path, String mimeType, String fileName) {
    }

    @Transactional(readOnly = true)
    public ReadableMediaContent resolveReadableContent(UUID userId, UUID mediaFileId) {
        MediaFile file = mediaFileRepository.findByIdAndUserId(mediaFileId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Media file not found"));

        Path primary = toReadablePath(file.getNormalizedPath());
        if (primary != null) {
            return new ReadableMediaContent(primary, file.getMimeType(), file.getFileName());
        }

        Path linked = linkRepository.findByMediaFileIdAndUserId(mediaFileId, userId).stream()
                .map(l -> toReadablePath(l.getSourceFilePath()))
                .filter(java.util.Objects::nonNull)
                .findFirst()
                .orElse(null);

        if (linked == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Original file is only accessible via browser folder handle");
        }
        return new ReadableMediaContent(linked, file.getMimeType(), file.getFileName());
    }

    private static Path toReadablePath(String candidate) {
        if (candidate == null || candidate.isBlank()) return null;
        try {
            Path p = Paths.get(candidate).toAbsolutePath().normalize();
            if (Files.isRegularFile(p) && Files.isReadable(p)) return p;
        } catch (InvalidPathException ignored) {
            // Virtual browser handle paths do not resolve on local filesystem
        }
        return null;
    }

    @Transactional(readOnly = true)
    public MediaInsightsDto getMediaInsights(UUID userId) {
        long photos = 0;
        long videos = 0;
        long audio = 0;
        long documents = 0;

        for (Object[] row : mediaFileRepository.countByCategoryForUser(userId)) {
            String cat = (String) row[0];
            long count = ((Number) row[1]).longValue();
            if ("IMAGE".equals(cat)) photos = count;
            else if ("VIDEO".equals(cat)) videos = count;
            else if ("AUDIO".equals(cat)) audio = count;
            else if ("DOCUMENT".equals(cat)) documents = count;
        }

        long totalIndexed = photos + videos + audio + documents;
        long exifExtracted = imageMetadataRepository != null
                ? imageMetadataRepository.countByUserIdAndExifStatusIn(userId, List.of("EXTRACTED", "PARTIAL"))
                : 0;
        long gpsTagged = imageMetadataRepository != null
                ? imageMetadataRepository.countGpsTaggedByUserId(userId)
                : 0;
        long thumbsReady = imageMetadataRepository != null
                ? imageMetadataRepository.countByUserIdAndThumbnailStatus(userId, "READY")
                : 0;
        long pendingImages = mediaFileRepository.countPendingImagesForUser(userId);

        Map<Integer, long[]> byYear = new LinkedHashMap<>();
        for (Object[] row : mediaFileRepository.summarizeYearsByUser(userId)) {
            if (row[0] == null) continue;
            int year = ((Number) row[0]).intValue();
            String cat = (String) row[1];
            long count = ((Number) row[2]).longValue();
            if (!byYear.containsKey(year) && byYear.size() >= 4) {
                continue;
            }
            long[] bucket = byYear.computeIfAbsent(year, k -> new long[3]);
            bucket[0] += count;
            if ("IMAGE".equals(cat)) bucket[1] += count;
            else if ("VIDEO".equals(cat)) bucket[2] += count;
        }

        List<TimelineYearBucket> timelineYears = new ArrayList<>();
        for (Map.Entry<Integer, long[]> entry : byYear.entrySet()) {
            int year = entry.getKey();
            long[] counts = entry.getValue();
            List<TimelinePreviewItem> previews = new ArrayList<>();
            for (Object[] pRow : mediaFileRepository.findYearPreviewImages(userId, year)) {
                UUID id = pRow[0] instanceof UUID u ? u : UUID.fromString(pRow[0].toString());
                String name = pRow[1] != null ? pRow[1].toString() : "image";
                boolean hasThumb = pRow[2] instanceof Boolean b ? b : Boolean.parseBoolean(String.valueOf(pRow[2]));
                previews.add(new TimelinePreviewItem(id, name, hasThumb));
            }
            timelineYears.add(new TimelineYearBucket(year, counts[0], counts[1], counts[2], previews));
        }

        return new MediaInsightsDto(
                totalIndexed,
                photos,
                videos,
                audio,
                documents,
                exifExtracted,
                gpsTagged,
                thumbsReady,
                pendingImages,
                timelineYears
        );
    }

    @Transactional(readOnly = true)
    public MediaFileDetailDto getFileDetail(UUID userId, UUID mediaFileId) {
        MediaFile file = mediaFileRepository.findByIdAndUserId(mediaFileId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Media file not found"));

        ImageMetadata imageMeta = imageMetadataRepository != null
                ? imageMetadataRepository.findByMediaFileIdAndUserId(mediaFileId, userId).orElse(null)
                : null;

        List<LinkedSourceSummary> links = linkRepository.findByMediaFileIdAndUserId(mediaFileId, userId)
                .stream()
                .map(link -> new LinkedSourceSummary(
                        link.getSource().getId(),
                        link.getSource().getFolderName(),
                        link.getSource().getRootPath(),
                        link.getSourceFilePath(),
                        link.isDuplicate(),
                        link.getSource().getSourceMode()
                ))
                .toList();

        List<DetectedObjectDto> detections = detectedObjectRepository != null
                ? detectedObjectRepository.findByMediaFileIdAndUserIdOrderByConfidenceDesc(mediaFileId, userId)
                        .stream()
                        .map(MediaQueryService::toDetectedObjectDto)
                        .toList()
                : List.of();

        ImageDescription description = imageDescriptionRepository != null
                ? imageDescriptionRepository.findByMediaFileIdAndUserId(mediaFileId, userId).orElse(null)
                : null;

        List<DetectedFaceDto> faces = detectedFaceRepository != null
                ? detectedFaceRepository.findByMediaFileIdAndUserIdOrderByConfidenceDesc(mediaFileId, userId)
                        .stream()
                        .map(FaceGroupingService::toFaceDto)
                        .toList()
                : List.of();

        List<PersonalNoteDto> notes = noteLinkRepository != null
                ? noteLinkRepository.findByMediaFileIdAndUserIdOrderByCreatedAtDesc(mediaFileId, userId)
                        .stream()
                        .map(link -> PersonalNoteService.toDto(link.getNote()))
                        .toList()
                : List.of();

        List<SharedPersonDto> mergedShared = mergeSharedPeople(
                faces,
                loadSharedPeopleMap(List.of(mediaFileId), userId).getOrDefault(mediaFileId, List.of())
        );

        return new MediaFileDetailDto(
                toDto(file, file.getNormalizedPath(), false, imageMeta, detections, description, faces, notes, mergedShared),
                links
        );
    }

    @Transactional
    public MediaFileDetailDto updateFileLocation(
            UUID userId,
            UUID mediaFileId,
            Double gpsLatitude,
            Double gpsLongitude
    ) {
        validateCoordinates(gpsLatitude, gpsLongitude);
        MediaFile file = mediaFileRepository.findByIdAndUserId(mediaFileId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Media file not found"));
        applyCoordinatesToFile(userId, file, gpsLatitude, gpsLongitude);
        return getFileDetail(userId, mediaFileId);
    }

    public static void validateCoordinates(Double gpsLatitude, Double gpsLongitude) {
        if (gpsLatitude == null || gpsLongitude == null
                || !Double.isFinite(gpsLatitude) || !Double.isFinite(gpsLongitude)
                || gpsLatitude < -90.0 || gpsLatitude > 90.0
                || gpsLongitude < -180.0 || gpsLongitude > 180.0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Valid latitude (-90..90) and longitude (-180..180) are required");
        }
    }

    public void applyCoordinatesToFile(UUID userId, MediaFile file, double gpsLatitude, double gpsLongitude) {
        file.setGpsLatitude(gpsLatitude);
        file.setGpsLongitude(gpsLongitude);
        mediaFileRepository.save(file);

        if (imageMetadataRepository != null) {
            imageMetadataRepository.findByMediaFileIdAndUserId(file.getId(), userId).ifPresent(meta -> {
                meta.setGpsLatitude(gpsLatitude);
                meta.setGpsLongitude(gpsLongitude);
                imageMetadataRepository.save(meta);
            });
        }
    }

    @Transactional(readOnly = true)
    public MediaFileDetailDto getImageDetail(UUID userId, UUID imageId) {
        MediaFileDetailDto detail = getFileDetail(userId, imageId);
        if (!"IMAGE".equalsIgnoreCase(detail.file().mediaCategory())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Image not found");
        }
        return detail;
    }

    @Transactional(readOnly = true)
    public byte[] loadThumbnailBytes(UUID userId, UUID imageId) {
        if (imageMetadataRepository == null || thumbnailService == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Thumbnail service unavailable");
        }
        ImageMetadata meta = imageMetadataRepository.findByMediaFileIdAndUserId(imageId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Thumbnail not found"));

        if (!"READY".equalsIgnoreCase(meta.getThumbnailStatus()) || meta.getThumbnailPath() == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Thumbnail not available for this image");
        }

        try {
            byte[] bytes = thumbnailService.loadThumbnailBytes(meta.getThumbnailPath());
            if (bytes == null || bytes.length == 0) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Thumbnail file missing");
            }
            return bytes;
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unable to read thumbnail");
        }
    }

    private Map<UUID, ImageMetadata> loadImageMetaMap(List<UUID> mediaIds, UUID userId) {
        if (imageMetadataRepository == null || mediaIds.isEmpty()) {
            return Map.of();
        }
        return imageMetadataRepository.findByMediaFileIdInAndUserId(mediaIds, userId)
                .stream()
                .collect(Collectors.toMap(im -> im.getMediaFile().getId(), Function.identity(), (a, b) -> a));
    }

    private Map<UUID, List<DetectedObjectDto>> loadDetectedObjectsMap(List<UUID> mediaIds, UUID userId) {
        if (detectedObjectRepository == null || mediaIds.isEmpty()) {
            return Map.of();
        }
        return detectedObjectRepository.findByMediaFileIdInAndUserIdOrderByConfidenceDesc(mediaIds, userId)
                .stream()
                .collect(Collectors.groupingBy(
                        d -> d.getMediaFile().getId(),
                        Collectors.mapping(MediaQueryService::toDetectedObjectDto, Collectors.toList())
                ));
    }

    private Map<UUID, ImageDescription> loadImageDescriptionsMap(List<UUID> mediaIds, UUID userId) {
        if (imageDescriptionRepository == null || mediaIds.isEmpty()) {
            return Map.of();
        }
        return imageDescriptionRepository.findByMediaFileIdInAndUserId(mediaIds, userId)
                .stream()
                .collect(Collectors.toMap(d -> d.getMediaFile().getId(), Function.identity(), (a, b) -> a));
    }

    private Map<UUID, List<DetectedFaceDto>> loadDetectedFacesMap(List<UUID> mediaIds, UUID userId) {
        if (detectedFaceRepository == null || mediaIds.isEmpty()) {
            return Map.of();
        }
        return detectedFaceRepository.findByMediaFileIdInAndUserIdOrderByConfidenceDesc(mediaIds, userId)
                .stream()
                .collect(Collectors.groupingBy(
                        f -> f.getMediaFile().getId(),
                        Collectors.mapping(FaceGroupingService::toFaceDto, Collectors.toList())
                ));
    }

    private Map<UUID, List<PersonalNoteDto>> loadPersonalNotesMap(List<UUID> mediaIds, UUID userId) {
        if (noteLinkRepository == null || mediaIds.isEmpty()) {
            return Map.of();
        }
        return noteLinkRepository.findByMediaFileIdInAndUserIdOrderByCreatedAtDesc(mediaIds, userId)
                .stream()
                .collect(Collectors.groupingBy(
                        nl -> nl.getMediaFile().getId(),
                        Collectors.mapping(nl -> PersonalNoteService.toDto(nl.getNote()), Collectors.toList())
                ));
    }

    private Map<UUID, List<SharedPersonDto>> loadSharedPeopleMap(List<UUID> mediaIds, UUID userId) {
        if (personLinkRepository == null || mediaIds.isEmpty()) {
            return Map.of();
        }
        return personLinkRepository.findByMediaFileIdInAndUserIdOrderByCreatedAtAsc(mediaIds, userId)
                .stream()
                .collect(Collectors.groupingBy(
                        mpl -> mpl.getMediaFile().getId(),
                        Collectors.mapping(mpl -> {
                            PersonCluster pc = mpl.getPersonCluster();
                            return new SharedPersonDto(pc.getId(), pc.getDisplayName(), pc.getCategory(), mpl.getLinkSource());
                        }, Collectors.toList())
                ));
    }

    private static List<SharedPersonDto> mergeSharedPeople(
            List<DetectedFaceDto> faces,
            List<SharedPersonDto> manualLinks
    ) {
        Map<UUID, SharedPersonDto> ordered = new LinkedHashMap<>();
        for (DetectedFaceDto face : faces) {
            if (face.personClusterId() != null) {
                ordered.putIfAbsent(
                        face.personClusterId(),
                        new SharedPersonDto(face.personClusterId(), face.personDisplayName(), null, "DETECTED")
                );
            }
        }
        for (SharedPersonDto link : manualLinks) {
            ordered.putIfAbsent(link.personClusterId(), link);
        }
        return List.copyOf(ordered.values());
    }

    private static ImageDescriptionDto toImageDescriptionDto(ImageDescription desc) {
        return new ImageDescriptionDto(
                desc.getId(),
                desc.getShortCaption(),
                desc.getDescriptionText(),
                desc.getModelName(),
                desc.getProvider(),
                desc.isAiGenerated(),
                desc.getUpdatedAt()
        );
    }

    private static DetectedObjectDto toDetectedObjectDto(DetectedObject d) {
        return new DetectedObjectDto(
                d.getId(),
                d.getLabel(),
                d.getCategory(),
                d.getConfidence(),
                d.getBboxX1(),
                d.getBboxY1(),
                d.getBboxX2(),
                d.getBboxY2(),
                d.getNormX1(),
                d.getNormY1(),
                d.getNormX2(),
                d.getNormY2(),
                d.getImageWidth(),
                d.getImageHeight(),
                d.getModelName()
        );
    }

    private static String normalizeFilter(String filter) {
        String normalized = (filter == null || filter.isBlank())
                ? "ALL"
                : filter.trim().toUpperCase(Locale.ROOT);
        return ALLOWED_FILTERS.contains(normalized) ? normalized : "ALL";
    }

    private static String normalizeObjectLabel(String objectLabel) {
        return (objectLabel != null && !objectLabel.isBlank())
                ? objectLabel.trim().toLowerCase(Locale.ROOT)
                : null;
    }

    private static String normalizeSearchPattern(String search) {
        return (search != null && !search.isBlank())
                ? "%" + search.trim().toLowerCase(Locale.ROOT) + "%"
                : null;
    }

    private MediaFileDto toDto(
            MediaFile file,
            String sourcePath,
            boolean duplicate,
            ImageMetadata im,
            List<DetectedObjectDto> detections,
            ImageDescription description,
            List<DetectedFaceDto> faces,
            List<PersonalNoteDto> notes,
            List<SharedPersonDto> sharedPeople
    ) {
        ImageMetadataDto imDto = im != null ? toImageMetadataDto(file.getId(), im) : null;
        String thumbUrl = (imDto != null && imDto.thumbnailUrl() != null) ? imDto.thumbnailUrl() : null;
        ImageDescriptionDto descDto = description != null ? toImageDescriptionDto(description) : null;

        return new MediaFileDto(
                file.getId(),
                file.getFileName(),
                sourcePath,
                file.getExtension(),
                file.getMediaCategory(),
                file.getMimeType(),
                file.getFileSize(),
                file.getFileCreatedAt(),
                file.getFileModifiedAt(),
                file.getSha256Hash(),
                duplicate,
                im != null && im.getWidth() != null ? im.getWidth() : file.getWidth(),
                im != null && im.getHeight() != null ? im.getHeight() : file.getHeight(),
                im != null && im.getCapturedAt() != null ? im.getCapturedAt() : file.getExifCapturedAt(),
                im != null && im.getGpsLatitude() != null ? im.getGpsLatitude() : file.getGpsLatitude(),
                im != null && im.getGpsLongitude() != null ? im.getGpsLongitude() : file.getGpsLongitude(),
                im != null && im.getCameraMake() != null ? im.getCameraMake() : file.getCameraMake(),
                im != null && im.getCameraModel() != null ? im.getCameraModel() : file.getCameraModel(),
                file.getDurationSeconds(),
                file.getFrameRate(),
                file.getSampleRate(),
                file.getPageCount(),
                file.getProcessingStatus(),
                file.getCreatedAt(),
                thumbUrl,
                imDto,
                file.getObjectDetectionStatus(),
                file.getObjectDetectionModel(),
                file.getObjectDetectionError(),
                file.getObjectDetectedAt(),
                detections != null ? detections : List.of(),
                descDto,
                file.getDescriptionStatus(),
                file.getDescriptionError(),
                file.getDescribedAt(),
                file.getFaceDetectionStatus(),
                file.getFaceDetectionError(),
                file.getFaceDetectedAt(),
                faces != null ? faces : List.of(),
                notes != null ? notes : List.of(),
                sharedPeople != null ? sharedPeople : List.of()
        );
    }

    private ImageMetadataDto toImageMetadataDto(UUID mediaFileId, ImageMetadata im) {
        String thumbnailUrl = "READY".equalsIgnoreCase(im.getThumbnailStatus()) && im.getThumbnailPath() != null
                ? "/images/" + mediaFileId + "/thumbnail"
                : null;

        return new ImageMetadataDto(
                im.getId(),
                im.getWidth(),
                im.getHeight(),
                im.getOrientation(),
                im.getOrientationLabel(),
                im.getCapturedAt(),
                im.getCaptureTimezoneOffset(),
                im.getCameraMake(),
                im.getCameraModel(),
                im.getLensMake(),
                im.getLensModel(),
                im.getIsoSpeed(),
                im.getAperture(),
                im.getShutterSpeed(),
                im.getFocalLengthMm(),
                im.getFlashFired(),
                im.getFlashDescription(),
                im.getWhiteBalance(),
                im.getColorSpace(),
                im.getGpsLatitude(),
                im.getGpsLongitude(),
                im.getGpsAltitude(),
                im.getExifStatus(),
                parseRawTags(im.getExifRawJson()),
                thumbnailUrl,
                im.getThumbnailWidth(),
                im.getThumbnailHeight(),
                im.getThumbnailStatus(),
                im.getProcessingError(),
                im.getExtractedAt()
        );
    }

    private Map<String, String> parseRawTags(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return Map.of();
        }
    }
}
