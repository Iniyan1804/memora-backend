package com.memoryengine.ingestion;

import com.memoryengine.features.ingestion.hash.Sha256HashService;
import com.memoryengine.features.ingestion.metadata.FileTypeDetectorService;
import com.memoryengine.features.ingestion.metadata.MediaMetadataExtractorService;
import com.memoryengine.features.ingestion.scanner.RecursiveDirectoryScanner.ScannedEntry;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.entity.SourceMediaLink;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.repository.SourceMediaLinkRepository;
import com.memoryengine.features.media.service.ImageProcessingService;
import com.memoryengine.features.media.service.MediaIngestionService;
import com.memoryengine.features.media.service.MediaIngestionService.BatchOutcome;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.media.service.ObjectDetectionService;
import com.memoryengine.features.media.service.ObjectDetectionService.DetectionOutcome;
import com.memoryengine.features.media.service.ObjectDetectionService.SingleDetectionResult;
import com.memoryengine.features.memory.dto.MemorySourceDtos.RegisterSourceRequest;
import com.memoryengine.features.memory.model.MemorySource;
import com.memoryengine.features.memory.repository.MemoryRepository;
import com.memoryengine.features.memory.repository.MemorySourceRepository;
import com.memoryengine.features.memory.service.MemorySourceService;
import com.memoryengine.features.scan.repository.ScanJobRepository;
import com.memoryengine.features.user.model.User;
import com.memoryengine.features.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IngestionPipelineUnitTest {

    @Mock
    private MediaFileRepository mediaFileRepository;
    @Mock
    private SourceMediaLinkRepository linkRepository;
    @Mock
    private MemorySourceRepository sourceRepository;
    @Mock
    private MemoryRepository memoryRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private ScanJobRepository scanJobRepository;
    @Mock
    private ImageProcessingService imageProcessingService;
    @Mock
    private ObjectDetectionService objectDetectionService;

    private MediaIngestionService ingestionService;
    private MediaQueryService queryService;
    private MemorySourceService sourceService;
    private Sha256HashService sha256HashService;

    @BeforeEach
    void setUp() {
        sha256HashService = new Sha256HashService();
        ingestionService = new MediaIngestionService(
                new FileTypeDetectorService(),
                sha256HashService,
                new MediaMetadataExtractorService(),
                mediaFileRepository,
                linkRepository,
                sourceRepository
        );
        queryService = new MediaQueryService(sourceRepository, linkRepository, mediaFileRepository);
        sourceService = new MemorySourceService(sourceRepository, memoryRepository, userRepository, scanJobRepository);
    }

    @Test
    void detectsDuplicateBySha256WithoutCreatingSecondMediaFile(@TempDir Path tempDir) throws IOException {
        UUID userId = UUID.randomUUID();
        User user = mockUser(userId);
        MemorySource sourceB = mockSource(UUID.randomUUID(), user);

        Path imgPath = tempDir.resolve("duplicate.png");
        BufferedImage img = new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB);
        ImageIO.write(img, "png", imgPath.toFile());
        String expectedHash = sha256HashService.hashFile(imgPath);

        MediaFile canonical = new MediaFile();
        setId(canonical, UUID.randomUUID());

        when(linkRepository.findBySourceIdAndSourceFilePath(eq(sourceB.getId()), any())).thenReturn(Optional.empty());
        when(mediaFileRepository.findByUserIdAndSha256Hash(userId, expectedHash)).thenReturn(Optional.of(canonical));

        BasicFileAttributes attrs = Files.readAttributes(imgPath, BasicFileAttributes.class);
        BatchOutcome outcome = ingestionService.ingestDesktopBatch(user, sourceB, List.of(new ScannedEntry(imgPath, attrs)));

        assertEquals(1, outcome.duplicates());
        assertEquals(0, outcome.newlyIndexed());
        verify(mediaFileRepository, never()).save(any(MediaFile.class));
        verify(linkRepository).save(any(SourceMediaLink.class));
    }

    @Test
    void skipsUnchangedFileDuringIncrementalRescan(@TempDir Path tempDir) throws IOException {
        UUID userId = UUID.randomUUID();
        User user = mockUser(userId);
        MemorySource source = mockSource(UUID.randomUUID(), user);

        Path txtPath = tempDir.resolve("unchanged.txt");
        Files.writeString(txtPath, "hello");
        BasicFileAttributes attrs = Files.readAttributes(txtPath, BasicFileAttributes.class);

        SourceMediaLink existingLink = new SourceMediaLink();
        existingLink.setFileSize(attrs.size());
        existingLink.setFileModifiedAt(attrs.lastModifiedTime().toInstant());

        when(linkRepository.findBySourceIdAndSourceFilePath(eq(source.getId()), any()))
                .thenReturn(Optional.of(existingLink));

        BatchOutcome outcome = ingestionService.ingestDesktopBatch(user, source, List.of(new ScannedEntry(txtPath, attrs)));

        assertEquals(1, outcome.skipped());
        assertEquals(0, outcome.newlyIndexed());
        verify(mediaFileRepository, never()).findByUserIdAndSha256Hash(any(), any());
    }

    @Test
    void preventsDuplicateSourceRegistrationAndUnauthorizedAccess(@TempDir Path tempDir) {
        UUID ownerId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        User owner = mockUser(ownerId);

        when(userRepository.findById(ownerId)).thenReturn(Optional.of(owner));
        when(sourceRepository.findByUserIdAndRootPathIgnoreCase(eq(ownerId), any()))
                .thenReturn(Optional.of(mockSource(UUID.randomUUID(), owner)));

        ResponseStatusException conflict = assertThrows(ResponseStatusException.class, () ->
                sourceService.registerSource(
                        ownerId,
                        new RegisterSourceRequest("DESKTOP_PATH", "Temp", tempDir.toString(), false)
                )
        );
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());

        UUID sourceId = UUID.randomUUID();
        lenient().when(sourceRepository.findByIdAndUserId(sourceId, otherUserId)).thenReturn(Optional.empty());
        ResponseStatusException notFound = assertThrows(ResponseStatusException.class, () ->
                queryService.listSourceFiles(otherUserId, sourceId, null, org.springframework.data.domain.PageRequest.of(0, 10))
        );
        assertEquals(HttpStatus.NOT_FOUND, notFound.getStatusCode());
    }

    @Test
    void runsExifMetadataAndYoloDetectionByDefaultWhenAddingImages(@TempDir Path tempDir) throws IOException {
        UUID userId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        User user = mockUser(userId);
        MemorySource source = mockSource(UUID.randomUUID(), user);

        Path imgPath = tempDir.resolve("auto_detect.png");
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
        ImageIO.write(img, "png", imgPath.toFile());
        BasicFileAttributes attrs = Files.readAttributes(imgPath, BasicFileAttributes.class);

        MediaIngestionService autoService = new MediaIngestionService(
                new FileTypeDetectorService(),
                sha256HashService,
                new MediaMetadataExtractorService(),
                mediaFileRepository,
                linkRepository,
                sourceRepository,
                imageProcessingService,
                objectDetectionService
        );

        when(linkRepository.findBySourceIdAndSourceFilePath(eq(source.getId()), any())).thenReturn(Optional.empty());
        when(mediaFileRepository.findByUserIdAndSha256Hash(eq(userId), any())).thenReturn(Optional.empty());
        when(mediaFileRepository.save(any(MediaFile.class))).thenAnswer(inv -> {
            MediaFile saved = inv.getArgument(0);
            setId(saved, mediaId);
            return saved;
        });
        when(objectDetectionService.detectSingleImage(eq(userId), eq(mediaId), any(), eq(false)))
                .thenReturn(new SingleDetectionResult(DetectionOutcome.PROCESSED, 2));

        BatchOutcome outcome = autoService.ingestDesktopBatch(user, source, List.of(new ScannedEntry(imgPath, attrs)));

        assertEquals(1, outcome.newlyIndexed());
        verify(imageProcessingService).processFromPath(any(MediaFile.class), eq(imgPath), eq(false));
        verify(objectDetectionService).detectSingleImage(eq(userId), eq(mediaId), any(), eq(false));
    }

    private static User mockUser(UUID id) {
        User user = new User();
        setField(user, "id", id);
        return user;
    }

    private static MemorySource mockSource(UUID id, User user) {
        MemorySource source = new MemorySource();
        setField(source, "id", id);
        source.setUser(user);
        source.setFolderName("Test");
        source.setRootPath("C:\\Test");
        source.setEnabled(true);
        return source;
    }

    private static void setId(Object target, UUID id) {
        setField(target, "id", id);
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
