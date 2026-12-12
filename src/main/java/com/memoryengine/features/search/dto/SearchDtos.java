package com.memoryengine.features.search.dto;

import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;

import java.util.List;

public final class SearchDtos {

    private SearchDtos() {
    }

    public record EmbeddingReindexSummaryDto(
            long totalEligible,
            long newlyEmbedded,
            long updated,
            long skippedUnchanged,
            long failed,
            String modelName
    ) {
    }

    public record SemanticSearchHitDto(
            MediaFileDto file,
            double similarityScore,
            String matchedSnippet
    ) {
    }

    public record SemanticSearchResponseDto(
            String query,
            String modelName,
            long totalIndexedEmbeddings,
            long totalFiles,
            List<SemanticSearchHitDto> hits
    ) {
    }
}
