package com.memoryengine.features.media.repository;

import com.memoryengine.features.media.entity.SourceMediaLink;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SourceMediaLinkRepository extends JpaRepository<SourceMediaLink, UUID> {

    Optional<SourceMediaLink> findBySourceIdAndSourceFilePath(UUID sourceId, String sourceFilePath);

    @EntityGraph(attributePaths = {"mediaFile"})
    Page<SourceMediaLink> findBySourceIdAndUserIdOrderByCreatedAtDesc(UUID sourceId, UUID userId, Pageable pageable);

    @EntityGraph(attributePaths = {"mediaFile"})
    @Query("SELECT l FROM SourceMediaLink l WHERE l.source.id = :sourceId AND l.user.id = :userId AND l.mediaFile.mediaCategory = :category ORDER BY l.createdAt DESC")
    Page<SourceMediaLink> findBySourceAndCategory(
            @Param("sourceId") UUID sourceId,
            @Param("userId") UUID userId,
            @Param("category") String category,
            Pageable pageable
    );

    @EntityGraph(attributePaths = {"source"})
    List<SourceMediaLink> findByMediaFileIdAndUserId(UUID mediaFileId, UUID userId);

    long countBySourceId(UUID sourceId);

    long countBySourceIdAndDuplicateTrue(UUID sourceId);

    @Query("SELECT l.mediaFile.mediaCategory, COUNT(l), COALESCE(SUM(l.fileSize), 0) FROM SourceMediaLink l WHERE l.source.id = :sourceId GROUP BY l.mediaFile.mediaCategory")
    List<Object[]> summarizeBySourceId(@Param("sourceId") UUID sourceId);

    void deleteBySourceIdAndSourceFilePathNotIn(UUID sourceId, List<String> activePaths);
}
