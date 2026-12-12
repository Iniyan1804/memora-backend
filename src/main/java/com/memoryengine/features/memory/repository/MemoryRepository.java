package com.memoryengine.features.memory.repository;

import com.memoryengine.features.memory.model.Memory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MemoryRepository extends JpaRepository<Memory, UUID> {

    Optional<Memory> findByUserIdAndStorageKey(UUID userId, String storageKey);

    List<Memory> findTop6ByUserIdOrderByCapturedAtDescCreatedAtDesc(UUID userId);

    List<Memory> findBySourceId(UUID sourceId);

    long countByUserIdAndMediaType(UUID userId, String mediaType);
}
