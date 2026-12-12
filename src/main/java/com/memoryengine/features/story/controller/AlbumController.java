package com.memoryengine.features.story.controller;

import com.memoryengine.features.story.dto.AlbumDtos.AlbumMediaRequest;
import com.memoryengine.features.story.dto.AlbumDtos.CreateAlbumRequest;
import com.memoryengine.features.story.dto.AlbumDtos.MemoryAlbumDto;
import com.memoryengine.features.story.dto.AlbumDtos.UpdateAlbumRequest;
import com.memoryengine.features.story.service.MemoryAlbumService;
import org.springframework.http.HttpStatus;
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

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping({"/api/v1", "/api"})
public class AlbumController {

    private final MemoryAlbumService albumService;

    public AlbumController(MemoryAlbumService albumService) {
        this.albumService = albumService;
    }

    @GetMapping("/albums")
    public ResponseEntity<List<MemoryAlbumDto>> listAlbums(Authentication authentication) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(albumService.listAlbums(userId));
    }

    @PostMapping("/albums")
    public ResponseEntity<MemoryAlbumDto> createAlbum(
            Authentication authentication,
            @RequestBody CreateAlbumRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.status(HttpStatus.CREATED).body(albumService.createAlbum(userId, body));
    }

    @PutMapping("/albums/{albumId}")
    public ResponseEntity<MemoryAlbumDto> updateAlbum(
            Authentication authentication,
            @PathVariable UUID albumId,
            @RequestBody UpdateAlbumRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(albumService.updateAlbum(userId, albumId, body));
    }

    @PostMapping("/albums/{albumId}/media")
    public ResponseEntity<MemoryAlbumDto> addMediaToAlbum(
            Authentication authentication,
            @PathVariable UUID albumId,
            @RequestBody AlbumMediaRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        List<UUID> ids = body != null ? body.mediaFileIds() : List.of();
        return ResponseEntity.ok(albumService.addMediaToAlbum(userId, albumId, ids));
    }

    @DeleteMapping("/albums/{albumId}/media/{mediaFileId}")
    public ResponseEntity<MemoryAlbumDto> removeMediaFromAlbum(
            Authentication authentication,
            @PathVariable UUID albumId,
            @PathVariable UUID mediaFileId
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(albumService.removeMediaFromAlbum(userId, albumId, mediaFileId));
    }

    @DeleteMapping("/albums/{albumId}")
    public ResponseEntity<Void> deleteAlbum(
            Authentication authentication,
            @PathVariable UUID albumId
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        albumService.deleteAlbum(userId, albumId);
        return ResponseEntity.noContent().build();
    }
}
