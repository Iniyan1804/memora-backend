package com.memoryengine.features.media.repository;

import com.memoryengine.features.media.entity.DetectedFace;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DetectedFaceRepository extends JpaRepository<DetectedFace, UUID> {

    Optional<DetectedFace> findByIdAndUserId(UUID id, UUID userId);

    List<DetectedFace> findByMediaFileIdAndUserIdOrderByConfidenceDesc(UUID mediaFileId, UUID userId);

    List<DetectedFace> findByMediaFileIdInAndUserIdOrderByConfidenceDesc(Collection<UUID> mediaFileIds, UUID userId);

    List<DetectedFace> findByPersonClusterIdAndUserIdOrderByQualityScoreDesc(UUID personClusterId, UUID userId);

    List<DetectedFace> findByPersonClusterIdInAndUserId(Collection<UUID> clusterIds, UUID userId);

    List<DetectedFace> findByUserId(UUID userId);

    @Query("SELECT DISTINCT f.mediaFile.id FROM DetectedFace f WHERE f.user.id = :userId AND f.personCluster.id IN :clusterIds")
    List<UUID> findDistinctMediaFileIdsByClusterIds(@Param("userId") UUID userId, @Param("clusterIds") Collection<UUID> clusterIds);

    void deleteByMediaFileIdAndUserVerifiedFalse(UUID mediaFileId);

    void deleteByMediaFileId(UUID mediaFileId);
}
