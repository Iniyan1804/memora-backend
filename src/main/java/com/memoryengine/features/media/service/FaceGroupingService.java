package com.memoryengine.features.media.service;

import com.memoryengine.features.ingestion.metadata.ImageThumbnailService;
import com.memoryengine.features.media.dto.MediaDtos.DetectedFaceDto;
import com.memoryengine.features.media.dto.MediaDtos.FaceDetectionBatchSummaryDto;
import com.memoryengine.features.media.dto.MediaDtos.MergeSuggestionDto;
import com.memoryengine.features.media.dto.MediaDtos.PersonClusterDto;
import com.memoryengine.features.media.dto.MediaDtos.ReclusterSummaryDto;
import com.memoryengine.features.media.entity.DetectedFace;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.entity.MediaPersonLink;
import com.memoryengine.features.media.entity.PersonCluster;
import com.memoryengine.features.media.repository.DetectedFaceRepository;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.repository.MediaPersonLinkRepository;
import com.memoryengine.features.media.repository.PersonClusterRepository;
import com.memoryengine.features.media.repository.SourceMediaLinkRepository;
import org.springframework.beans.factory.annotation.Autowired;
import com.memoryengine.features.media.service.AiVisionClient.AiFaceDetectionResponse;
import com.memoryengine.features.media.service.AiVisionClient.AiFaceItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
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
public class FaceGroupingService {

    private static final Logger log = LoggerFactory.getLogger(FaceGroupingService.class);
    private static final double FACE_MATCH_THRESHOLD = 0.44;
    private static final double AUTO_RECLUSTER_THRESHOLD = 0.40;
    private static final double EXEMPLAR_MIN_FOR_CENTROID_MERGE = 0.37;
    private static final double EXEMPLAR_BEST_THRESHOLD = 0.45;
    private static final double EXEMPLAR_MIN_CENTROID_FOR_BEST = 0.33;
    private static final double EXEMPLAR_TOP3_THRESHOLD = 0.42;
    private static final double EXEMPLAR_MIN_CENTROID_FOR_TOP3 = 0.34;
    private static final double OUTLIER_SELF_SIM_MAX = 0.28;
    private static final double OUTLIER_REASSIGN_MIN = 0.44;
    private static final double SUGGEST_MERGE_MIN = 0.36;
    private static final double CENTROID_MIN_QUALITY = 0.35;
    private static final Set<String> FACE_CATEGORIES = Set.of("IMAGE", "VIDEO");

    public enum FaceDetectionOutcome {
        PROCESSED,
        SKIPPED_UNCHANGED,
        UNAVAILABLE,
        FAILED
    }

    public record SingleFaceDetectionResult(FaceDetectionOutcome outcome, int detectedCount) {
    }

    private final AiVisionClient aiVisionClient;
    private final DetectedFaceRepository detectedFaceRepository;
    private final PersonClusterRepository personClusterRepository;
    private final MediaFileRepository mediaFileRepository;
    private final SourceMediaLinkRepository linkRepository;
    private final MediaPersonLinkRepository personLinkRepository;
    private final ImageThumbnailService thumbnailService;
    private final ObjectMapper objectMapper;

    public FaceGroupingService(
            AiVisionClient aiVisionClient,
            DetectedFaceRepository detectedFaceRepository,
            PersonClusterRepository personClusterRepository,
            MediaFileRepository mediaFileRepository,
            SourceMediaLinkRepository linkRepository,
            ImageThumbnailService thumbnailService,
            ObjectMapper objectMapper
    ) {
        this(
                aiVisionClient,
                detectedFaceRepository,
                personClusterRepository,
                mediaFileRepository,
                linkRepository,
                null,
                thumbnailService,
                objectMapper
        );
    }

    @Autowired
    public FaceGroupingService(
            AiVisionClient aiVisionClient,
            DetectedFaceRepository detectedFaceRepository,
            PersonClusterRepository personClusterRepository,
            MediaFileRepository mediaFileRepository,
            SourceMediaLinkRepository linkRepository,
            MediaPersonLinkRepository personLinkRepository,
            ImageThumbnailService thumbnailService,
            ObjectMapper objectMapper
    ) {
        this.aiVisionClient = aiVisionClient;
        this.detectedFaceRepository = detectedFaceRepository;
        this.personClusterRepository = personClusterRepository;
        this.mediaFileRepository = mediaFileRepository;
        this.linkRepository = linkRepository;
        this.personLinkRepository = personLinkRepository;
        this.thumbnailService = thumbnailService;
        this.objectMapper = objectMapper;
    }

    public boolean isSupportedForFaces(MediaFile file) {
        if (file == null || file.getMediaCategory() == null) {
            return false;
        }
        return FACE_CATEGORIES.contains(file.getMediaCategory().toUpperCase(Locale.ROOT));
    }

    public boolean isAlreadyFaceDetectedForCurrentHash(MediaFile file) {
        if (file == null || file.getId() == null || !isSupportedForFaces(file)) {
            return true;
        }
        return "COMPLETED".equalsIgnoreCase(file.getFaceDetectionStatus())
                && file.getSha256Hash() != null;
    }

    @Transactional
    public SingleFaceDetectionResult detectFacesSingleFile(
            UUID userId,
            UUID mediaFileId,
            byte[] uploadedBytes,
            boolean force
    ) {
        MediaFile file = mediaFileRepository.findByIdAndUserId(mediaFileId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Media file not found"));

        if (!isSupportedForFaces(file)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Face detection only supports image and video files");
        }

        if (!force && isAlreadyFaceDetectedForCurrentHash(file)) {
            int count = detectedFaceRepository.findByMediaFileIdAndUserIdOrderByConfidenceDesc(mediaFileId, userId).size();
            return new SingleFaceDetectionResult(FaceDetectionOutcome.SKIPPED_UNCHANGED, count);
        }

        String category = file.getMediaCategory().toUpperCase(Locale.ROOT);
        byte[] bytes = (uploadedBytes != null && uploadedBytes.length > 0) ? uploadedBytes : null;
        String localFilePath = null;

        if (bytes == null) {
            Path localPath = VisionMediaUtils.resolveReadableLocalPath(file, linkRepository);
            if (localPath == null) {
                return new SingleFaceDetectionResult(FaceDetectionOutcome.UNAVAILABLE, 0);
            }
            if ("VIDEO".equals(category)) {
                localFilePath = localPath.toString();
            } else {
                try {
                    bytes = Files.readAllBytes(localPath);
                } catch (Exception ex) {
                    recordFailure(file, "Unable to read local file for face detection: " + ex.getMessage());
                    return new SingleFaceDetectionResult(FaceDetectionOutcome.FAILED, 0);
                }
            }
        }

        return runFaceDetectionAndCluster(file, category, localFilePath, bytes);
    }

    @Transactional
    public FaceDetectionBatchSummaryDto detectFacesForRegisteredMedia(
            UUID userId,
            UUID sourceId,
            boolean force
    ) {
        List<MediaFile> candidates = sourceId != null
                ? mediaFileRepository.findRegisteredFilesBySourceId(userId, sourceId)
                : mediaFileRepository.findByUserIdOrderByCreatedAtDesc(userId);

        long eligible = 0;
        long processed = 0;
        long skipped = 0;
        long failed = 0;
        long unavailable = 0;
        long detectedFacesTotal = 0;

        for (MediaFile file : candidates) {
            if (!isSupportedForFaces(file)) {
                continue;
            }
            eligible++;

            if (!force && isAlreadyFaceDetectedForCurrentHash(file)) {
                skipped++;
                continue;
            }

            Path localPath = VisionMediaUtils.resolveReadableLocalPath(file, linkRepository);
            if (localPath == null) {
                unavailable++;
                continue;
            }

            String cat = file.getMediaCategory().toUpperCase(Locale.ROOT);
            try {
                SingleFaceDetectionResult res = "VIDEO".equals(cat)
                        ? runFaceDetectionAndCluster(file, cat, localPath.toString(), null)
                        : runFaceDetectionAndCluster(file, cat, null, Files.readAllBytes(localPath));
                switch (res.outcome()) {
                    case PROCESSED -> {
                        processed++;
                        detectedFacesTotal += res.detectedCount();
                    }
                    case SKIPPED_UNCHANGED -> skipped++;
                    case FAILED -> failed++;
                    case UNAVAILABLE -> unavailable++;
                }
            } catch (Exception ex) {
                recordFailure(file, "Unable to read file for face detection: " + ex.getMessage());
                failed++;
            }
        }

        if (processed > 0) {
            reclusterUnverifiedClusters(userId);
        }

        return new FaceDetectionBatchSummaryDto(eligible, processed, skipped, failed, unavailable, detectedFacesTotal);
    }

    @Transactional
    public List<PersonClusterDto> listPeopleClusters(UUID userId, boolean includeHidden) {
        List<PersonCluster> current = personClusterRepository
                .findByUserIdOrderByConfirmedDescFaceCountDescUpdatedAtDesc(userId);
        if (current.size() > 1) {
            reclusterUnverifiedClusters(userId);
        }
        List<PersonCluster> clusters = includeHidden
                ? personClusterRepository.findByUserIdOrderByConfirmedDescFaceCountDescUpdatedAtDesc(userId)
                : personClusterRepository.findByUserIdAndHiddenFalseOrderByConfirmedDescFaceCountDescUpdatedAtDesc(userId);
        return clusters.stream().map(FaceGroupingService::toClusterDto).toList();
    }

    @Transactional
    public PersonClusterDto updatePersonCluster(UUID userId, UUID clusterId, String displayName, Boolean hidden) {
        return updatePersonCluster(userId, clusterId, displayName, null, hidden);
    }

    @Transactional
    public PersonClusterDto updatePersonCluster(
            UUID userId,
            UUID clusterId,
            String displayName,
            String category,
            Boolean hidden
    ) {
        PersonCluster cluster = personClusterRepository.findByIdAndUserId(clusterId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Person cluster not found"));

        if (displayName != null) {
            String sanitized = VisionMediaUtils.sanitize(displayName, 120);
            cluster.setDisplayName(sanitized.isBlank() ? null : sanitized);
            cluster.setConfirmed(!sanitized.isBlank());
        }
        if (category != null) {
            String sanitizedCat = VisionMediaUtils.sanitize(category, 60);
            cluster.setCategory(sanitizedCat.isBlank() ? null : sanitizedCat);
        }
        if (hidden != null) {
            cluster.setHidden(hidden);
        }
        PersonCluster saved = personClusterRepository.save(cluster);
        if (saved.isConfirmed()) {
            reclusterUnverifiedClusters(userId);
        }
        return toClusterDto(saved);
    }

    @Transactional
    public PersonClusterDto mergePersonClusters(UUID userId, UUID sourceClusterId, UUID targetClusterId) {
        if (sourceClusterId.equals(targetClusterId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot merge a person cluster into itself");
        }
        PersonCluster source = personClusterRepository.findByIdAndUserId(sourceClusterId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Source person cluster not found"));
        PersonCluster target = personClusterRepository.findByIdAndUserId(targetClusterId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Target person cluster not found"));

        List<DetectedFace> sourceFaces = detectedFaceRepository.findByPersonClusterIdAndUserIdOrderByQualityScoreDesc(sourceClusterId, userId);
        for (DetectedFace face : sourceFaces) {
            face.setPersonCluster(target);
            face.setUserVerified(true);
        }
        if (!sourceFaces.isEmpty()) {
            detectedFaceRepository.saveAll(sourceFaces);
        }

        if (personLinkRepository != null) {
            List<MediaPersonLink> sourceLinks = personLinkRepository.findByPersonClusterIdAndUserId(sourceClusterId, userId);
            for (MediaPersonLink link : sourceLinks) {
                boolean alreadyLinked = personLinkRepository
                        .findByMediaFileIdAndPersonClusterIdAndUserId(link.getMediaFile().getId(), targetClusterId, userId)
                        .isPresent();
                if (alreadyLinked) {
                    personLinkRepository.delete(link);
                } else {
                    link.setPersonCluster(target);
                    personLinkRepository.save(link);
                }
            }
        }

        if ((target.getDisplayName() == null || target.getDisplayName().isBlank()) && source.getDisplayName() != null) {
            target.setDisplayName(source.getDisplayName());
        }
        if ((target.getCategory() == null || target.getCategory().isBlank()) && source.getCategory() != null) {
            target.setCategory(source.getCategory());
        }
        target.setConfirmed(true);
        target.setHidden(false);

        recomputeClusterStats(target, userId);
        personClusterRepository.delete(source);
        return toClusterDto(target);
    }

    @Transactional
    public PersonClusterDto mergeBatchClusters(UUID userId, List<UUID> sourceClusterIds, UUID targetClusterId) {
        if (targetClusterId == null || sourceClusterIds == null || sourceClusterIds.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Target and at least one source person cluster are required");
        }
        PersonClusterDto latest = null;
        Set<UUID> seen = new LinkedHashSet<>();
        for (UUID sourceId : sourceClusterIds) {
            if (sourceId == null || sourceId.equals(targetClusterId) || !seen.add(sourceId)) {
                continue;
            }
            latest = mergePersonClusters(userId, sourceId, targetClusterId);
        }
        if (latest == null) {
            PersonCluster target = personClusterRepository.findByIdAndUserId(targetClusterId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Target person cluster not found"));
            return toClusterDto(target);
        }
        return latest;
    }

    @Transactional(readOnly = true)
    public List<DetectedFaceDto> listFacesForPerson(UUID userId, UUID clusterId) {
        personClusterRepository.findByIdAndUserId(clusterId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Person cluster not found"));
        return detectedFaceRepository.findByPersonClusterIdAndUserIdOrderByQualityScoreDesc(clusterId, userId)
                .stream()
                .map(FaceGroupingService::toFaceDto)
                .toList();
    }

    @Transactional
    public PersonClusterDto linkPersonToMedia(UUID userId, UUID clusterId, UUID mediaFileId) {
        if (personLinkRepository == null) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Shared memory links unavailable");
        }
        PersonCluster cluster = personClusterRepository.findByIdAndUserId(clusterId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Person cluster not found"));
        MediaFile media = mediaFileRepository.findByIdAndUserId(mediaFileId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Media file not found"));

        boolean exists = personLinkRepository
                .findByMediaFileIdAndPersonClusterIdAndUserId(mediaFileId, clusterId, userId)
                .isPresent();
        if (!exists) {
            MediaPersonLink link = new MediaPersonLink();
            link.setUser(cluster.getUser());
            link.setMediaFile(media);
            link.setPersonCluster(cluster);
            link.setLinkSource("MANUAL");
            personLinkRepository.save(link);
        }

        recomputeClusterStats(cluster, userId);
        return toClusterDto(cluster);
    }

    @Transactional
    public PersonClusterDto unlinkPersonFromMedia(UUID userId, UUID clusterId, UUID mediaFileId) {
        if (personLinkRepository == null) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Shared memory links unavailable");
        }
        PersonCluster cluster = personClusterRepository.findByIdAndUserId(clusterId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Person cluster not found"));
        MediaPersonLink link = personLinkRepository
                .findByMediaFileIdAndPersonClusterIdAndUserId(mediaFileId, clusterId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Shared person link not found"));

        personLinkRepository.delete(link);
        recomputeClusterStats(cluster, userId);
        return toClusterDto(cluster);
    }

    @Transactional
    public ReclusterSummaryDto reclusterUnverifiedClusters(UUID userId) {
        List<PersonCluster> active = new ArrayList<>(
                personClusterRepository.findByUserIdOrderByConfirmedDescFaceCountDescUpdatedAtDesc(userId)
        );
        if (active.size() <= 1) {
            return new ReclusterSummaryDto(0, 0, active.size());
        }

        List<DetectedFace> allFaces = detectedFaceRepository.findByUserId(userId);
        if (allFaces == null) {
            allFaces = List.of();
        }
        Set<String> coOccurringPairs = buildCoOccurringPairKeys(allFaces);
        Map<UUID, List<double[]>> exemplarVectors = buildExemplarVectorsMap(allFaces);
        Map<UUID, List<DetectedFace>> facesByCluster = new HashMap<>();
        for (DetectedFace face : allFaces) {
            if (face.getPersonCluster() != null) {
                facesByCluster.computeIfAbsent(face.getPersonCluster().getId(), ignored -> new ArrayList<>()).add(face);
            }
        }

        int initialCount = active.size();
        long clustersMerged = 0;
        long facesReassigned = 0;
        Set<UUID> retiredIds = new HashSet<>();

        for (int pass = 0; pass < 5; pass++) {
            long passMerged = 0;
            for (int i = 0; i < active.size(); i++) {
                PersonCluster anchor = active.get(i);
                if (retiredIds.contains(anchor.getId()) || anchor.isHidden()) {
                    continue;
                }
                double[] anchorCentroid = parseVectorJson(anchor.getCentroidJson());
                List<double[]> anchorExemplars = exemplarVectors.getOrDefault(anchor.getId(), List.of());
                if (anchorCentroid == null && anchorExemplars.isEmpty()) {
                    continue;
                }

                for (int j = i + 1; j < active.size(); j++) {
                    PersonCluster candidate = active.get(j);
                    if (retiredIds.contains(candidate.getId()) || candidate.isConfirmed() || candidate.isHidden()) {
                        continue;
                    }
                    if (coOccurringPairs.contains(pairKey(anchor.getId(), candidate.getId()))) {
                        continue;
                    }

                    double[] candCentroid = parseVectorJson(candidate.getCentroidJson());
                    List<double[]> candExemplars = exemplarVectors.getOrDefault(candidate.getId(), List.of());
                    if ((candCentroid == null || (anchorCentroid != null && candCentroid.length != anchorCentroid.length))
                            && candExemplars.isEmpty()) {
                        continue;
                    }

                    if (!shouldAutoMergeClusters(anchorCentroid, candCentroid, anchorExemplars, candExemplars)) {
                        continue;
                    }

                    List<DetectedFace> candFaces = facesByCluster.containsKey(candidate.getId())
                            ? facesByCluster.get(candidate.getId())
                            : detectedFaceRepository.findByPersonClusterIdAndUserIdOrderByQualityScoreDesc(candidate.getId(), userId);
                    boolean anyLocked = candFaces.stream().anyMatch(DetectedFace::isUserVerified);
                    if (anyLocked) {
                        continue;
                    }
                    for (DetectedFace face : candFaces) {
                        face.setPersonCluster(anchor);
                    }
                    if (!candFaces.isEmpty()) {
                        detectedFaceRepository.saveAll(candFaces);
                        facesReassigned += candFaces.size();
                        facesByCluster.computeIfAbsent(anchor.getId(), ignored -> new ArrayList<>()).addAll(candFaces);
                    }
                    if (personLinkRepository != null) {
                        for (MediaPersonLink link : personLinkRepository.findByPersonClusterIdAndUserId(candidate.getId(), userId)) {
                            boolean exists = personLinkRepository
                                    .findByMediaFileIdAndPersonClusterIdAndUserId(link.getMediaFile().getId(), anchor.getId(), userId)
                                    .isPresent();
                            if (exists) {
                                personLinkRepository.delete(link);
                            } else {
                                link.setPersonCluster(anchor);
                                personLinkRepository.save(link);
                            }
                        }
                    }

                    transferCoOccurrences(coOccurringPairs, candidate.getId(), anchor.getId());
                    List<double[]> mergedExemplars = new ArrayList<>(anchorExemplars);
                    mergedExemplars.addAll(candExemplars);
                    exemplarVectors.put(anchor.getId(), mergedExemplars.size() > 25 ? mergedExemplars.subList(0, 25) : mergedExemplars);

                    personClusterRepository.delete(candidate);
                    retiredIds.add(candidate.getId());
                    clustersMerged++;
                    passMerged++;
                    recomputeClusterStats(anchor, userId);
                    anchorCentroid = parseVectorJson(anchor.getCentroidJson());
                    anchorExemplars = exemplarVectors.getOrDefault(anchor.getId(), List.of());
                }
            }
            if (passMerged == 0) {
                break;
            }
        }

        facesReassigned += rebalanceOutlierFaces(active, retiredIds, facesByCluster, coOccurringPairs, exemplarVectors, userId);
        long pruned = pruneNoisySingleFrameStrays(active, retiredIds, facesByCluster, userId);
        long remaining = Math.max(0, initialCount - clustersMerged - pruned);
        return new ReclusterSummaryDto(clustersMerged + pruned, facesReassigned, remaining);
    }

    @Transactional(readOnly = true)
    public List<MergeSuggestionDto> findMergeSuggestions(UUID userId) {
        List<PersonCluster> clusters = personClusterRepository
                .findByUserIdAndHiddenFalseOrderByConfirmedDescFaceCountDescUpdatedAtDesc(userId);
        List<MergeSuggestionDto> suggestions = new ArrayList<>();
        for (int i = 0; i < clusters.size(); i++) {
            PersonCluster a = clusters.get(i);
            double[] va = parseVectorJson(a.getCentroidJson());
            if (va == null || a.getFaceCount() == 0) continue;

            for (int j = i + 1; j < clusters.size(); j++) {
                PersonCluster b = clusters.get(j);
                double[] vb = parseVectorJson(b.getCentroidJson());
                if (vb == null || vb.length != va.length || b.getFaceCount() == 0) continue;
                double sim = cosineSimilarity(va, vb);
                if (sim >= SUGGEST_MERGE_MIN && sim < AUTO_RECLUSTER_THRESHOLD) {
                    suggestions.add(new MergeSuggestionDto(
                            toClusterDto(b),
                            toClusterDto(a),
                            Math.round(sim * 1000.0) / 1000.0
                    ));
                }
            }
        }
        suggestions.sort(Comparator.comparingDouble(MergeSuggestionDto::similarityScore).reversed());
        return suggestions.size() > 24 ? suggestions.subList(0, 24) : suggestions;
    }

    @Transactional
    public DetectedFaceDto reassignFace(UUID userId, UUID faceId, UUID targetClusterId) {
        DetectedFace face = detectedFaceRepository.findByIdAndUserId(faceId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Detected face not found"));

        PersonCluster previousCluster = face.getPersonCluster();
        PersonCluster nextCluster;
        if (targetClusterId != null) {
            nextCluster = personClusterRepository.findByIdAndUserId(targetClusterId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Target person cluster not found"));
        } else {
            nextCluster = new PersonCluster();
            nextCluster.setUser(face.getUser());
            nextCluster.setConfirmed(false);
            nextCluster.setHidden(false);
            nextCluster = personClusterRepository.save(nextCluster);
        }

        face.setPersonCluster(nextCluster);
        face.setUserVerified(true);
        DetectedFace savedFace = detectedFaceRepository.save(face);

        recomputeClusterStats(nextCluster, userId);
        if (previousCluster != null && !previousCluster.getId().equals(nextCluster.getId())) {
            recomputeClusterStats(previousCluster, userId);
        }

        return toFaceDto(savedFace);
    }

    @Transactional(readOnly = true)
    public byte[] loadFaceThumbnailBytes(UUID userId, UUID faceId) {
        DetectedFace face = detectedFaceRepository.findByIdAndUserId(faceId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Face thumbnail not found"));
        if (face.getFaceThumbnailPath() == null || thumbnailService == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Face thumbnail not available");
        }
        try {
            byte[] bytes = thumbnailService.loadThumbnailBytes(face.getFaceThumbnailPath());
            if (bytes == null || bytes.length == 0) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Face thumbnail missing");
            }
            return bytes;
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unable to read face thumbnail");
        }
    }

    private SingleFaceDetectionResult runFaceDetectionAndCluster(
            MediaFile file,
            String category,
            String localFilePath,
            byte[] bytes
    ) {
        try {
            AiFaceDetectionResponse response = "VIDEO".equals(category)
                    ? aiVisionClient.detectVideoFaces(file.getFileName(), file.getMimeType(), localFilePath, bytes)
                    : aiVisionClient.detectFaces(file.getFileName(), file.getMimeType(), bytes);

            List<DetectedFace> existingFaces = detectedFaceRepository
                    .findByMediaFileIdAndUserIdOrderByConfidenceDesc(file.getId(), file.getUser().getId());
            boolean hasVerifiedManualFaces = existingFaces.stream().anyMatch(DetectedFace::isUserVerified);

            if (!hasVerifiedManualFaces) {
                Set<UUID> touchedClusterIds = new LinkedHashSet<>();
                for (DetectedFace old : existingFaces) {
                    if (old.getPersonCluster() != null) {
                        touchedClusterIds.add(old.getPersonCluster().getId());
                    }
                }
                if (!existingFaces.isEmpty()) {
                    detectedFaceRepository.deleteAll(existingFaces);
                    detectedFaceRepository.flush();
                }

                List<PersonCluster> activeClusters = personClusterRepository
                        .findByUserIdOrderByConfirmedDescFaceCountDescUpdatedAtDesc(file.getUser().getId());
                List<DetectedFace> userFaces = detectedFaceRepository.findByUserId(file.getUser().getId());
                Map<UUID, List<double[]>> exemplarVectors = buildExemplarVectorsMap(userFaces != null ? userFaces : List.of());

                int added = 0;
                Map<String, Set<UUID>> assignedPerFrame = new HashMap<>();
                List<AiFaceItem> items = response.faces() != null ? response.faces() : List.of();
                for (AiFaceItem item : items) {
                    if (item.embedding() == null || item.embedding().isEmpty()) {
                        continue;
                    }
                    double[] emb = toDoubleArray(item.embedding());
                    normalizeInPlace(emb);

                    String frameKey = frameKey(file.getId(), item.frameTimeSeconds());
                    Set<UUID> sameFrameClusters = assignedPerFrame.computeIfAbsent(frameKey, ignored -> new HashSet<>());
                    PersonCluster matched = findBestMatchingCluster(emb, activeClusters, exemplarVectors, sameFrameClusters);
                    if (matched == null) {
                        if (isNoisySingleFrameStray(category, item.qualityScore(), item.confidence(), item.normX1(), item.normY1(), item.normX2(), item.normY2())) {
                            continue;
                        }
                        matched = new PersonCluster();
                        matched.setUser(file.getUser());
                        matched.setCentroidJson(writeVectorJson(emb));
                        matched.setFaceCount(0);
                        matched.setConfirmed(false);
                        matched.setHidden(false);
                        matched = personClusterRepository.save(matched);
                        activeClusters.add(matched);
                    }
                    sameFrameClusters.add(matched.getId());
                    exemplarVectors.computeIfAbsent(matched.getId(), ignored -> new ArrayList<>()).add(emb);

                    DetectedFace face = new DetectedFace();
                    face.setMediaFile(file);
                    face.setUser(file.getUser());
                    face.setPersonCluster(matched);
                    face.setBboxX1(item.bboxX1());
                    face.setBboxY1(item.bboxY1());
                    face.setBboxX2(item.bboxX2());
                    face.setBboxY2(item.bboxY2());
                    face.setNormX1(clamp01(item.normX1()));
                    face.setNormY1(clamp01(item.normY1()));
                    face.setNormX2(clamp01(item.normX2()));
                    face.setNormY2(clamp01(item.normY2()));
                    face.setConfidence(item.confidence());
                    face.setQualityScore(item.qualityScore());
                    face.setEmbeddingJson(writeVectorJson(emb));
                    face.setFrameTimeSeconds(item.frameTimeSeconds());
                    face.setModelName(VisionMediaUtils.sanitize(
                            response.modelName() != null && !response.modelName().isBlank()
                                    ? response.modelName()
                                    : "buffalo_l",
                            80
                    ));
                    face.setDetectedSha256(file.getSha256Hash());
                    face.setUserVerified(false);
                    face = detectedFaceRepository.save(face);

                    if (thumbnailService != null && item.cropJpegBase64() != null && !item.cropJpegBase64().isBlank()) {
                        try {
                            String relPath = thumbnailService.saveFaceCropJpeg(file.getUser().getId(), face.getId(), item.cropJpegBase64());
                            face.setFaceThumbnailPath(relPath);
                            detectedFaceRepository.save(face);
                        } catch (IOException thumbEx) {
                            log.debug("Failed saving face crop for {}: {}", face.getId(), thumbEx.getMessage());
                        }
                    }

                    touchedClusterIds.add(matched.getId());
                    added++;
                }

                for (UUID cid : touchedClusterIds) {
                    personClusterRepository.findByIdAndUserId(cid, file.getUser().getId())
                            .ifPresent(c -> recomputeClusterStats(c, file.getUser().getId()));
                }

                file.setFaceDetectionStatus("COMPLETED");
                file.setFaceDetectionError(null);
                file.setFaceDetectedAt(Instant.now());
                mediaFileRepository.save(file);
                return new SingleFaceDetectionResult(FaceDetectionOutcome.PROCESSED, added);
            }

            file.setFaceDetectionStatus("COMPLETED");
            file.setFaceDetectionError(null);
            file.setFaceDetectedAt(Instant.now());
            mediaFileRepository.save(file);
            return new SingleFaceDetectionResult(FaceDetectionOutcome.PROCESSED, existingFaces.size());
        } catch (Exception ex) {
            log.warn("Face detection failed for {}: {}", file.getFileName(), ex.getMessage());
            recordFailure(file, ex.getMessage());
            return new SingleFaceDetectionResult(FaceDetectionOutcome.FAILED, 0);
        }
    }

    private PersonCluster findBestMatchingCluster(
            double[] targetEmb,
            List<PersonCluster> clusters,
            Map<UUID, List<double[]>> exemplarVectors,
            Set<UUID> excludedClusterIds
    ) {
        PersonCluster best = null;
        double bestScore = FACE_MATCH_THRESHOLD;
        for (PersonCluster candidate : clusters) {
            if (excludedClusterIds != null && excludedClusterIds.contains(candidate.getId())) {
                continue;
            }
            double[] centroid = parseVectorJson(candidate.getCentroidJson());
            double centroidSim = (centroid != null && centroid.length == targetEmb.length)
                    ? cosineSimilarity(targetEmb, centroid)
                    : -1.0;

            double bestExemplarSim = -1.0;
            for (double[] ex : exemplarVectors.getOrDefault(candidate.getId(), List.of())) {
                if (ex.length == targetEmb.length) {
                    bestExemplarSim = Math.max(bestExemplarSim, cosineSimilarity(targetEmb, ex));
                }
            }

            double combined = Math.max(centroidSim, bestExemplarSim * 0.96);
            if (combined >= FACE_MATCH_THRESHOLD &&
                    (combined > bestScore || (Math.abs(combined - bestScore) < 0.02 && candidate.isConfirmed()))) {
                best = candidate;
                bestScore = combined;
            }
        }
        return best;
    }

    private boolean shouldAutoMergeClusters(
            double[] anchorCentroid,
            double[] candCentroid,
            List<double[]> anchorExemplars,
            List<double[]> candExemplars
    ) {
        double centroidSim = (anchorCentroid != null && candCentroid != null && anchorCentroid.length == candCentroid.length)
                ? cosineSimilarity(anchorCentroid, candCentroid)
                : 0.0;

        List<double[]> left = !anchorExemplars.isEmpty()
                ? anchorExemplars
                : (anchorCentroid != null ? List.of(anchorCentroid) : List.of());
        List<double[]> right = !candExemplars.isEmpty()
                ? candExemplars
                : (candCentroid != null ? List.of(candCentroid) : List.of());
        if (left.isEmpty() || right.isEmpty()) {
            return centroidSim >= AUTO_RECLUSTER_THRESHOLD;
        }

        List<Double> sims = new ArrayList<>();
        double bestExemplar = 0.0;
        for (double[] a : left) {
            for (double[] b : right) {
                if (a.length == b.length) {
                    double s = cosineSimilarity(a, b);
                    sims.add(s);
                    if (s > bestExemplar) {
                        bestExemplar = s;
                    }
                }
            }
        }
        if (centroidSim >= AUTO_RECLUSTER_THRESHOLD && bestExemplar >= EXEMPLAR_MIN_FOR_CENTROID_MERGE) {
            return true;
        }
        if (bestExemplar >= EXEMPLAR_BEST_THRESHOLD && centroidSim >= EXEMPLAR_MIN_CENTROID_FOR_BEST) {
            return true;
        }
        if (sims.isEmpty()) {
            return false;
        }
        sims.sort(Comparator.reverseOrder());
        int topCount = Math.min(3, sims.size());
        double topSum = 0.0;
        for (int i = 0; i < topCount; i++) {
            topSum += sims.get(i);
        }
        double top3Avg = topSum / topCount;
        return top3Avg >= EXEMPLAR_TOP3_THRESHOLD && centroidSim >= EXEMPLAR_MIN_CENTROID_FOR_TOP3;
    }

    private long rebalanceOutlierFaces(
            List<PersonCluster> active,
            Set<UUID> retiredIds,
            Map<UUID, List<DetectedFace>> facesByCluster,
            Set<String> coOccurringPairs,
            Map<UUID, List<double[]>> exemplarVectors,
            UUID userId
    ) {
        long moved = 0;
        List<PersonCluster> liveAnchors = active.stream()
                .filter(c -> !retiredIds.contains(c.getId()) && !c.isHidden())
                .toList();
        if (liveAnchors.size() < 2) {
            return 0;
        }
        Set<UUID> dirtyClusterIds = new HashSet<>();
        for (PersonCluster cluster : liveAnchors) {
            List<DetectedFace> faces = facesByCluster.getOrDefault(cluster.getId(), List.of());
            if (faces.size() < 3) {
                continue;
            }
            double[] ownCentroid = parseVectorJson(cluster.getCentroidJson());
            if (ownCentroid == null) {
                continue;
            }
            for (DetectedFace face : new ArrayList<>(faces)) {
                if (face.isUserVerified()) {
                    continue;
                }
                double[] v = parseVectorJson(face.getEmbeddingJson());
                if (v == null || v.length != ownCentroid.length) {
                    continue;
                }
                normalizeInPlace(v);
                double ownSim = cosineSimilarity(ownCentroid, v);
                if (ownSim >= OUTLIER_SELF_SIM_MAX) {
                    continue;
                }
                PersonCluster bestTarget = null;
                double bestScore = OUTLIER_REASSIGN_MIN;
                for (PersonCluster target : liveAnchors) {
                    if (target.getId().equals(cluster.getId())) {
                        continue;
                    }
                    if (coOccurringPairs.contains(pairKey(cluster.getId(), target.getId()))) {
                        continue;
                    }
                    double[] tCent = parseVectorJson(target.getCentroidJson());
                    double score = (tCent != null && tCent.length == v.length) ? cosineSimilarity(tCent, v) : 0.0;
                    for (double[] ex : exemplarVectors.getOrDefault(target.getId(), List.of())) {
                        if (ex.length == v.length) {
                            score = Math.max(score, cosineSimilarity(ex, v));
                        }
                    }
                    if (score >= bestScore && score >= ownSim + 0.12) {
                        bestScore = score;
                        bestTarget = target;
                    }
                }
                if (bestTarget != null) {
                    face.setPersonCluster(bestTarget);
                    detectedFaceRepository.save(face);
                    facesByCluster.getOrDefault(cluster.getId(), List.of()).remove(face);
                    facesByCluster.computeIfAbsent(bestTarget.getId(), ignored -> new ArrayList<>()).add(face);
                    dirtyClusterIds.add(cluster.getId());
                    dirtyClusterIds.add(bestTarget.getId());
                    moved++;
                }
            }
        }
        for (UUID cid : dirtyClusterIds) {
            personClusterRepository.findByIdAndUserId(cid, userId).ifPresent(c -> recomputeClusterStats(c, userId));
        }
        return moved;
    }

    private long pruneNoisySingleFrameStrays(
            List<PersonCluster> active,
            Set<UUID> retiredIds,
            Map<UUID, List<DetectedFace>> facesByCluster,
            UUID userId
    ) {
        long pruned = 0;
        for (PersonCluster cluster : active) {
            if (retiredIds.contains(cluster.getId()) || cluster.isConfirmed() || cluster.isHidden()) {
                continue;
            }
            if (cluster.getFaceCount() > 1) {
                continue;
            }
            List<DetectedFace> faces = facesByCluster.containsKey(cluster.getId())
                    ? facesByCluster.get(cluster.getId())
                    : detectedFaceRepository.findByPersonClusterIdAndUserIdOrderByQualityScoreDesc(cluster.getId(), userId);
            if (faces.size() != 1) {
                continue;
            }
            if (personLinkRepository != null && !personLinkRepository.findByPersonClusterIdAndUserId(cluster.getId(), userId).isEmpty()) {
                continue;
            }
            DetectedFace face = faces.get(0);
            if (face.isUserVerified() || face.getMediaFile() == null) {
                continue;
            }
            String category = face.getMediaFile().getMediaCategory();
            if (isNoisySingleFrameStray(category, face.getQualityScore(), face.getConfidence(), face.getNormX1(), face.getNormY1(), face.getNormX2(), face.getNormY2())) {
                detectedFaceRepository.delete(face);
                personClusterRepository.delete(cluster);
                retiredIds.add(cluster.getId());
                pruned++;
            }
        }
        return pruned;
    }

    private static boolean isNoisySingleFrameStray(
            String category,
            double qualityScore,
            double confidence,
            double normX1,
            double normY1,
            double normX2,
            double normY2
    ) {
        double area = Math.max(0.0, normX2 - normX1) * Math.max(0.0, normY2 - normY1);
        if (area <= 0.0) {
            return false;
        }
        if ("VIDEO".equalsIgnoreCase(category)) {
            return qualityScore < 0.50 || confidence < 0.80 || area < 0.012;
        }
        return qualityScore < 0.32 || confidence < 0.72 || area < 0.005;
    }

    private Map<UUID, List<double[]>> buildExemplarVectorsMap(List<DetectedFace> allFaces) {
        Map<UUID, List<DetectedFace>> grouped = new HashMap<>();
        for (DetectedFace face : allFaces) {
            if (face.getPersonCluster() != null && face.getPersonCluster().getId() != null) {
                grouped.computeIfAbsent(face.getPersonCluster().getId(), ignored -> new ArrayList<>()).add(face);
            }
        }
        Map<UUID, List<double[]>> out = new HashMap<>();
        for (Map.Entry<UUID, List<DetectedFace>> entry : grouped.entrySet()) {
            entry.getValue().sort((a, b) -> {
                if (a.isUserVerified() != b.isUserVerified()) {
                    return a.isUserVerified() ? -1 : 1;
                }
                double sa = 0.6 * a.getQualityScore() + 0.4 * a.getConfidence();
                double sb = 0.6 * b.getQualityScore() + 0.4 * b.getConfidence();
                return Double.compare(sb, sa);
            });
            List<double[]> vecs = new ArrayList<>();
            for (DetectedFace face : entry.getValue()) {
                if (vecs.size() >= 25) {
                    break;
                }
                double[] v = parseVectorJson(face.getEmbeddingJson());
                if (v != null && v.length > 0) {
                    normalizeInPlace(v);
                    if (vecs.size() < 8) {
                        vecs.add(v);
                    } else {
                        double maxExistingSim = 0.0;
                        for (double[] existing : vecs) {
                            if (existing.length == v.length) {
                                maxExistingSim = Math.max(maxExistingSim, cosineSimilarity(v, existing));
                            }
                        }
                        if (maxExistingSim < 0.88) {
                            vecs.add(v);
                        }
                    }
                }
            }
            out.put(entry.getKey(), vecs);
        }
        return out;
    }

    private Set<String> buildCoOccurringPairKeys(List<DetectedFace> allFaces) {
        Map<String, Set<UUID>> byFrame = new HashMap<>();
        for (DetectedFace face : allFaces) {
            if (face.getMediaFile() == null || face.getPersonCluster() == null || face.getPersonCluster().getId() == null) {
                continue;
            }
            String key = frameKey(face.getMediaFile().getId(), face.getFrameTimeSeconds());
            byFrame.computeIfAbsent(key, ignored -> new HashSet<>()).add(face.getPersonCluster().getId());
        }
        Set<String> blocked = new HashSet<>();
        for (Set<UUID> clustersInFrame : byFrame.values()) {
            if (clustersInFrame.size() < 2) {
                continue;
            }
            List<UUID> list = new ArrayList<>(clustersInFrame);
            for (int i = 0; i < list.size(); i++) {
                for (int j = i + 1; j < list.size(); j++) {
                    blocked.add(pairKey(list.get(i), list.get(j)));
                }
            }
        }
        return blocked;
    }

    private static void transferCoOccurrences(Set<String> coOccurringPairs, UUID fromClusterId, UUID toClusterId) {
        String fromStr = fromClusterId.toString();
        List<String> matches = new ArrayList<>();
        for (String key : coOccurringPairs) {
            if (key.contains(fromStr)) {
                matches.add(key);
            }
        }
        for (String key : matches) {
            coOccurringPairs.remove(key);
            String[] parts = key.split("\\|");
            if (parts.length == 2) {
                UUID other = UUID.fromString(parts[0]).equals(fromClusterId)
                        ? UUID.fromString(parts[1])
                        : UUID.fromString(parts[0]);
                if (!other.equals(toClusterId)) {
                    coOccurringPairs.add(pairKey(toClusterId, other));
                }
            }
        }
    }

    private static String frameKey(UUID mediaFileId, Double frameTimeSeconds) {
        String timeBucket = frameTimeSeconds == null ? "img" : String.valueOf(Math.round(frameTimeSeconds * 10.0));
        return mediaFileId + "|" + timeBucket;
    }

    private static String pairKey(UUID a, UUID b) {
        return a.compareTo(b) <= 0 ? a + "|" + b : b + "|" + a;
    }

    private void recomputeClusterStats(PersonCluster cluster, UUID userId) {
        List<DetectedFace> faces = detectedFaceRepository
                .findByPersonClusterIdAndUserIdOrderByQualityScoreDesc(cluster.getId(), userId);
        List<MediaPersonLink> manualLinks = personLinkRepository != null
                ? personLinkRepository.findByPersonClusterIdAndUserId(cluster.getId(), userId)
                : List.of();

        if (faces.isEmpty() && manualLinks.isEmpty()) {
            if (!cluster.isConfirmed()) {
                personClusterRepository.delete(cluster);
                return;
            }
            cluster.setFaceCount(0);
            cluster.setCoverFaceId(null);
            personClusterRepository.save(cluster);
            return;
        }

        Set<UUID> distinctMediaIds = new LinkedHashSet<>();
        for (DetectedFace face : faces) {
            distinctMediaIds.add(face.getMediaFile().getId());
        }
        for (MediaPersonLink link : manualLinks) {
            distinctMediaIds.add(link.getMediaFile().getId());
        }
        int count = Math.max(faces.size(), distinctMediaIds.size());

        UUID bestCover = faces.isEmpty()
                ? null
                : faces.stream()
                        .filter(f -> f.getFaceThumbnailPath() != null)
                        .max(Comparator.comparingDouble(DetectedFace::getQualityScore))
                        .map(DetectedFace::getId)
                        .orElse(faces.get(0).getId());

        List<DetectedFace> centroidFaces = faces.stream()
                .filter(f -> f.getQualityScore() >= CENTROID_MIN_QUALITY)
                .toList();
        if (centroidFaces.isEmpty()) {
            centroidFaces = faces;
        }

        double[] sum = null;
        for (DetectedFace face : centroidFaces) {
            double[] v = parseVectorJson(face.getEmbeddingJson());
            if (v == null || v.length == 0) continue;
            if (sum == null) {
                sum = new double[v.length];
            }
            double weight = Math.max(0.15, face.getQualityScore());
            if (v.length == sum.length) {
                for (int i = 0; i < sum.length; i++) {
                    sum[i] += weight * v[i];
                }
            }
        }
        if (sum != null) {
            normalizeInPlace(sum);
            // Two-pass outlier-resistant prototype: filter extreme outlier embeddings in large clusters
            if (centroidFaces.size() >= 6) {
                double[] refined = new double[sum.length];
                boolean anyKept = false;
                for (DetectedFace face : centroidFaces) {
                    double[] v = parseVectorJson(face.getEmbeddingJson());
                    if (v == null || v.length != sum.length) continue;
                    normalizeInPlace(v);
                    if (face.isUserVerified() || cosineSimilarity(sum, v) >= 0.30) {
                        double weight = Math.max(0.15, face.getQualityScore());
                        for (int i = 0; i < refined.length; i++) {
                            refined[i] += weight * v[i];
                        }
                        anyKept = true;
                    }
                }
                if (anyKept) {
                    normalizeInPlace(refined);
                    sum = refined;
                }
            }
            cluster.setCentroidJson(writeVectorJson(sum));
        }
        cluster.setFaceCount(count);
        cluster.setCoverFaceId(bestCover);
        personClusterRepository.save(cluster);
    }

    private void recordFailure(MediaFile file, String message) {
        file.setFaceDetectionStatus("FAILED");
        file.setFaceDetectionError(VisionMediaUtils.sanitize(message, 1000));
        file.setFaceDetectedAt(Instant.now());
        mediaFileRepository.save(file);
    }

    public static PersonClusterDto toClusterDto(PersonCluster c) {
        String coverUrl = c.getCoverFaceId() != null ? "/people/faces/" + c.getCoverFaceId() + "/thumbnail" : null;
        return new PersonClusterDto(
                c.getId(),
                c.getDisplayName(),
                c.getCategory(),
                c.getCoverFaceId(),
                coverUrl,
                c.getFaceCount(),
                c.isConfirmed(),
                c.isHidden(),
                c.getUpdatedAt()
        );
    }

    public static DetectedFaceDto toFaceDto(DetectedFace f) {
        UUID clusterId = f.getPersonCluster() != null ? f.getPersonCluster().getId() : null;
        String personName = f.getPersonCluster() != null ? f.getPersonCluster().getDisplayName() : null;
        String thumbUrl = f.getFaceThumbnailPath() != null ? "/people/faces/" + f.getId() + "/thumbnail" : null;
        return new DetectedFaceDto(
                f.getId(),
                f.getMediaFile().getId(),
                clusterId,
                personName,
                f.getBboxX1(),
                f.getBboxY1(),
                f.getBboxX2(),
                f.getBboxY2(),
                f.getNormX1(),
                f.getNormY1(),
                f.getNormX2(),
                f.getNormY2(),
                f.getConfidence(),
                f.getQualityScore(),
                thumbUrl,
                f.getFrameTimeSeconds(),
                f.isUserVerified()
        );
    }

    private double[] parseVectorJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            List<Double> list = objectMapper.readValue(json, new TypeReference<>() {});
            return toDoubleArray(list);
        } catch (Exception ex) {
            return null;
        }
    }

    private String writeVectorJson(double[] vec) {
        try {
            List<Double> list = new ArrayList<>(vec.length);
            for (double v : vec) {
                list.add(v);
            }
            return objectMapper.writeValueAsString(list);
        } catch (Exception ex) {
            return "[]";
        }
    }

    private static double[] toDoubleArray(List<Double> values) {
        double[] out = new double[values.size()];
        for (int i = 0; i < values.size(); i++) {
            out[i] = values.get(i) != null ? values.get(i) : 0.0;
        }
        return out;
    }

    private static void normalizeInPlace(double[] vec) {
        double normSq = 0.0;
        for (double v : vec) {
            normSq += v * v;
        }
        double norm = Math.sqrt(normSq);
        if (norm > 0.0) {
            for (int i = 0; i < vec.length; i++) {
                vec[i] /= norm;
            }
        }
    }

    private static double cosineSimilarity(double[] a, double[] b) {
        double dot = 0.0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
        }
        return dot;
    }

    private static double clamp01(double v) {
        if (!Double.isFinite(v)) return 0.0;
        return Math.max(0.0, Math.min(1.0, v));
    }
}
