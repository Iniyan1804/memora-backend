package com.memoryengine.ingestion;

import com.memoryengine.features.media.dto.MediaDtos.ImageDescriptionBatchSummaryDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDetailDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;
import com.memoryengine.features.media.entity.ImageDescription;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.DetectedObjectRepository;
import com.memoryengine.features.media.repository.ImageDescriptionRepository;
import com.memoryengine.features.media.repository.ImageMetadataRepository;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.repository.SourceMediaLinkRepository;
import com.memoryengine.features.media.service.AiVisionClient;
import com.memoryengine.features.media.service.AiVisionClient.AiImageDescriptionResponse;
import com.memoryengine.features.media.service.ImageDescriptionService;
import com.memoryengine.features.media.service.ImageDescriptionService.DescriptionOutcome;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.memory.repository.MemorySourceRepository;
import com.memoryengine.features.user.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import tools.jackson.databind.ObjectMapper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ImageDescriptionStep4Test {

    @Mock
    private AiVisionClient aiVisionClient;
    @Mock
    private ImageDescriptionRepository imageDescriptionRepository;
    @Mock
    private MediaFileRepository mediaFileRepository;
    @Mock
    private SourceMediaLinkRepository linkRepository;
    @Mock
    private MemorySourceRepository sourceRepository;
    @Mock
    private ImageMetadataRepository imageMetadataRepository;
    @Mock
    private DetectedObjectRepository detectedObjectRepository;

    private ImageDescriptionService imageDescriptionService;
    private MediaQueryService mediaQueryService;

    @BeforeEach
    void setUp() {
        imageDescriptionService = new ImageDescriptionService(
                aiVisionClient,
                imageDescriptionRepository,
                mediaFileRepository,
                linkRepository
        );
        mediaQueryService = new MediaQueryService(
                sourceRepository,
                linkRepository,
                mediaFileRepository,
                imageMetadataRepository,
                detectedObjectRepository,
                imageDescriptionRepository,
                null,
                new ObjectMapper()
        );
    }

    @Test
    void describesImageOnceAndSkipsUnchangedSha256UnlessForced(@TempDir Path tempDir) throws IOException {
        Path imgPath = tempDir.resolve("courtyard.png");
        BufferedImage img = new BufferedImage(320, 240, BufferedImage.TYPE_INT_RGB);
        ImageIO.write(img, "png", imgPath.toFile());

        UUID userId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        User user = new User();
        setField(user, "id", userId);

        String sha256 = "b".repeat(64);
        MediaFile media = buildImage(mediaId, user, "courtyard.png", imgPath.toString(), sha256);

        when(mediaFileRepository.findByIdAndUserId(mediaId, userId)).thenReturn(Optional.of(media));
        when(imageDescriptionRepository.findByMediaFileIdAndUserId(mediaId, userId)).thenReturn(Optional.empty());
        when(aiVisionClient.describeImage(eq("courtyard.png"), eq("image/png"), any(byte[].class), eq("both")))
                .thenReturn(new AiImageDescriptionResponse(
                        "microsoft/Florence-2-base",
                        "local-florence-2",
                        "cpu",
                        "People walking outside a sandstone building.",
                        "The image shows a group of people walking along a walkway in front of an arched sandstone building.",
                        true,
                        320,
                        240,
                        185.4
                ));

        DescriptionOutcome first = imageDescriptionService.describeSingleImage(userId, mediaId, null, false, "both");
        assertEquals(DescriptionOutcome.PROCESSED, first);
        assertEquals("COMPLETED", media.getDescriptionStatus());
        assertNotNull(media.getDescribedAt());

        ArgumentCaptor<ImageDescription> savedCaptor = ArgumentCaptor.forClass(ImageDescription.class);
        verify(imageDescriptionRepository).save(savedCaptor.capture());
        ImageDescription saved = savedCaptor.getValue();
        assertEquals("People walking outside a sandstone building.", saved.getShortCaption());
        assertTrue(saved.getDescriptionText().contains("arched sandstone building"));
        assertEquals("microsoft/Florence-2-base", saved.getModelName());
        assertEquals("local-florence-2", saved.getProvider());
        assertTrue(saved.isAiGenerated());
        assertEquals(sha256, saved.getDescribedSha256());

        // Subsequent call without hash change skips AI inference
        when(imageDescriptionRepository.findByMediaFileIdAndUserId(mediaId, userId)).thenReturn(Optional.of(saved));
        DescriptionOutcome second = imageDescriptionService.describeSingleImage(userId, mediaId, null, false, "both");
        assertEquals(DescriptionOutcome.SKIPPED_UNCHANGED, second);
        verify(aiVisionClient, times(1)).describeImage(any(), any(), any(), any());

        // Forced call re-runs AI inference
        DescriptionOutcome forced = imageDescriptionService.describeSingleImage(userId, mediaId, null, true, "both");
        assertEquals(DescriptionOutcome.PROCESSED, forced);
        verify(aiVisionClient, times(2)).describeImage(any(), any(), any(), any());
    }

    @Test
    void recordsFailureSafelyWhenAiServiceOrImageFails(@TempDir Path tempDir) throws IOException {
        Path imgPath = tempDir.resolve("corrupted.jpg");
        java.nio.file.Files.writeString(imgPath, "not-valid-image-bytes");

        UUID userId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        User user = new User();
        setField(user, "id", userId);

        MediaFile media = buildImage(mediaId, user, "corrupted.jpg", imgPath.toString(), "c".repeat(64));

        when(mediaFileRepository.findByIdAndUserId(mediaId, userId)).thenReturn(Optional.of(media));
        when(aiVisionClient.describeImage(eq("corrupted.jpg"), eq("image/jpeg"), any(byte[].class), eq("both")))
                .thenThrow(new IllegalStateException("AI image description request failed: 422 Unprocessable Entity"));

        DescriptionOutcome outcome = imageDescriptionService.describeSingleImage(userId, mediaId, null, false, "both");
        assertEquals(DescriptionOutcome.FAILED, outcome);
        assertEquals("FAILED", media.getDescriptionStatus());
        assertNotNull(media.getDescriptionError());
        assertTrue(media.getDescriptionError().contains("422"));
        verify(imageDescriptionRepository, never()).save(any());
    }

    @Test
    void batchDescribeAndQueryServiceExposeAiDescriptionsAndSearch(@TempDir Path tempDir) throws IOException {
        Path imgPath = tempDir.resolve("temple.png");
        BufferedImage img = new BufferedImage(128, 128, BufferedImage.TYPE_INT_RGB);
        ImageIO.write(img, "png", imgPath.toFile());

        UUID userId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        User user = new User();
        setField(user, "id", userId);

        MediaFile pending = buildImage(mediaId, user, "temple.png", imgPath.toString(), "d".repeat(64));
        MediaFile unchanged = buildImage(UUID.randomUUID(), user, "done.png", imgPath.toString(), "e".repeat(64));
        unchanged.setDescriptionStatus("COMPLETED");
        ImageDescription existingDesc = new ImageDescription();
        setField(existingDesc, "id", UUID.randomUUID());
        existingDesc.setMediaFile(unchanged);
        existingDesc.setUser(user);
        existingDesc.setShortCaption("A quiet garden.");
        existingDesc.setDescriptionText("A quiet garden with green trees.");
        existingDesc.setModelName("microsoft/Florence-2-base");
        existingDesc.setProvider("local-florence-2");
        existingDesc.setAiGenerated(true);
        existingDesc.setDescribedSha256("e".repeat(64));

        when(mediaFileRepository.findByUserIdAndMediaCategoryOrderByCreatedAtDesc(userId, "IMAGE"))
                .thenReturn(List.of(pending, unchanged));
        when(imageDescriptionRepository.findByMediaFileIdAndUserId(unchanged.getId(), userId))
                .thenReturn(Optional.of(existingDesc));
        when(imageDescriptionRepository.findByMediaFileIdAndUserId(mediaId, userId))
                .thenReturn(Optional.empty());
        when(aiVisionClient.describeImage(eq("temple.png"), eq("image/png"), any(byte[].class), eq("both")))
                .thenReturn(new AiImageDescriptionResponse(
                        "microsoft/Florence-2-base",
                        "local-florence-2",
                        "cpu",
                        "An ancient stone palace.",
                        "An ancient stone palace courtyard under a clear sky.",
                        true,
                        128,
                        128,
                        120.0
                ));

        ImageDescriptionBatchSummaryDto summary = imageDescriptionService.describeRegisteredImages(userId, null, false, "both");
        assertEquals(2, summary.totalImages());
        assertEquals(1, summary.processedCount());
        assertEquals(1, summary.skippedUnchangedCount());
        assertEquals(0, summary.failedCount());

        // Verify MediaQueryService includes ImageDescriptionDto in details and search
        when(mediaFileRepository.findByIdAndUserId(unchanged.getId(), userId)).thenReturn(Optional.of(unchanged));
        when(linkRepository.findByMediaFileIdAndUserId(unchanged.getId(), userId)).thenReturn(List.of());
        MediaFileDetailDto detail = mediaQueryService.getImageDetail(userId, unchanged.getId());
        assertNotNull(detail.file().imageDescription());
        assertEquals("A quiet garden.", detail.file().imageDescription().shortCaption());
        assertTrue(detail.file().imageDescription().isAiGenerated());

        PageRequest pageable = PageRequest.of(0, 12);
        when(mediaFileRepository.findRegisteredImages(userId, null, "WITH_DESCRIPTIONS", null, "%garden%", pageable))
                .thenReturn(new PageImpl<>(List.of(unchanged), pageable, 1));
        when(imageDescriptionRepository.findByMediaFileIdInAndUserId(List.of(unchanged.getId()), userId))
                .thenReturn(List.of(existingDesc));

        Page<MediaFileDto> result = mediaQueryService.listRegisteredImages(userId, null, "WITH_DESCRIPTIONS", null, "garden", pageable);
        assertEquals(1, result.getTotalElements());
        assertEquals("A quiet garden with green trees.", result.getContent().get(0).imageDescription().descriptionText());
    }

    private static MediaFile buildImage(UUID id, User user, String fileName, String path, String sha256) {
        MediaFile media = new MediaFile();
        setField(media, "id", id);
        media.setUser(user);
        media.setFileName(fileName);
        media.setNormalizedPath(path);
        media.setExtension(fileName.endsWith(".jpg") ? "jpg" : "png");
        media.setMediaCategory("IMAGE");
        media.setMimeType(fileName.endsWith(".jpg") ? "image/jpeg" : "image/png");
        media.setFileSize(1024L);
        media.setSha256Hash(sha256);
        return media;
    }

    private static void setField(Object target, String fieldName, Object value) {
        try {
            Field f = target.getClass().getDeclaredField(fieldName);
            f.setAccessible(true);
            f.set(target, value);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
