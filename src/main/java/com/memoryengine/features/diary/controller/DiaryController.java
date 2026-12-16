package com.memoryengine.features.diary.controller;

import com.memoryengine.features.diary.dto.DiaryDtos.AddDiaryEntriesRequest;
import com.memoryengine.features.diary.dto.DiaryDtos.CompileDiaryRequest;
import com.memoryengine.features.diary.dto.DiaryDtos.MemoryDiaryDto;
import com.memoryengine.features.diary.dto.DiaryDtos.UpdateDiaryEntryRequest;
import com.memoryengine.features.diary.dto.DiaryDtos.UpdateDiaryRequest;
import com.memoryengine.features.diary.service.MemoryDiaryService;
import com.memoryengine.features.diary.service.MemoryDiaryService.PdfExportPayload;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping({"/api/v1", "/api"})
public class DiaryController {

    private final MemoryDiaryService diaryService;

    public DiaryController(MemoryDiaryService diaryService) {
        this.diaryService = diaryService;
    }

    @GetMapping("/diaries")
    public ResponseEntity<List<MemoryDiaryDto>> listDiaries(Authentication authentication) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(diaryService.listDiaries(userId));
    }

    @GetMapping("/diaries/{diaryId}")
    public ResponseEntity<MemoryDiaryDto> getDiary(
            Authentication authentication,
            @PathVariable UUID diaryId
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(diaryService.getDiary(userId, diaryId));
    }

    @PostMapping({"/diaries", "/diaries/compile"})
    public ResponseEntity<MemoryDiaryDto> compileDiary(
            Authentication authentication,
            @RequestBody CompileDiaryRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.status(HttpStatus.CREATED).body(diaryService.compileDiary(userId, body));
    }

    @PutMapping("/diaries/{diaryId}")
    public ResponseEntity<MemoryDiaryDto> updateDiary(
            Authentication authentication,
            @PathVariable UUID diaryId,
            @RequestBody UpdateDiaryRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(diaryService.updateDiary(userId, diaryId, body));
    }

    @PostMapping("/diaries/{diaryId}/entries")
    public ResponseEntity<MemoryDiaryDto> addEntries(
            Authentication authentication,
            @PathVariable UUID diaryId,
            @RequestBody AddDiaryEntriesRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(diaryService.addEntries(userId, diaryId, body));
    }

    @PutMapping("/diaries/{diaryId}/entries/{entryId}")
    public ResponseEntity<MemoryDiaryDto> updateEntry(
            Authentication authentication,
            @PathVariable UUID diaryId,
            @PathVariable UUID entryId,
            @RequestBody UpdateDiaryEntryRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(diaryService.updateEntry(userId, diaryId, entryId, body));
    }

    @DeleteMapping("/diaries/{diaryId}/entries/{entryId}")
    public ResponseEntity<MemoryDiaryDto> removeEntry(
            Authentication authentication,
            @PathVariable UUID diaryId,
            @PathVariable UUID entryId
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(diaryService.removeEntry(userId, diaryId, entryId));
    }

    @DeleteMapping("/diaries/{diaryId}")
    public ResponseEntity<Void> deleteDiary(
            Authentication authentication,
            @PathVariable UUID diaryId
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        diaryService.deleteDiary(userId, diaryId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(value = "/diaries/{diaryId}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> downloadDiaryPdf(
            Authentication authentication,
            @PathVariable UUID diaryId
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        PdfExportPayload payload = diaryService.exportDiaryPdf(userId, diaryId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(payload.filename(), StandardCharsets.UTF_8)
                .build());
        return ResponseEntity.ok()
                .headers(headers)
                .body(payload.bytes());
    }
}
