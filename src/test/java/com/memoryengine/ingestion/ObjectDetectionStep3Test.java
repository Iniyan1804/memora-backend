package com.memoryengine.ingestion;

import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;
import com.memoryengine.features.media.dto.MediaDtos.ObjectDetectionBatchSummaryDto;
import com.memoryengine.features.media.dto.MediaDtos.ObjectLabelSummaryDto;
import com.memoryengine.features.media.entity.DetectedObject;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.DetectedObjectRepository;
import com.memoryengine.features.media.repository.ImageMetadataRepository;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.repository.SourceMediaLinkRepository;
import com.memoryengine.features.media.service.AiVisionClient;
import com.memoryengine.features.media.service.AiVisionClient.AiDetectionItem;
import com.memoryengine.features.media.service.AiVisionClient.AiObjectDetectionResponse;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.media.service.ObjectDetectionService;
import com.memoryengine.features.media.service.ObjectDetectionService.DetectionOutcome;
import com.memoryengine.features.media.service.ObjectDetectionService.SingleDetectionResult;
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
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ObjectDetectionStep3Test {

    @Mock
    private AiVisionClient aiVisionClient;
    @Mock
    private DetectedObjectRepository detectedObjectRepository;
    @Mock
    private MediaFileRepository mediaFileRepository;
    @Mock
    private SourceMediaLinkRepository linkRepository;
    @Mock
    private MemorySourceRepository sourceRepository;
    @Mock
    private ImageMetadataRepository imageMetadataRepository;

    private ObjectDetectionService objectDetectionService;
    private MediaQueryService mediaQueryService;

    @BeforeEach
    void setUp() {
        objectDetectionService = new ObjectDetectionService(
                aiVisionClient,
                detectedObjectRepository,
                mediaFileRepository,
                linkRepository
        );
        mediaQueryService = new MediaQueryService(
                sourceRepository,
                linkRepository,
                mediaFileRepository,
                imageMetadataRepository,
                detectedObjectRepository,
                null,
                new ObjectMapper()
        );
    }

    @Test
    void detectsMultipleObjectsAndAvoidsReprocessingUnchangedImages(@TempDir Path tempDir) throws IOException {
        Path imgPath = tempDir.resolve("street.png");
        BufferedImage img = new BufferedImage(640, 480, BufferedImage.TYPE_INT_RGB);
        ImageIO.write(img, "png", imgPath.toFile());

        UUID userId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        User user = new User();
        setField(user, "id", userId);

        MediaFile media = buildImage(mediaId, user, "street.png", imgPath.toString(), "a".repeat(64));

        when(mediaFileRepository.findByIdAndUserId(mediaId, userId)).thenReturn(Optional.of(media));
        when(mediaFileRepository.save(any(MediaFile.class))).thenAnswer(inv -> inv.getArgument(0));
        when(aiVisionClient.detectObjects(eq("street.png"), eq("image/png"), any()))
                .thenReturn(new AiObjectDetectionResponse(
                        "yolov8n.pt",
                        640,
                        480,
                        42.5,
                        List.of(
                                new AiDetectionItem("person", "people", 0.92, 10, 20, 120, 300, 0.015, 0.041, 0.187, 0.625),
                                new AiDetectionItem("car", "vehicles", 0.87, 200, 180, 500, 420, 0.312, 0.375, 0.781, 0.875)
                        )
                ));

        SingleDetectionResult first = objectDetectionService.detectSingleImage(userId, mediaId, null, false);
        assertEquals(DetectionOutcome.PROCESSED, first.outcome());
        assertEquals(2, first.detectedCount());
        assertEquals("COMPLETED", media.getObjectDetectionStatus());
        assertEquals("yolov8n.pt", media.getObjectDetectionModel());
        assertEquals("a".repeat(64), media.getObjectDetectedSha256());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DetectedObject>> captor = ArgumentCaptor.forClass(List.class);
        verify(detectedObjectRepository).saveAll(captor.capture());
        assertEquals(2, captor.getValue().size());
        assertEquals("person", captor.getValue().get(0).getLabel());
        assertEquals("car", captor.getValue().get(1).getLabel());

        // Second call without force skips unchanged image
        when(detectedObjectRepository.findByMediaFileIdAndUserIdOrderByConfidenceDesc(mediaId, userId))
                .thenReturn(captor.getValue());
        SingleDetectionResult second = objectDetectionService.detectSingleImage(userId, mediaId, null, false);
        assertEquals(DetectionOutcome.SKIPPED_UNCHANGED, second.outcome());
        assertEquals(2, second.detectedCount());
        verify(aiVisionClient).detectObjects(any(), any(), any()); // still invoked only once
    }

    @Test
    void handlesCorruptedImageOrAiFailureSafely(@TempDir Path tempDir) throws IOException {
        Path badPath = tempDir.resolve("corrupted.jpg");
        java.nio.file.Files.writeString(badPath, "corrupted bytes");

        UUID userId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        User user = new User();
        setField(user, "id", userId);

        MediaFile media = buildImage(mediaId, user, "corrupted.jpg", badPath.toString(), "b".repeat(64));

        when(mediaFileRepository.findByUserIdAndMediaCategoryOrderByCreatedAtDesc(userId, "IMAGE"))
                .thenReturn(List.of(media));
        when(mediaFileRepository.save(any(MediaFile.class))).thenAnswer(inv -> inv.getArgument(0));
        when(aiVisionClient.detectObjects(any(), any(), any()))
                .thenThrow(new IllegalStateException("422 Unprocessable Entity: Corrupted image"));

        ObjectDetectionBatchSummaryDto summary = objectDetectionService.detectObjectsForRegisteredImages(userId, null, false);
        assertEquals(1, summary.totalImages());
        assertEquals(0, summary.processedCount());
        assertEquals(1, summary.failedCount());
        assertEquals("FAILED", media.getObjectDetectionStatus());
        assertNotNull(media.getObjectDetectionError());
        verify(detectedObjectRepository, never()).saveAll(any());
    }

    @Test
    void searchesRegisteredImagesByObjectLabelAndSummarizesLabels() {
        UUID userId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        User user = new User();
        setField(user, "id", userId);

        MediaFile media = buildImage(mediaId, user, "park.jpg", "C:\\Photos\\park.jpg", "c".repeat(64));
        media.setObjectDetectionStatus("COMPLETED");
        media.setObjectDetectionModel("yolov8n.pt");

        DetectedObject dog = new DetectedObject();
        setField(dog, "id", UUID.randomUUID());
        dog.setMediaFile(media);
        dog.setUser(user);
        dog.setLabel("dog");
        dog.setCategory("animals");
        dog.setConfidence(0.95);
        dog.setBboxX1(50);
        dog.setBboxY1(60);
        dog.setBboxX2(250);
        dog.setBboxY2(320);
        dog.setNormX1(0.1);
        dog.setNormY1(0.12);
        dog.setNormX2(0.5);
        dog.setNormY2(0.66);
        dog.setModelName("yolov8n.pt");
        dog.setDetectedSha256("c".repeat(64));

        when(mediaFileRepository.findRegisteredImages(
                eq(userId), eq(null), eq("ALL"), eq("dog"), eq("%dog%"), any()))
                .thenReturn(new PageImpl<>(List.of(media)));
        when(imageMetadataRepository.findByMediaFileIdInAndUserId(List.of(mediaId), userId))
                .thenReturn(List.of());
        when(detectedObjectRepository.findByMediaFileIdInAndUserIdOrderByConfidenceDesc(List.of(mediaId), userId))
                .thenReturn(List.of(dog));
        when(detectedObjectRepository.summarizeLabelsByUser(userId))
                .thenReturn(List.<Object[]>of(new Object[]{"dog", "animals", 3L}));

        Page<MediaFileDto> page = mediaQueryService.listRegisteredImages(
                userId, null, "ALL", "dog", "dog", PageRequest.of(0, 12)
        );
        assertEquals(1, page.getTotalElements());
        assertEquals(1, page.getContent().get(0).detectedObjects().size());
        assertEquals("dog", page.getContent().get(0).detectedObjects().get(0).label());

        List<ObjectLabelSummaryDto> labels = objectDetectionService.listDetectedObjectLabels(userId);
        assertEquals(1, labels.size());
        assertEquals("dog", labels.get(0).label());
        assertEquals(3L, labels.get(0).imageCount());
    }

    private static MediaFile buildImage(UUID id, User user, String name, String path, String sha) {
        MediaFile file = new MediaFile();
        setField(file, "id", id);
        file.setUser(user);
        file.setFileName(name);
        file.setNormalizedPath(path);
        file.setExtension("png");
        file.setMediaCategory("IMAGE");
        file.setMimeType("image/png");
        file.setFileSize(1024);
        file.setSha256Hash(sha);
        return file;
    }

    private static void setField(Object target, String name, Object value) {
        try {
            var f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }
}
