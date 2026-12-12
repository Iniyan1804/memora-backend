package com.memoryengine.features.story.repository;

import com.memoryengine.features.story.model.AlbumMediaLink;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AlbumMediaLinkRepository extends JpaRepository<AlbumMediaLink, UUID> {

    List<AlbumMediaLink> findByAlbumIdInOrderBySortOrderAsc(Collection<UUID> albumIds);

    List<AlbumMediaLink> findByAlbumIdOrderBySortOrderAsc(UUID albumId);

    Optional<AlbumMediaLink> findByAlbumIdAndMediaFileId(UUID albumId, UUID mediaFileId);
}
