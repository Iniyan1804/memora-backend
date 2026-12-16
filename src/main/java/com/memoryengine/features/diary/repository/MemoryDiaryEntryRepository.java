package com.memoryengine.features.diary.repository;

import com.memoryengine.features.diary.model.MemoryDiaryEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MemoryDiaryEntryRepository extends JpaRepository<MemoryDiaryEntry, UUID> {

    List<MemoryDiaryEntry> findByDiaryIdInOrderBySortOrderAscCreatedAtAsc(Collection<UUID> diaryIds);

    List<MemoryDiaryEntry> findByDiaryIdOrderBySortOrderAscCreatedAtAsc(UUID diaryId);

    Optional<MemoryDiaryEntry> findByIdAndDiaryId(UUID id, UUID diaryId);
}
