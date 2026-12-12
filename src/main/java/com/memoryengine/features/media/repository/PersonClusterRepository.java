package com.memoryengine.features.media.repository;

import com.memoryengine.features.media.entity.PersonCluster;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PersonClusterRepository extends JpaRepository<PersonCluster, UUID> {

    Optional<PersonCluster> findByIdAndUserId(UUID id, UUID userId);

    List<PersonCluster> findByUserIdAndHiddenFalseOrderByConfirmedDescFaceCountDescUpdatedAtDesc(UUID userId);

    List<PersonCluster> findByUserIdOrderByConfirmedDescFaceCountDescUpdatedAtDesc(UUID userId);

    @Query("""
            SELECT p FROM PersonCluster p
            WHERE p.user.id = :userId
              AND p.hidden = false
              AND p.displayName IS NOT NULL
              AND LOWER(p.displayName) LIKE :pattern
            ORDER BY p.faceCount DESC
            """)
    List<PersonCluster> searchNamedByUser(@Param("userId") UUID userId, @Param("pattern") String pattern);
}
