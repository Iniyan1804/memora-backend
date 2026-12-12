package com.memoryengine.features.search.controller;

import com.memoryengine.features.search.dto.SearchDtos.EmbeddingReindexSummaryDto;
import com.memoryengine.features.search.dto.SearchDtos.SemanticSearchResponseDto;
import com.memoryengine.features.search.service.MemoryEmbeddingService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping({"/api/v1", "/api"})
public class SearchController {

    private final MemoryEmbeddingService embeddingService;

    public SearchController(MemoryEmbeddingService embeddingService) {
        this.embeddingService = embeddingService;
    }

    @GetMapping("/search/semantic")
    public ResponseEntity<SemanticSearchResponseDto> semanticSearch(
            Authentication authentication,
            @RequestParam String q,
            @RequestParam(defaultValue = "ALL") String category,
            @RequestParam(required = false) UUID sourceId,
            @RequestParam(defaultValue = "20") int limit
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(embeddingService.semanticSearch(userId, q, category, sourceId, limit));
    }

    @PostMapping("/search/embeddings/reindex")
    public ResponseEntity<EmbeddingReindexSummaryDto> reindexEmbeddings(
            Authentication authentication,
            @RequestParam(defaultValue = "false") boolean force
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(embeddingService.reindexUserEmbeddings(userId, force));
    }
}
