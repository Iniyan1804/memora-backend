package com.memoryengine.features.scan.repository;

import com.memoryengine.features.scan.entity.ScanJob;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ScanJobRepository extends JpaRepository<ScanJob, UUID> {

    Optional<ScanJob> findByIdAndUserId(UUID id, UUID userId);

    Optional<ScanJob> findFirstBySourceIdAndUserIdOrderByCreatedAtDesc(UUID sourceId, UUID userId);

    List<ScanJob> findTop10BySourceIdAndUserIdOrderByCreatedAtDesc(UUID sourceId, UUID userId);

    boolean existsBySourceIdAndStatusIn(UUID sourceId, List<String> statuses);
}
