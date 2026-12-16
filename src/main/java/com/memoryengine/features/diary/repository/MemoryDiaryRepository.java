package com.memoryengine.features.diary.repository;

import com.memoryengine.features.diary.model.MemoryDiary;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MemoryDiaryRepository extends JpaRepository<MemoryDiary, UUID> {

    List<MemoryDiary> findByUserIdOrderByUpdatedAtDesc(UUID userId);

    Optional<MemoryDiary> findByIdAndUserId(UUID id, UUID userId);
}
