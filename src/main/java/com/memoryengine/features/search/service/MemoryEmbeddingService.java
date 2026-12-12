package com.memoryengine.features.search.service;

import com.memoryengine.features.media.dto.MediaDtos.DetectedFaceDto;
import com.memoryengine.features.media.dto.MediaDtos.DetectedObjectDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;
import com.memoryengine.features.media.dto.MediaDtos.PersonalNoteDto;
import com.memoryengine.features.media.dto.MediaDtos.SharedPersonDto;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.service.AiVisionClient;
import com.memoryengine.features.media.service.AiVisionClient.AiEmbeddingResponse;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.search.dto.SearchDtos.EmbeddingReindexSummaryDto;
import com.memoryengine.features.search.dto.SearchDtos.SemanticSearchHitDto;
import com.memoryengine.features.search.dto.SearchDtos.SemanticSearchResponseDto;
import com.memoryengine.features.search.model.MediaEmbedding;
import com.memoryengine.features.search.repository.MediaEmbeddingRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class MemoryEmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(MemoryEmbeddingService.class);
    private static final int EMBED_BATCH_SIZE = 16;

    private record PendingEmbeddingItem(
            MediaFile entity,
            MediaEmbedding existing,
            String sourceText,
            String contentHash
    ) {
    }

    private record ScoredHit(
            MediaFileDto dto,
            double score,
            String snippet
    ) {
    }

    private final MediaFileRepository mediaFileRepository;
    private final MediaEmbeddingRepository embeddingRepository;
    private final MediaQueryService mediaQueryService;
    private final AiVisionClient aiVisionClient;
    private final ObjectMapper objectMapper;

    public MemoryEmbeddingService(
            MediaFileRepository mediaFileRepository,
            MediaEmbeddingRepository embeddingRepository,
            MediaQueryService mediaQueryService,
            AiVisionClient aiVisionClient,
            ObjectMapper objectMapper
    ) {
        this.mediaFileRepository = mediaFileRepository;
        this.embeddingRepository = embeddingRepository;
        this.mediaQueryService = mediaQueryService;
        this.aiVisionClient = aiVisionClient;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public EmbeddingReindexSummaryDto reindexUserEmbeddings(UUID userId, boolean force) {
        List<MediaFile> files = mediaFileRepository.findByUserIdOrderByCreatedAtDesc(userId);
        if (files.isEmpty()) {
            return new EmbeddingReindexSummaryDto(0, 0, 0, 0, 0, "BAAI/bge-m3");
        }

        Map<UUID, MediaFileDto> dtoMap = mediaQueryService.hydrateMediaFileMap(userId, files);
        Map<UUID, MediaEmbedding> existingMap = new HashMap<>();
        for (MediaEmbedding emb : embeddingRepository.findByUserId(userId)) {
            existingMap.put(emb.getMediaFile().getId(), emb);
        }

        List<PendingEmbeddingItem> pending = new ArrayList<>();
        long skipped = 0;

        for (MediaFile file : files) {
            MediaFileDto dto = dtoMap.get(file.getId());
            if (dto == null) {
                continue;
            }
            String sourceText = buildRichMemoryDocument(dto);
            String contentHash = sha256Hex(sourceText);
            MediaEmbedding existing = existingMap.get(file.getId());
            if (!force && existing != null && contentHash.equals(existing.getContentSha256())) {
                skipped++;
                continue;
            }
            pending.add(new PendingEmbeddingItem(file, existing, sourceText, contentHash));
        }

        long newlyEmbedded = 0;
        long updated = 0;
        long failed = 0;
        String modelName = "BAAI/bge-m3";

        for (int i = 0; i < pending.size(); i += EMBED_BATCH_SIZE) {
            List<PendingEmbeddingItem> slice = pending.subList(i, Math.min(pending.size(), i + EMBED_BATCH_SIZE));
            List<String> texts = slice.stream().map(PendingEmbeddingItem::sourceText).toList();
            try {
                AiEmbeddingResponse res = aiVisionClient.embedTexts(texts);
                modelName = res.modelName() != null ? res.modelName() : modelName;
                List<List<Double>> vectors = res.embeddings();
                if (vectors == null || vectors.size() != slice.size()) {
                    failed += slice.size();
                    continue;
                }
                for (int idx = 0; idx < slice.size(); idx++) {
                    PendingEmbeddingItem item = slice.get(idx);
                    List<Double> vec = vectors.get(idx);
                    MediaEmbedding record = item.existing() != null ? item.existing() : new MediaEmbedding();
                    boolean isUpdate = item.existing() != null;
                    record.setUser(item.entity().getUser());
                    record.setMediaFile(item.entity());
                    record.setModelName(modelName);
                    record.setDimensions(vec.size());
                    record.setContentSha256(item.contentHash());
                    record.setSourceText(item.sourceText());
                    record.setEmbeddingJson(objectMapper.writeValueAsString(vec));
                    embeddingRepository.save(record);
                    if (isUpdate) {
                        updated++;
                    } else {
                        newlyEmbedded++;
                    }
                }
            } catch (Exception ex) {
                log.warn("Embedding batch failed for user {}: {}", userId, ex.getMessage());
                failed += slice.size();
            }
        }

        return new EmbeddingReindexSummaryDto(files.size(), newlyEmbedded, updated, skipped, failed, modelName);
    }

    @Transactional
    public SemanticSearchResponseDto semanticSearch(
            UUID userId,
            String rawQuery,
            String category,
            UUID sourceId,
            int limit
    ) {
        String query = rawQuery == null ? "" : rawQuery.trim();
        if (query.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Search query cannot be empty");
        }
        int clampedLimit = Math.max(1, Math.min(50, limit));
        String normalizedCat = (category == null || category.isBlank())
                ? "ALL"
                : category.trim().toUpperCase(Locale.ROOT);

        // Ensure new/edited memories are embedded automatically before retrieval
        EmbeddingReindexSummaryDto sync = reindexUserEmbeddings(userId, false);

        List<MediaFile> candidateFiles = sourceId != null
                ? mediaFileRepository.findRegisteredFilesBySourceId(userId, sourceId)
                : mediaFileRepository.findByUserIdOrderByCreatedAtDesc(userId);

        if (candidateFiles.isEmpty()) {
            return new SemanticSearchResponseDto(query, sync.modelName(), 0, 0, List.of());
        }

        List<MediaFile> categoryFiltered = candidateFiles.stream()
                .filter(f -> matchesCategory(f.getMediaCategory(), normalizedCat))
                .toList();

        if (categoryFiltered.isEmpty()) {
            long totalEmbedded = embeddingRepository.countByUserId(userId);
            return new SemanticSearchResponseDto(query, sync.modelName(), totalEmbedded, candidateFiles.size(), List.of());
        }

        AiEmbeddingResponse queryRes;
        try {
            queryRes = aiVisionClient.embedTexts(List.of(query));
        } catch (Exception ex) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Semantic embedding service unavailable: " + ex.getMessage(),
                    ex
            );
        }

        if (queryRes.embeddings() == null || queryRes.embeddings().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Empty query embedding returned");
        }
        double[] queryVec = toDoubleArray(queryRes.embeddings().get(0));

        Map<UUID, MediaEmbedding> embeddingMap = new HashMap<>();
        for (MediaEmbedding emb : embeddingRepository.findByUserId(userId)) {
            embeddingMap.put(emb.getMediaFile().getId(), emb);
        }

        Map<UUID, MediaFileDto> dtoMap = mediaQueryService.hydrateMediaFileMap(userId, categoryFiltered);
        Set<String> queryTokens = tokenizeQuery(query);

        List<ScoredHit> scored = new ArrayList<>();
        for (MediaFile file : categoryFiltered) {
            MediaFileDto dto = dtoMap.get(file.getId());
            if (dto == null) {
                continue;
            }
            MediaEmbedding emb = embeddingMap.get(file.getId());
            double semanticSim = emb != null
                    ? cosineSimilarity(queryVec, parseEmbeddingJson(emb.getEmbeddingJson()))
                    : 0.0;

            String sourceText = emb != null ? emb.getSourceText() : buildRichMemoryDocument(dto);
            double lexicalBoost = computeLexicalOverlap(queryTokens, query, sourceText);
            double combinedScore = Math.max(0.0, Math.min(1.0, (0.85 * semanticSim) + (0.15 * lexicalBoost)));

            String snippet = buildMatchedSnippet(dto);
            scored.add(new ScoredHit(dto, combinedScore, snippet));
        }

        scored.sort(Comparator.comparingDouble(ScoredHit::score).reversed());

        List<SemanticSearchHitDto> hits = scored.stream()
                .limit(clampedLimit)
                .map(s -> new SemanticSearchHitDto(s.dto(), roundScore(s.score()), s.snippet()))
                .toList();

        return new SemanticSearchResponseDto(
                query,
                queryRes.modelName() != null ? queryRes.modelName() : sync.modelName(),
                embeddingMap.size(),
                candidateFiles.size(),
                hits
        );
    }

    public static String buildRichMemoryDocument(MediaFileDto dto) {
        StringBuilder sb = new StringBuilder();
        sb.append("File: ").append(dto.fileName())
                .append(" (").append(dto.mediaCategory()).append(" ").append(dto.extension()).append(")");
        if (dto.sourcePath() != null && !dto.sourcePath().isBlank()) {
            sb.append("\nPath: ").append(dto.sourcePath());
        }
        if (dto.exifCapturedAt() != null) {
            sb.append("\nDate: ").append(dto.exifCapturedAt());
        } else if (dto.fileModifiedAt() != null) {
            sb.append("\nDate: ").append(dto.fileModifiedAt());
        }
        if (dto.gpsLatitude() != null && dto.gpsLongitude() != null) {
            sb.append(String.format(Locale.ROOT, "\nGPS: %.5f, %.5f", dto.gpsLatitude(), dto.gpsLongitude()));
        }
        if (dto.cameraMake() != null || dto.cameraModel() != null) {
            sb.append("\nCamera: ")
                    .append(dto.cameraMake() != null ? dto.cameraMake() + " " : "")
                    .append(dto.cameraModel() != null ? dto.cameraModel() : "");
        }
        List<String> people = new ArrayList<>();
        if (dto.detectedFaces() != null) {
            dto.detectedFaces().stream()
                    .map(DetectedFaceDto::personDisplayName)
                    .filter(name -> name != null && !name.isBlank())
                    .forEach(people::add);
        }
        if (dto.sharedPeople() != null) {
            for (SharedPersonDto sp : dto.sharedPeople()) {
                if (sp.displayName() != null && !sp.displayName().isBlank()) {
                    String label = sp.category() != null && !sp.category().isBlank()
                            ? sp.displayName() + " (" + sp.category() + ")"
                            : sp.displayName();
                    people.add(label);
                }
            }
        }
        List<String> distinctPeople = people.stream().distinct().toList();
        if (!distinctPeople.isEmpty()) {
            sb.append("\nPeople: ").append(String.join(", ", distinctPeople));
        }
        List<String> objects = dto.detectedObjects() == null ? List.of() : dto.detectedObjects().stream()
                .map(DetectedObjectDto::label)
                .filter(label -> label != null && !label.isBlank())
                .distinct()
                .toList();
        if (!objects.isEmpty()) {
            sb.append("\nDetected Objects: ").append(String.join(", ", objects));
        }
        if (dto.imageDescription() != null) {
            if (dto.imageDescription().shortCaption() != null && !dto.imageDescription().shortCaption().isBlank()) {
                sb.append("\nSummary: ").append(dto.imageDescription().shortCaption());
            }
            if (dto.imageDescription().descriptionText() != null && !dto.imageDescription().descriptionText().isBlank()) {
                sb.append("\nDetails & Transcript: ").append(dto.imageDescription().descriptionText());
            }
        }
        if (dto.personalNotes() != null && !dto.personalNotes().isEmpty()) {
            for (PersonalNoteDto note : dto.personalNotes()) {
                sb.append("\nPersonal Note");
                if (note.title() != null && !note.title().isBlank()) {
                    sb.append(" [").append(note.title()).append("]");
                }
                if (note.placeContext() != null && !note.placeContext().isBlank()) {
                    sb.append(" (Place: ").append(note.placeContext()).append(")");
                }
                sb.append(": ").append(note.noteText());
            }
        }
        return sb.toString();
    }

    private static String buildMatchedSnippet(MediaFileDto dto) {
        if (dto.personalNotes() != null && !dto.personalNotes().isEmpty()) {
            return dto.personalNotes().get(0).noteText();
        }
        if (dto.imageDescription() != null) {
            if (dto.imageDescription().shortCaption() != null && !dto.imageDescription().shortCaption().isBlank()) {
                return dto.imageDescription().shortCaption();
            }
            if (dto.imageDescription().descriptionText() != null) {
                return dto.imageDescription().descriptionText();
            }
        }
        return dto.fileName();
    }

    private static boolean matchesCategory(String fileCategory, String targetCategory) {
        if ("ALL".equals(targetCategory)) {
            return true;
        }
        if ("MEDIA".equals(targetCategory)) {
            return "IMAGE".equalsIgnoreCase(fileCategory) || "VIDEO".equalsIgnoreCase(fileCategory);
        }
        return targetCategory.equalsIgnoreCase(fileCategory);
    }

    private double[] parseEmbeddingJson(String json) {
        try {
            List<Double> vals = objectMapper.readValue(json, new TypeReference<>() {});
            return toDoubleArray(vals);
        } catch (Exception ex) {
            return new double[0];
        }
    }

    private static double[] toDoubleArray(List<Double> list) {
        double[] arr = new double[list.size()];
        for (int i = 0; i < list.size(); i++) {
            arr[i] = list.get(i) != null ? list.get(i) : 0.0;
        }
        return arr;
    }

    private static double cosineSimilarity(double[] a, double[] b) {
        if (a.length == 0 || b.length == 0 || a.length != b.length) {
            return 0.0;
        }
        double dot = 0.0;
        double normA = 0.0;
        double normB = 0.0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        double denom = Math.sqrt(normA) * Math.sqrt(normB);
        if (denom <= 1e-12) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, dot / denom));
    }

    private static Set<String> tokenizeQuery(String query) {
        Set<String> tokens = new HashSet<>();
        for (String token : query.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (token.length() >= 2) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    private static double computeLexicalOverlap(Set<String> tokens, String fullQuery, String sourceText) {
        if (sourceText == null || sourceText.isBlank()) {
            return 0.0;
        }
        String hay = sourceText.toLowerCase(Locale.ROOT);
        if (hay.contains(fullQuery.toLowerCase(Locale.ROOT))) {
            return 1.0;
        }
        if (tokens.isEmpty()) {
            return 0.0;
        }
        long matched = tokens.stream().filter(hay::contains).count();
        return (double) matched / tokens.size();
    }

    private static double roundScore(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to hash embedding text", ex);
        }
    }
}
