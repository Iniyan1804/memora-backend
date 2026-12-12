package com.memoryengine.features.media.repository;

import com.memoryengine.features.media.entity.MediaFile;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MediaFileRepository extends JpaRepository<MediaFile, UUID> {

    Optional<MediaFile> findByUserIdAndSha256Hash(UUID userId, String sha256Hash);

    Optional<MediaFile> findByIdAndUserId(UUID id, UUID userId);

    List<MediaFile> findByUserIdAndMediaCategoryOrderByCreatedAtDesc(UUID userId, String mediaCategory);

    List<MediaFile> findByUserIdOrderByCreatedAtDesc(UUID userId);

    @Query("""
            SELECT DISTINCT m FROM MediaFile m
            JOIN SourceMediaLink l ON l.mediaFile.id = m.id
            WHERE m.user.id = :userId
              AND l.source.id = :sourceId
            ORDER BY m.createdAt DESC
            """)
    List<MediaFile> findRegisteredFilesBySourceId(@Param("userId") UUID userId, @Param("sourceId") UUID sourceId);

    @Query("""
            SELECT DISTINCT m FROM MediaFile m
            JOIN SourceMediaLink l ON l.mediaFile.id = m.id
            WHERE m.user.id = :userId
              AND m.mediaCategory = :mediaCategory
              AND l.source.id = :sourceId
            ORDER BY m.createdAt DESC
            """)
    List<MediaFile> findRegisteredFilesBySourceIdAndCategory(
            @Param("userId") UUID userId,
            @Param("sourceId") UUID sourceId,
            @Param("mediaCategory") String mediaCategory
    );

    @Query("""
            SELECT DISTINCT m FROM MediaFile m
            JOIN SourceMediaLink l ON l.mediaFile.id = m.id
            WHERE m.user.id = :userId
              AND m.mediaCategory = 'IMAGE'
              AND l.source.id = :sourceId
            ORDER BY m.createdAt DESC
            """)
    List<MediaFile> findRegisteredImagesBySourceId(@Param("userId") UUID userId, @Param("sourceId") UUID sourceId);

    @Query("""
            SELECT m FROM MediaFile m
            LEFT JOIN ImageMetadata im ON im.mediaFile.id = m.id
            WHERE m.user.id = :userId
              AND m.mediaCategory = 'IMAGE'
              AND (:sourceId IS NULL OR EXISTS (
                    SELECT 1 FROM SourceMediaLink l WHERE l.mediaFile.id = m.id AND l.source.id = :sourceId
              ))
              AND (:objectLabel IS NULL OR EXISTS (
                    SELECT 1 FROM DetectedObject d WHERE d.mediaFile.id = m.id AND LOWER(d.label) = :objectLabel
              ))
              AND (:searchPattern IS NULL
                    OR LOWER(m.fileName) LIKE :searchPattern
                    OR EXISTS (
                        SELECT 1 FROM DetectedObject d WHERE d.mediaFile.id = m.id AND LOWER(d.label) LIKE :searchPattern
                    )
                    OR EXISTS (
                        SELECT 1 FROM ImageDescription idesc WHERE idesc.mediaFile.id = m.id
                           AND (LOWER(idesc.descriptionText) LIKE :searchPattern OR LOWER(idesc.shortCaption) LIKE :searchPattern)
                    )
                    OR EXISTS (
                        SELECT 1 FROM MediaFileNoteLink nl JOIN nl.note pn
                        WHERE nl.mediaFile.id = m.id
                          AND (
                                LOWER(pn.noteText) LIKE :searchPattern
                                OR (pn.title IS NOT NULL AND LOWER(pn.title) LIKE :searchPattern)
                                OR (pn.placeContext IS NOT NULL AND LOWER(pn.placeContext) LIKE :searchPattern)
                          )
                    )
              )
              AND (
                    :filter = 'ALL'
                    OR (:filter = 'WITH_GPS' AND COALESCE(im.gpsLatitude, m.gpsLatitude) IS NOT NULL AND COALESCE(im.gpsLongitude, m.gpsLongitude) IS NOT NULL)
                    OR (:filter = 'WITH_EXIF' AND im.exifStatus IN ('EXTRACTED', 'PARTIAL'))
                    OR (:filter = 'MISSING_EXIF' AND (im.id IS NULL OR im.exifStatus IN ('NO_EXIF', 'CORRUPTED', 'PENDING')))
                    OR (:filter = 'NEEDS_PROCESSING' AND (im.id IS NULL OR im.exifStatus = 'PENDING'))
                    OR (:filter = 'WITH_OBJECTS' AND EXISTS (
                        SELECT 1 FROM DetectedObject d WHERE d.mediaFile.id = m.id
                    ))
                    OR (:filter = 'NEEDS_OBJECT_DETECTION' AND (m.objectDetectionStatus IS NULL OR m.objectDetectionStatus <> 'COMPLETED'))
                    OR (:filter = 'WITH_DESCRIPTIONS' AND EXISTS (
                        SELECT 1 FROM ImageDescription idesc WHERE idesc.mediaFile.id = m.id
                    ))
                    OR (:filter = 'NEEDS_DESCRIPTION' AND (m.descriptionStatus IS NULL OR m.descriptionStatus <> 'COMPLETED'))
              )
            ORDER BY COALESCE(im.capturedAt, m.exifCapturedAt, m.fileModifiedAt, m.createdAt) DESC
            """)
    Page<MediaFile> findRegisteredImages(
            @Param("userId") UUID userId,
            @Param("sourceId") UUID sourceId,
            @Param("filter") String filter,
            @Param("objectLabel") String objectLabel,
            @Param("searchPattern") String searchPattern,
            Pageable pageable
    );

    @Query("""
            SELECT m FROM MediaFile m
            LEFT JOIN ImageMetadata im ON im.mediaFile.id = m.id
            WHERE m.user.id = :userId
              AND (
                    (:category = 'MEDIA' AND m.mediaCategory IN ('IMAGE', 'VIDEO'))
                    OR (:category = 'ALL')
                    OR (m.mediaCategory = :category)
              )
              AND (:sourceId IS NULL OR EXISTS (
                    SELECT 1 FROM SourceMediaLink l WHERE l.mediaFile.id = m.id AND l.source.id = :sourceId
              ))
              AND (:objectLabel IS NULL OR EXISTS (
                    SELECT 1 FROM DetectedObject d WHERE d.mediaFile.id = m.id AND LOWER(d.label) = :objectLabel
              ))
              AND (:searchPattern IS NULL
                    OR LOWER(m.fileName) LIKE :searchPattern
                    OR EXISTS (
                        SELECT 1 FROM DetectedObject d WHERE d.mediaFile.id = m.id AND LOWER(d.label) LIKE :searchPattern
                    )
                    OR EXISTS (
                        SELECT 1 FROM ImageDescription idesc WHERE idesc.mediaFile.id = m.id
                           AND (LOWER(idesc.descriptionText) LIKE :searchPattern OR LOWER(idesc.shortCaption) LIKE :searchPattern)
                    )
                    OR EXISTS (
                        SELECT 1 FROM DetectedFace df JOIN df.personCluster pc
                        WHERE df.mediaFile.id = m.id AND pc.displayName IS NOT NULL AND LOWER(pc.displayName) LIKE :searchPattern
                    )
                    OR EXISTS (
                        SELECT 1 FROM MediaFileNoteLink nl JOIN nl.note pn
                        WHERE nl.mediaFile.id = m.id
                          AND (
                                LOWER(pn.noteText) LIKE :searchPattern
                                OR (pn.title IS NOT NULL AND LOWER(pn.title) LIKE :searchPattern)
                                OR (pn.placeContext IS NOT NULL AND LOWER(pn.placeContext) LIKE :searchPattern)
                          )
                    )
              )
              AND (
                    :filter = 'ALL'
                    OR (:filter = 'WITH_GPS' AND COALESCE(im.gpsLatitude, m.gpsLatitude) IS NOT NULL AND COALESCE(im.gpsLongitude, m.gpsLongitude) IS NOT NULL)
                    OR (:filter = 'WITH_EXIF' AND im.exifStatus IN ('EXTRACTED', 'PARTIAL'))
                    OR (:filter = 'MISSING_EXIF' AND m.mediaCategory = 'IMAGE' AND (im.id IS NULL OR im.exifStatus IN ('NO_EXIF', 'CORRUPTED', 'PENDING')))
                    OR (:filter = 'NEEDS_PROCESSING' AND m.mediaCategory = 'IMAGE' AND (im.id IS NULL OR im.exifStatus = 'PENDING'))
                    OR (:filter = 'WITH_OBJECTS' AND m.mediaCategory = 'IMAGE' AND EXISTS (
                        SELECT 1 FROM DetectedObject d WHERE d.mediaFile.id = m.id
                    ))
                    OR (:filter = 'NEEDS_OBJECT_DETECTION' AND m.mediaCategory = 'IMAGE' AND (m.objectDetectionStatus IS NULL OR m.objectDetectionStatus <> 'COMPLETED'))
                    OR (:filter = 'WITH_DESCRIPTIONS' AND EXISTS (
                        SELECT 1 FROM ImageDescription idesc WHERE idesc.mediaFile.id = m.id
                    ))
                    OR (:filter = 'NEEDS_DESCRIPTION' AND m.mediaCategory IN ('IMAGE', 'VIDEO', 'DOCUMENT', 'AUDIO') AND (m.descriptionStatus IS NULL OR m.descriptionStatus <> 'COMPLETED'))
                    OR (:filter = 'WITH_FACES' AND m.mediaCategory IN ('IMAGE', 'VIDEO') AND EXISTS (
                        SELECT 1 FROM DetectedFace df WHERE df.mediaFile.id = m.id
                    ))
                    OR (:filter = 'NEEDS_FACE_DETECTION' AND m.mediaCategory IN ('IMAGE', 'VIDEO') AND (m.faceDetectionStatus IS NULL OR m.faceDetectionStatus <> 'COMPLETED'))
              )
            ORDER BY COALESCE(im.capturedAt, m.exifCapturedAt, m.fileModifiedAt, m.createdAt) DESC
            """)
    Page<MediaFile> findRegisteredMedia(
            @Param("userId") UUID userId,
            @Param("category") String category,
            @Param("sourceId") UUID sourceId,
            @Param("filter") String filter,
            @Param("objectLabel") String objectLabel,
            @Param("searchPattern") String searchPattern,
            Pageable pageable
    );

    @Query("""
            SELECT m FROM MediaFile m
            LEFT JOIN ImageMetadata im ON im.mediaFile.id = m.id
            WHERE m.user.id = :userId
              AND (
                  EXISTS (
                      SELECT 1 FROM DetectedFace df WHERE df.mediaFile.id = m.id AND df.personCluster.id IN :clusterIds
                  )
                  OR EXISTS (
                      SELECT 1 FROM MediaPersonLink mpl WHERE mpl.mediaFile.id = m.id AND mpl.personCluster.id IN :clusterIds
                  )
              )
            ORDER BY COALESCE(im.capturedAt, m.exifCapturedAt, m.fileModifiedAt, m.createdAt) DESC
            """)
    Page<MediaFile> findByAnyPersonCluster(
            @Param("userId") UUID userId,
            @Param("clusterIds") List<UUID> clusterIds,
            Pageable pageable
    );

    @Query("""
            SELECT m FROM MediaFile m
            LEFT JOIN ImageMetadata im ON im.mediaFile.id = m.id
            WHERE m.user.id = :userId
              AND :clusterCount = (
                  SELECT COUNT(DISTINCT pc.id)
                  FROM PersonCluster pc
                  WHERE pc.id IN :clusterIds
                    AND (
                        EXISTS (
                            SELECT 1 FROM DetectedFace df WHERE df.mediaFile.id = m.id AND df.personCluster.id = pc.id
                        )
                        OR EXISTS (
                            SELECT 1 FROM MediaPersonLink mpl WHERE mpl.mediaFile.id = m.id AND mpl.personCluster.id = pc.id
                        )
                    )
              )
            ORDER BY COALESCE(im.capturedAt, m.exifCapturedAt, m.fileModifiedAt, m.createdAt) DESC
            """)
    Page<MediaFile> findByAllPersonClusters(
            @Param("userId") UUID userId,
            @Param("clusterIds") List<UUID> clusterIds,
            @Param("clusterCount") long clusterCount,
            Pageable pageable
    );

    @Query("SELECT m.mediaCategory, COUNT(m) FROM MediaFile m WHERE m.user.id = :userId GROUP BY m.mediaCategory")
    List<Object[]> countByCategoryForUser(@Param("userId") UUID userId);

    @Query("SELECT COUNT(m) FROM MediaFile m LEFT JOIN ImageMetadata im ON im.mediaFile.id = m.id WHERE m.user.id = :userId AND m.mediaCategory = 'IMAGE' AND (im.id IS NULL OR im.exifStatus = 'PENDING')")
    long countPendingImagesForUser(@Param("userId") UUID userId);

    @Query(value = """
            SELECT CAST(EXTRACT(YEAR FROM COALESCE(im.captured_at, m.exif_captured_at, m.file_modified_at, m.created_at)) AS INTEGER) AS yr,
                   m.media_category,
                   COUNT(*)
            FROM media_files m
            LEFT JOIN image_metadata im ON im.media_file_id = m.id
            WHERE m.user_id = :userId
            GROUP BY yr, m.media_category
            ORDER BY yr DESC
            """, nativeQuery = true)
    List<Object[]> summarizeYearsByUser(@Param("userId") UUID userId);

    @Query(value = """
            SELECT m.id, m.file_name, (im.thumbnail_status = 'READY' AND im.thumbnail_path IS NOT NULL) AS has_thumb
            FROM media_files m
            LEFT JOIN image_metadata im ON im.media_file_id = m.id
            WHERE m.user_id = :userId
              AND m.media_category = 'IMAGE'
              AND CAST(EXTRACT(YEAR FROM COALESCE(im.captured_at, m.exif_captured_at, m.file_modified_at, m.created_at)) AS INTEGER) = :year
            ORDER BY (CASE WHEN im.thumbnail_status = 'READY' THEN 0 ELSE 1 END),
                     COALESCE(im.captured_at, m.exif_captured_at, m.file_modified_at, m.created_at) DESC
            LIMIT 3
            """, nativeQuery = true)
    List<Object[]> findYearPreviewImages(@Param("userId") UUID userId, @Param("year") int year);
}
