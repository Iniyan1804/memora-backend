package com.memoryengine.features.story.repository;

import com.memoryengine.features.story.model.MemoryAlbum;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MemoryAlbumRepository extends JpaRepository<MemoryAlbum, UUID> {

    List<MemoryAlbum> findByUserIdOrderByUpdatedAtDesc(UUID userId);

    Optional<MemoryAlbum> findByIdAndUserId(UUID id, UUID userId);

    long countByUserId(UUID userId);
}
