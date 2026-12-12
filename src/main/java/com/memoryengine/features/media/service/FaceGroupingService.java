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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
public class FaceGroupingService {

    private static final Logger log = LoggerFactory.getLogger(FaceGroupingService.class);
    private static final double FACE_MATCH_THRESHOLD = 0.50;
    private static final double AUTO_RECLUSTER_THRESHOLD = 0.54;
    private static final double SUGGEST_MERGE_MIN = 0.42;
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

        return new FaceDetectionBatchSummaryDto(eligible, processed, skipped, failed, unavailable, detectedFacesTotal);
    }

    @Transactional(readOnly = true)
    public List<PersonClusterDto> listPeopleClusters(UUID userId, boolean includeHidden) {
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
        List<PersonCluster> clusters = new ArrayList<>(
                personClusterRepository.findByUserIdOrderByConfirmedDescFaceCountDescUpdatedAtDesc(userId)
        );
        for (PersonCluster cluster : clusters) {
            recomputeClusterStats(cluster, userId);
        }

        List<PersonCluster> active = personClusterRepository
                .findByUserIdOrderByConfirmedDescFaceCountDescUpdatedAtDesc(userId);
        long clustersMerged = 0;
        long facesReassigned = 0;
        Set<UUID> retiredIds = new java.util.HashSet<>();

        for (int i = 0; i < active.size(); i++) {
            PersonCluster anchor = active.get(i);
            if (retiredIds.contains(anchor.getId()) || anchor.isHidden()) {
                continue;
            }
            double[] anchorCentroid = parseVectorJson(anchor.getCentroidJson());
            if (anchorCentroid == null) {
                continue;
            }

            for (int j = i + 1; j < active.size(); j++) {
                PersonCluster candidate = active.get(j);
                if (retiredIds.contains(candidate.getId()) || candidate.isConfirmed() || candidate.isHidden()) {
                    continue;
                }
                double[] candCentroid = parseVectorJson(candidate.getCentroidJson());
                if (candCentroid == null || candCentroid.length != anchorCentroid.length) {
                    continue;
                }
                double sim = cosineSimilarity(anchorCentroid, candCentroid);
                if (sim >= AUTO_RECLUSTER_THRESHOLD) {
                    List<DetectedFace> candFaces = detectedFaceRepository
                            .findByPersonClusterIdAndUserIdOrderByQualityScoreDesc(candidate.getId(), userId);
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
                    personClusterRepository.delete(candidate);
                    retiredIds.add(candidate.getId());
                    clustersMerged++;
                    recomputeClusterStats(anchor, userId);
                    anchorCentroid = parseVectorJson(anchor.getCentroidJson());
                }
            }
        }

        long remaining = Math.max(0, active.size() - clustersMerged);
        return new ReclusterSummaryDto(clustersMerged, facesReassigned, remaining);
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
        return suggestions.size() > 8 ? suggestions.subList(0, 8) : suggestions;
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

                int added = 0;
                List<AiFaceItem> items = response.faces() != null ? response.faces() : List.of();
                for (AiFaceItem item : items) {
                    if (item.embedding() == null || item.embedding().isEmpty()) {
                        continue;
                    }
                    double[] emb = toDoubleArray(item.embedding());
                    normalizeInPlace(emb);

                    PersonCluster matched = findBestMatchingCluster(emb, activeClusters);
                    if (matched == null) {
                        matched = new PersonCluster();
                        matched.setUser(file.getUser());
                        matched.setCentroidJson(writeVectorJson(emb));
                        matched.setFaceCount(0);
                        matched.setConfirmed(false);
                        matched.setHidden(false);
                        matched = personClusterRepository.save(matched);
                        activeClusters.add(matched);
                    }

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

    private PersonCluster findBestMatchingCluster(double[] targetEmb, List<PersonCluster> clusters) {
        PersonCluster best = null;
        double bestScore = FACE_MATCH_THRESHOLD;
        for (PersonCluster candidate : clusters) {
            double[] centroid = parseVectorJson(candidate.getCentroidJson());
            if (centroid == null || centroid.length != targetEmb.length) {
                continue;
            }
            double sim = cosineSimilarity(targetEmb, centroid);
            if (sim > bestScore || (Math.abs(sim - bestScore) < 0.02 && candidate.isConfirmed())) {
                if (sim >= FACE_MATCH_THRESHOLD) {
                    best = candidate;
                    bestScore = sim;
                }
            }
        }
        return best;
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
