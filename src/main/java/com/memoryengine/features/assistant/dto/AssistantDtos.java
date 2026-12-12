package com.memoryengine.features.assistant.dto;

import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;

import java.util.List;
import java.util.UUID;

public final class AssistantDtos {

    private AssistantDtos() {
    }

    public record AskAssistantRequest(
            String question,
            String mode,
            String category,
            UUID sourceId,
            Integer topK
    ) {
    }

    public record MemoryCitationDto(
            int rank,
            MediaFileDto file,
            double similarityScore,
            String snippet
    ) {
    }

    public record AskAssistantResponse(
            String question,
            String mode,
            String answer,
            String modelName,
            String provider,
            String embeddingModel,
            int groundedCount,
            boolean usedExternalLlm,
            double processingTimeMs,
            List<MemoryCitationDto> citations
    ) {
    }
}
