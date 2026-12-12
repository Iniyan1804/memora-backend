package com.memoryengine.features.media.repository;

import com.memoryengine.features.media.entity.ImageMetadata;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ImageMetadataRepository extends JpaRepository<ImageMetadata, UUID> {

    Optional<ImageMetadata> findByMediaFileIdAndUserId(UUID mediaFileId, UUID userId);

    Optional<ImageMetadata> findByMediaFileId(UUID mediaFileId);

    List<ImageMetadata> findByMediaFileIdInAndUserId(Collection<UUID> mediaFileIds, UUID userId);

    long countByUserIdAndExifStatusIn(UUID userId, Collection<String> statuses);

    long countByUserIdAndThumbnailStatus(UUID userId, String thumbnailStatus);

    @Query("SELECT COUNT(im) FROM ImageMetadata im WHERE im.user.id = :userId AND im.gpsLatitude IS NOT NULL AND im.gpsLongitude IS NOT NULL")
    long countGpsTaggedByUserId(@Param("userId") UUID userId);
}
