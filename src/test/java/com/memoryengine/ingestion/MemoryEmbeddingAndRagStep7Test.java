package com.memoryengine.ingestion;

import com.memoryengine.features.assistant.dto.AssistantDtos.AskAssistantResponse;
import com.memoryengine.features.assistant.service.RagAssistantService;
import com.memoryengine.features.media.dto.MediaDtos.DetectedFaceDto;
import com.memoryengine.features.media.dto.MediaDtos.ImageDescriptionDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;
import com.memoryengine.features.media.dto.MediaDtos.PersonalNoteDto;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.service.AiVisionClient;
import com.memoryengine.features.media.service.AiVisionClient.AiEmbeddingResponse;
import com.memoryengine.features.media.service.AiVisionClient.AiRagAnswerResponse;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.search.dto.SearchDtos.SemanticSearchResponseDto;
import com.memoryengine.features.search.model.MediaEmbedding;
import com.memoryengine.features.search.repository.MediaEmbeddingRepository;
import com.memoryengine.features.search.service.MemoryEmbeddingService;
import com.memoryengine.features.user.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MemoryEmbeddingAndRagStep7Test {

    @Mock
    private MediaFileRepository mediaFileRepository;
    @Mock
    private MediaEmbeddingRepository embeddingRepository;
    @Mock
    private MediaQueryService mediaQueryService;
    @Mock
    private AiVisionClient aiVisionClient;

    private MemoryEmbeddingService embeddingService;
    private RagAssistantService ragAssistantService;
    private UUID userId;
    private UUID sunsetId;
    private UUID expoId;

    @BeforeEach
    void setUp() {
        embeddingService = new MemoryEmbeddingService(
                mediaFileRepository,
                embeddingRepository,
                mediaQueryService,
                aiVisionClient,
                new ObjectMapper()
        );
        ragAssistantService = new RagAssistantService(embeddingService, aiVisionClient);
        userId = UUID.randomUUID();
        sunsetId = UUID.randomUUID();
        expoId = UUID.randomUUID();
    }

    private MediaFile entity(UUID id, String name, String cat) {
        User u = new User();
        ReflectionTestUtils.setField(u, "id", userId);
        MediaFile f = new MediaFile();
        ReflectionTestUtils.setField(f, "id", id);
        f.setUser(u);
        f.setFileName(name);
        f.setNormalizedPath("C:\\Memories\\" + name);
        f.setExtension("jpg");
        f.setMediaCategory(cat);
        f.setMimeType("image/jpeg");
        f.setSha256Hash("a".repeat(64));
        return f;
    }

    private MediaFileDto dto(UUID id, String name, String cat, String caption, String person, String noteText) {
        return new MediaFileDto(
                id, name, "C:\\Memories\\" + name, "jpg", cat, "image/jpeg",
                1024L, Instant.now(), Instant.now(), "a".repeat(64), false,
                1200, 800, Instant.now(), null, null, null, null, null, null, null, null,
                "INDEXED", Instant.now(), null, null, "COMPLETED", "yolo", null, Instant.now(),
                List.of(),
                new ImageDescriptionDto(UUID.randomUUID(), caption, caption, "BAAI/Florence-2", "local", true, Instant.now()),
                "COMPLETED", null, Instant.now(),
                "COMPLETED", null, Instant.now(),
                person != null ? List.of(new DetectedFaceDto(
                        UUID.randomUUID(), id, UUID.randomUUID(), person,
                        0, 0, 10, 10, 0, 0, 0.1, 0.1, 0.99, 0.9, null, null, true
                )) : List.of(),
                noteText != null ? List.of(new PersonalNoteDto(
                        UUID.randomUUID(), "Trip", noteText, "Marina Beach", Instant.now(), Instant.now()
                )) : List.of(),
                List.of()
        );
    }

    @Test
    void semanticSearchRanksMatchingMultilingualMemoryHighestAndRagCitesSource() {
        MediaFile sunsetEntity = entity(sunsetId, "sunset_beach.jpg", "IMAGE");
        MediaFile expoEntity = entity(expoId, "expo_demo.mp4", "VIDEO");
        MediaFileDto sunsetDto = dto(sunsetId, "sunset_beach.jpg", "IMAGE", "Golden sunset over ocean", "Arjun", "Evening walk on Marina Beach");
        MediaFileDto expoDto = dto(expoId, "expo_demo.mp4", "VIDEO", "College project prototype demo", "Iniyan", "Presented Memora project");

        when(mediaFileRepository.findByUserIdOrderByCreatedAtDesc(userId))
                .thenReturn(List.of(sunsetEntity, expoEntity));
        when(mediaQueryService.hydrateMediaFileMap(eq(userId), anyList()))
                .thenReturn(Map.of(sunsetId, sunsetDto, expoId, expoDto));

        MediaEmbedding emb1 = new MediaEmbedding();
        emb1.setMediaFile(sunsetEntity);
        emb1.setUser(sunsetEntity.getUser());
        emb1.setModelName("BAAI/bge-m3");
        emb1.setDimensions(3);
        emb1.setSourceText(MemoryEmbeddingService.buildRichMemoryDocument(sunsetDto));
        emb1.setContentSha256("stale");
        emb1.setEmbeddingJson("[0.98, 0.05, 0.0]");

        MediaEmbedding emb2 = new MediaEmbedding();
        emb2.setMediaFile(expoEntity);
        emb2.setUser(expoEntity.getUser());
        emb2.setModelName("BAAI/bge-m3");
        emb2.setDimensions(3);
        emb2.setSourceText(MemoryEmbeddingService.buildRichMemoryDocument(expoDto));
        emb2.setContentSha256("stale");
        emb2.setEmbeddingJson("[0.05, 0.98, 0.0]");

        when(embeddingRepository.findByUserId(userId)).thenReturn(List.of(emb1, emb2));
        when(embeddingRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // First call embeds batch of 2, second call embeds query
        when(aiVisionClient.embedTexts(anyList()))
                .thenReturn(new AiEmbeddingResponse("BAAI/bge-m3", "cuda", 3, List.of(
                        List.of(0.99, 0.05, 0.0),
                        List.of(0.05, 0.99, 0.0)
                ), 12.0))
                .thenReturn(new AiEmbeddingResponse("BAAI/bge-m3", "cuda", 3, List.of(
                        List.of(0.99, 0.05, 0.0)
                ), 5.0));

        SemanticSearchResponseDto searchRes = embeddingService.semanticSearch(userId, "beach sunset walk", "ALL", null, 5);
        assertEquals(2, searchRes.hits().size());
        assertEquals(sunsetId, searchRes.hits().get(0).file().id());
        assertTrue(searchRes.hits().get(0).similarityScore() > searchRes.hits().get(1).similarityScore());

        // RAG ask retrieves and forwards to synthesizeRagAnswer
        when(aiVisionClient.embedTexts(anyList())).thenReturn(new AiEmbeddingResponse(
                "BAAI/bge-m3", "cuda", 3, List.of(List.of(0.05, 0.99, 0.0)), 4.0
        ));
        when(aiVisionClient.synthesizeRagAnswer(eq("Tell me about my college expo"), eq("qa"), anyList()))
                .thenReturn(new AiRagAnswerResponse(
                        "You presented the Memora prototype [1].",
                        "grounded-local-rag",
                        "local-memory-synthesizer",
                        2,
                        false,
                        8.5
                ));

        AskAssistantResponse rag = ragAssistantService.ask(userId, "Tell me about my college expo", "qa", "ALL", null, 5);
        assertEquals(2, rag.groundedCount());
        assertTrue(rag.answer().contains("Memora"));
        assertEquals("BAAI/bge-m3", rag.embeddingModel());
        assertEquals(expoId, rag.citations().get(0).file().id());
    }
}
