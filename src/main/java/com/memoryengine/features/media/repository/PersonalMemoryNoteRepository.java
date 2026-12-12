package com.memoryengine.features.media.repository;

import com.memoryengine.features.media.entity.PersonalMemoryNote;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface PersonalMemoryNoteRepository extends JpaRepository<PersonalMemoryNote, UUID> {

    Optional<PersonalMemoryNote> findByIdAndUserId(UUID id, UUID userId);

    long countByUserId(UUID userId);
}
