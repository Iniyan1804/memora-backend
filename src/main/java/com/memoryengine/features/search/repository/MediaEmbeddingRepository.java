package com.memoryengine.features.search.repository;

import com.memoryengine.features.search.model.MediaEmbedding;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MediaEmbeddingRepository extends JpaRepository<MediaEmbedding, UUID> {

    List<MediaEmbedding> findByUserId(UUID userId);

    Optional<MediaEmbedding> findByMediaFileIdAndUserId(UUID mediaFileId, UUID userId);

    long countByUserId(UUID userId);
}
