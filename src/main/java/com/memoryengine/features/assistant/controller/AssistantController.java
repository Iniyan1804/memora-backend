package com.memoryengine.features.assistant.controller;

import com.memoryengine.features.assistant.dto.AssistantDtos.AskAssistantRequest;
import com.memoryengine.features.assistant.dto.AssistantDtos.AskAssistantResponse;
import com.memoryengine.features.assistant.service.RagAssistantService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping({"/api/v1", "/api"})
public class AssistantController {

    private final RagAssistantService ragAssistantService;

    public AssistantController(RagAssistantService ragAssistantService) {
        this.ragAssistantService = ragAssistantService;
    }

    @PostMapping("/assistant/ask")
    public ResponseEntity<AskAssistantResponse> askAssistant(
            Authentication authentication,
            @RequestBody AskAssistantRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(
                ragAssistantService.ask(
                        userId,
                        body.question(),
                        body.mode(),
                        body.category(),
                        body.sourceId(),
                        body.topK()
                )
        );
    }
}
