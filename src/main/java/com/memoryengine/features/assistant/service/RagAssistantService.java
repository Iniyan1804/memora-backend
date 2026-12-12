package com.memoryengine.features.assistant.service;

import com.memoryengine.features.assistant.dto.AssistantDtos.AskAssistantResponse;
import com.memoryengine.features.assistant.dto.AssistantDtos.MemoryCitationDto;
import com.memoryengine.features.media.dto.MediaDtos.DetectedFaceDto;
import com.memoryengine.features.media.dto.MediaDtos.DetectedObjectDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;
import com.memoryengine.features.media.dto.MediaDtos.PersonalNoteDto;
import com.memoryengine.features.media.service.AiVisionClient;
import com.memoryengine.features.media.service.AiVisionClient.AiRagAnswerResponse;
import com.memoryengine.features.media.service.AiVisionClient.AiRagMemoryContext;
import com.memoryengine.features.search.dto.SearchDtos.SemanticSearchHitDto;
import com.memoryengine.features.search.dto.SearchDtos.SemanticSearchResponseDto;
import com.memoryengine.features.search.service.MemoryEmbeddingService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class RagAssistantService {

    private final MemoryEmbeddingService embeddingService;
    private final AiVisionClient aiVisionClient;

    public RagAssistantService(
            MemoryEmbeddingService embeddingService,
            AiVisionClient aiVisionClient
    ) {
        this.embeddingService = embeddingService;
        this.aiVisionClient = aiVisionClient;
    }

    @Transactional
    public AskAssistantResponse ask(
            UUID userId,
            String rawQuestion,
            String rawMode,
            String category,
            UUID sourceId,
            Integer topK
    ) {
        String question = rawQuestion == null ? "" : rawQuestion.trim();
        if (question.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Question cannot be empty");
        }
        String mode = "story".equalsIgnoreCase(rawMode) ? "story" : "qa";
        int k = topK != null ? Math.max(1, Math.min(15, topK)) : 6;

        SemanticSearchResponseDto searchRes = embeddingService.semanticSearch(userId, question, category, sourceId, k);
        List<SemanticSearchHitDto> hits = searchRes.hits() != null ? searchRes.hits() : List.of();

        List<AiRagMemoryContext> contexts = new ArrayList<>();
        List<MemoryCitationDto> citations = new ArrayList<>();
        for (int i = 0; i < hits.size(); i++) {
            SemanticSearchHitDto hit = hits.get(i);
            MediaFileDto dto = hit.file();
            contexts.add(toRagContext(dto, hit.similarityScore()));
            citations.add(new MemoryCitationDto(i + 1, dto, hit.similarityScore(), hit.matchedSnippet()));
        }

        AiRagAnswerResponse ragRes;
        try {
            ragRes = aiVisionClient.synthesizeRagAnswer(question, mode, contexts);
        } catch (Exception ex) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "RAG synthesis service unavailable: " + ex.getMessage(),
                    ex
            );
        }

        return new AskAssistantResponse(
                question,
                mode,
                ragRes.answer(),
                ragRes.modelName(),
                ragRes.provider(),
                searchRes.modelName(),
                ragRes.groundedCount(),
                ragRes.usedExternalLlm(),
                ragRes.processingTimeMs(),
                citations
        );
    }

    private static AiRagMemoryContext toRagContext(MediaFileDto dto, double score) {
        String captured = dto.exifCapturedAt() != null
                ? dto.exifCapturedAt().toString()
                : (dto.fileModifiedAt() != null ? dto.fileModifiedAt().toString() : null);

        String placeHint = null;
        if (dto.personalNotes() != null) {
            placeHint = dto.personalNotes().stream()
                    .map(PersonalNoteDto::placeContext)
                    .filter(p -> p != null && !p.isBlank())
                    .findFirst()
                    .orElse(null);
        }
        if (placeHint == null && dto.gpsLatitude() != null && dto.gpsLongitude() != null) {
            placeHint = String.format(Locale.ROOT, "%.4f, %.4f", dto.gpsLatitude(), dto.gpsLongitude());
        }

        List<String> people = dto.detectedFaces() == null ? List.of() : dto.detectedFaces().stream()
                .map(DetectedFaceDto::personDisplayName)
                .filter(n -> n != null && !n.isBlank())
                .distinct()
                .toList();

        List<String> objects = dto.detectedObjects() == null ? List.of() : dto.detectedObjects().stream()
                .map(DetectedObjectDto::label)
                .filter(l -> l != null && !l.isBlank())
                .distinct()
                .toList();

        List<String> notes = dto.personalNotes() == null ? List.of() : dto.personalNotes().stream()
                .map(n -> n.title() != null && !n.title().isBlank() ? n.title() + ": " + n.noteText() : n.noteText())
                .toList();

        return new AiRagMemoryContext(
                dto.id().toString(),
                dto.fileName(),
                dto.mediaCategory(),
                captured,
                placeHint,
                people,
                objects,
                dto.imageDescription() != null ? dto.imageDescription().shortCaption() : null,
                dto.imageDescription() != null ? dto.imageDescription().descriptionText() : null,
                notes,
                score
        );
    }
}
