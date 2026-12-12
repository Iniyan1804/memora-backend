package com.memoryengine.features.media.repository;

import com.memoryengine.features.media.entity.MediaFileNoteLink;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MediaFileNoteLinkRepository extends JpaRepository<MediaFileNoteLink, UUID> {

    List<MediaFileNoteLink> findByMediaFileIdAndUserIdOrderByCreatedAtDesc(UUID mediaFileId, UUID userId);

    List<MediaFileNoteLink> findByMediaFileIdInAndUserIdOrderByCreatedAtDesc(Collection<UUID> mediaFileIds, UUID userId);

    Optional<MediaFileNoteLink> findByMediaFileIdAndNoteIdAndUserId(UUID mediaFileId, UUID noteId, UUID userId);

    long countByNoteId(UUID noteId);
}
