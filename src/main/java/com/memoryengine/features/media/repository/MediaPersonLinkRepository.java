package com.memoryengine.features.media.repository;

import com.memoryengine.features.media.entity.MediaPersonLink;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MediaPersonLinkRepository extends JpaRepository<MediaPersonLink, UUID> {

    List<MediaPersonLink> findByMediaFileIdInAndUserIdOrderByCreatedAtAsc(Collection<UUID> mediaFileIds, UUID userId);

    List<MediaPersonLink> findByPersonClusterIdAndUserId(UUID personClusterId, UUID userId);

    Optional<MediaPersonLink> findByMediaFileIdAndPersonClusterIdAndUserId(
            UUID mediaFileId,
            UUID personClusterId,
            UUID userId
    );
}
