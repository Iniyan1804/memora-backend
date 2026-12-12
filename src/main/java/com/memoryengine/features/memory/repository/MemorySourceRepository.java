package com.memoryengine.features.memory.repository;

import com.memoryengine.features.memory.model.MemorySource;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MemorySourceRepository extends JpaRepository<MemorySource, UUID> {

    List<MemorySource> findByUserIdOrderByCreatedAtAsc(UUID userId);

    Optional<MemorySource> findByIdAndUserId(UUID id, UUID userId);

    Optional<MemorySource> findByUserIdAndRootPathIgnoreCase(UUID userId, String rootPath);

    long countByUserId(UUID userId);
}
