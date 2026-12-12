package com.memoryengine.features.media.repository;

import com.memoryengine.features.media.entity.ImageDescription;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ImageDescriptionRepository extends JpaRepository<ImageDescription, UUID> {

    Optional<ImageDescription> findByMediaFileIdAndUserId(UUID mediaFileId, UUID userId);

    List<ImageDescription> findByMediaFileIdInAndUserId(Collection<UUID> mediaFileIds, UUID userId);

    void deleteByMediaFileId(UUID mediaFileId);
}
