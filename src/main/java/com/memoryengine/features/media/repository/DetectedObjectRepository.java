package com.memoryengine.features.media.repository;

import com.memoryengine.features.media.entity.DetectedObject;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface DetectedObjectRepository extends JpaRepository<DetectedObject, UUID> {

    List<DetectedObject> findByMediaFileIdAndUserIdOrderByConfidenceDesc(UUID mediaFileId, UUID userId);

    List<DetectedObject> findByMediaFileIdInAndUserIdOrderByConfidenceDesc(Collection<UUID> mediaFileIds, UUID userId);

    void deleteByMediaFileId(UUID mediaFileId);

    @Query("""
            SELECT LOWER(d.label), d.category, COUNT(DISTINCT d.mediaFile.id)
            FROM DetectedObject d
            WHERE d.user.id = :userId
            GROUP BY LOWER(d.label), d.category
            ORDER BY COUNT(DISTINCT d.mediaFile.id) DESC, LOWER(d.label) ASC
            """)
    List<Object[]> summarizeLabelsByUser(@Param("userId") UUID userId);
}
