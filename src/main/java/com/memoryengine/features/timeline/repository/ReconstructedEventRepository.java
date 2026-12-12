package com.memoryengine.features.timeline.repository;

import com.memoryengine.features.timeline.model.ReconstructedEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReconstructedEventRepository extends JpaRepository<ReconstructedEvent, UUID> {

    List<ReconstructedEvent> findByUserIdOrderByStartedAtDesc(UUID userId);

    Optional<ReconstructedEvent> findByIdAndUserId(UUID id, UUID userId);

    void deleteByUserIdAndUserVerifiedFalse(UUID userId);

    long countByUserId(UUID userId);
}
