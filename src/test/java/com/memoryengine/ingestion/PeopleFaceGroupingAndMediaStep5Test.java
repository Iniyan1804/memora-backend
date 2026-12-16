package com.memoryengine.ingestion;

import com.memoryengine.features.ingestion.metadata.ImageThumbnailService;
import com.memoryengine.features.media.dto.MediaDtos.DetectedFaceDto;
import com.memoryengine.features.media.dto.MediaDtos.PersonClusterDto;
import com.memoryengine.features.media.entity.DetectedFace;
import com.memoryengine.features.media.entity.ImageDescription;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.entity.MediaPersonLink;
import com.memoryengine.features.media.entity.PersonCluster;
import com.memoryengine.features.media.repository.DetectedFaceRepository;
import com.memoryengine.features.media.repository.ImageDescriptionRepository;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.repository.MediaPersonLinkRepository;
import com.memoryengine.features.media.repository.PersonClusterRepository;
import com.memoryengine.features.media.repository.SourceMediaLinkRepository;
import com.memoryengine.features.media.service.AiVisionClient;
import com.memoryengine.features.media.service.AiVisionClient.AiFaceDetectionResponse;
import com.memoryengine.features.media.service.AiVisionClient.AiFaceItem;
import com.memoryengine.features.media.service.AiVisionClient.AiMediaDescriptionResponse;
import com.memoryengine.features.media.service.FaceGroupingService;
import com.memoryengine.features.media.service.FaceGroupingService.FaceDetectionOutcome;
import com.memoryengine.features.media.service.FaceGroupingService.SingleFaceDetectionResult;
import com.memoryengine.features.media.service.ImageDescriptionService;
import com.memoryengine.features.media.service.ImageDescriptionService.DescriptionOutcome;
import com.memoryengine.features.user.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PeopleFaceGroupingAndMediaStep5Test {

    @TempDir
    Path tempDir;

    @Mock
    private AiVisionClient aiVisionClient;
    @Mock
    private ImageDescriptionRepository imageDescriptionRepository;
    @Mock
    private DetectedFaceRepository detectedFaceRepository;
    @Mock
    private PersonClusterRepository personClusterRepository;
    @Mock
    private MediaFileRepository mediaFileRepository;
    @Mock
    private SourceMediaLinkRepository linkRepository;
    @Mock
    private MediaPersonLinkRepository personLinkRepository;

    private ImageDescriptionService descriptionService;
    private FaceGroupingService faceGroupingService;

    @BeforeEach
    void setUp() {
        ImageThumbnailService thumbnailService = new ImageThumbnailService(tempDir.resolve("thumbs").toString());
        descriptionService = new ImageDescriptionService(
                aiVisionClient,
                imageDescriptionRepository,
                mediaFileRepository,
                linkRepository
        );
        faceGroupingService = new FaceGroupingService(
                aiVisionClient,
                detectedFaceRepository,
                personClusterRepository,
                mediaFileRepository,
                linkRepository,
                personLinkRepository,
                thumbnailService,
                new ObjectMapper()
        );
    }

    @Test
    void describesVideoDocumentAndAudioFilesSafely(@TempDir Path workDir) throws IOException {
        UUID userId = UUID.randomUUID();
        User user = new User();
        setField(user, "id", userId);

        Path videoPath = workDir.resolve("trip.mp4");
        Path docPath = workDir.resolve("notes.txt");
        Path audioPath = workDir.resolve("memo.wav");
        Files.writeString(videoPath, "fake-video");
        Files.writeString(docPath, "Mysore trip itinerary day 1 visit palace.");
        Files.writeString(audioPath, "fake-audio");

        UUID videoId = UUID.randomUUID();
        MediaFile videoFile = buildMedia(videoId, user, "trip.mp4", videoPath.toString(), "VIDEO", "video/mp4", "1".repeat(64));
        UUID docId = UUID.randomUUID();
        MediaFile docFile = buildMedia(docId, user, "notes.txt", docPath.toString(), "DOCUMENT", "text/plain", "2".repeat(64));
        UUID audioId = UUID.randomUUID();
        MediaFile audioFile = buildMedia(audioId, user, "memo.wav", audioPath.toString(), "AUDIO", "audio/wav", "3".repeat(64));

        when(mediaFileRepository.findByIdAndUserId(videoId, userId)).thenReturn(Optional.of(videoFile));
        when(mediaFileRepository.findByIdAndUserId(docId, userId)).thenReturn(Optional.of(docFile));
        when(mediaFileRepository.findByIdAndUserId(audioId, userId)).thenReturn(Optional.of(audioFile));
        when(imageDescriptionRepository.findByMediaFileIdAndUserId(any(), eq(userId))).thenReturn(Optional.empty());

        when(aiVisionClient.describeVideo(eq("trip.mp4"), eq("video/mp4"), eq(videoPath.toString()), eq(null)))
                .thenReturn(new AiMediaDescriptionResponse("VIDEO", "microsoft/Florence-2-base", "local-florence-2-video", "cuda",
                        "Friends walking by a lakeside pier.", "[0:02] Friends walking by a lakeside pier.", true, 210.0));
        when(aiVisionClient.describeDocument(eq("notes.txt"), eq("text/plain"), any(byte[].class)))
                .thenReturn(new AiMediaDescriptionResponse("DOCUMENT", "text-summarizer", "local-text-extractor", "cpu",
                        "Text document (~7 words): Mysore trip itinerary...", "Text document 'notes.txt', 7 words.", true, 5.0));
        when(aiVisionClient.describeAudio(eq("memo.wav"), eq("audio/wav"), eq(audioPath.toString()), eq(null)))
                .thenReturn(new AiMediaDescriptionResponse("AUDIO", "faster-whisper-base", "local-faster-whisper", "cuda",
                        "Audio (en, 12.0s): Remember to bring tickets.", "Audio transcription (en, 12.0s): [0:00] Remember to bring tickets.", true, 180.0));

        assertEquals(DescriptionOutcome.PROCESSED, descriptionService.describeSingleFile(userId, videoId, null, false, "both"));
        assertEquals(DescriptionOutcome.PROCESSED, descriptionService.describeSingleFile(userId, docId, null, false, "both"));
        assertEquals(DescriptionOutcome.PROCESSED, descriptionService.describeSingleFile(userId, audioId, null, false, "both"));

        ArgumentCaptor<ImageDescription> captor = ArgumentCaptor.forClass(ImageDescription.class);
        verify(imageDescriptionRepository, atLeastOnce()).save(captor.capture());
        List<String> cats = captor.getAllValues().stream().map(ImageDescription::getMediaCategory).toList();
        assertTrue(cats.containsAll(List.of("VIDEO", "DOCUMENT", "AUDIO")));
    }

    @Test
    void clustersFacesAcrossPhotosAndSupportsRenameMergeAndSplit(@TempDir Path workDir) throws IOException {
        UUID userId = UUID.randomUUID();
        User user = new User();
        setField(user, "id", userId);

        Path imgPath = workDir.resolve("friends.jpg");
        Files.write(imgPath, new byte[]{1, 2, 3, 4});
        UUID mediaId = UUID.randomUUID();
        MediaFile photo = buildMedia(mediaId, user, "friends.jpg", imgPath.toString(), "IMAGE", "image/jpeg", "4".repeat(64));

        UUID existingClusterId = UUID.randomUUID();
        PersonCluster existingCluster = new PersonCluster();
        setField(existingCluster, "id", existingClusterId);
        existingCluster.setUser(user);
        existingCluster.setDisplayName("Arjun");
        existingCluster.setConfirmed(true);
        existingCluster.setCentroidJson("[1.0, 0.0, 0.0]");

        String tinyJpegB64 = Base64.getEncoder().encodeToString(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});
        when(mediaFileRepository.findByIdAndUserId(mediaId, userId)).thenReturn(Optional.of(photo));
        when(detectedFaceRepository.findByMediaFileIdAndUserIdOrderByConfidenceDesc(mediaId, userId)).thenReturn(List.of());
        when(personClusterRepository.findByUserIdOrderByConfirmedDescFaceCountDescUpdatedAtDesc(userId))
                .thenReturn(new java.util.ArrayList<>(List.of(existingCluster)));
        when(personClusterRepository.findByIdAndUserId(existingClusterId, userId)).thenReturn(Optional.of(existingCluster));
        when(aiVisionClient.detectFaces(eq("friends.jpg"), eq("image/jpeg"), any(byte[].class)))
                .thenReturn(new AiFaceDetectionResponse(
                        "buffalo_l", "cuda", 800, 600, 42.0,
                        List.of(new AiFaceItem(100, 100, 220, 220, 0.125, 0.16, 0.275, 0.36, 0.96, 0.88,
                                List.of(0.99, 0.05, 0.0), tinyJpegB64, null))
                ));

        DetectedFace savedFace = new DetectedFace();
        UUID faceId = UUID.randomUUID();
        setField(savedFace, "id", faceId);
        savedFace.setMediaFile(photo);
        savedFace.setUser(user);
        savedFace.setPersonCluster(existingCluster);
        savedFace.setEmbeddingJson("[0.99, 0.05, 0.0]");
        when(personClusterRepository.save(any(PersonCluster.class))).thenAnswer(inv -> {
            PersonCluster arg = inv.getArgument(0);
            if (arg.getId() == null) {
                setField(arg, "id", UUID.randomUUID());
            }
            return arg;
        });
        when(detectedFaceRepository.save(any(DetectedFace.class))).thenReturn(savedFace);
        when(detectedFaceRepository.findByPersonClusterIdAndUserIdOrderByQualityScoreDesc(existingClusterId, userId))
                .thenReturn(List.of(savedFace));

        SingleFaceDetectionResult res = faceGroupingService.detectFacesSingleFile(userId, mediaId, null, false);
        assertEquals(FaceDetectionOutcome.PROCESSED, res.outcome());
        assertEquals(1, res.detectedCount());
        assertEquals("COMPLETED", photo.getFaceDetectionStatus());
        assertNotNull(savedFace.getFaceThumbnailPath());

        // Rename, Categorize & Split ("Not this person")
        PersonClusterDto renamed = faceGroupingService.updatePersonCluster(userId, existingClusterId, "Arjun K", "Friends", false);
        assertEquals("Arjun K", renamed.displayName());
        assertEquals("Friends", renamed.category());
        assertTrue(renamed.confirmed());

        // Single-copy manual shared link across multiple people without duplicating files
        when(personLinkRepository.findByMediaFileIdAndPersonClusterIdAndUserId(mediaId, existingClusterId, userId))
                .thenReturn(Optional.empty());
        when(personLinkRepository.save(any(MediaPersonLink.class))).thenAnswer(inv -> inv.getArgument(0));
        when(personLinkRepository.findByPersonClusterIdAndUserId(existingClusterId, userId))
                .thenReturn(List.of());
        PersonClusterDto afterLink = faceGroupingService.linkPersonToMedia(userId, existingClusterId, mediaId);
        assertEquals(existingClusterId, afterLink.id());
        verify(personLinkRepository).save(any(MediaPersonLink.class));

        UUID splitClusterId = UUID.randomUUID();
        PersonCluster splitCluster = new PersonCluster();
        setField(splitCluster, "id", splitClusterId);
        splitCluster.setUser(user);
        when(detectedFaceRepository.findByIdAndUserId(faceId, userId)).thenReturn(Optional.of(savedFace));
        when(personClusterRepository.save(any(PersonCluster.class))).thenAnswer(inv -> {
            PersonCluster arg = inv.getArgument(0);
            if (arg.getId() == null) {
                setField(arg, "id", splitClusterId);
            }
            return arg;
        });
        when(detectedFaceRepository.findByPersonClusterIdAndUserIdOrderByQualityScoreDesc(splitClusterId, userId))
                .thenReturn(List.of(savedFace));

        DetectedFaceDto reassigned = faceGroupingService.reassignFace(userId, faceId, null);
        assertTrue(reassigned.userVerified());
        assertEquals(splitClusterId, reassigned.personClusterId());
    }

    @Test
    void mergesBatchDuplicateClustersIntoTarget() {
        UUID userId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        UUID dup1Id = UUID.randomUUID();
        UUID dup2Id = UUID.randomUUID();

        PersonCluster target = new PersonCluster();
        setField(target, "id", targetId);
        target.setDisplayName("Iniyan");

        PersonCluster dup1 = new PersonCluster();
        setField(dup1, "id", dup1Id);
        PersonCluster dup2 = new PersonCluster();
        setField(dup2, "id", dup2Id);

        when(personClusterRepository.findByIdAndUserId(targetId, userId)).thenReturn(Optional.of(target));
        when(personClusterRepository.findByIdAndUserId(dup1Id, userId)).thenReturn(Optional.of(dup1));
        when(personClusterRepository.findByIdAndUserId(dup2Id, userId)).thenReturn(Optional.of(dup2));
        when(detectedFaceRepository.findByPersonClusterIdAndUserIdOrderByQualityScoreDesc(any(), eq(userId)))
                .thenReturn(List.of());
        when(personLinkRepository.findByPersonClusterIdAndUserId(any(), eq(userId)))
                .thenReturn(List.of());

        PersonClusterDto result = faceGroupingService.mergeBatchClusters(userId, List.of(dup1Id, dup2Id, targetId), targetId);
        assertEquals(targetId, result.id());
        assertEquals("Iniyan", result.displayName());
        verify(personClusterRepository).delete(dup1);
        verify(personClusterRepository).delete(dup2);
    }

    @Test
    void autoMergesDuplicatesWhileBlockingCoOccurringFacesInSamePhoto() {
        UUID userId = UUID.randomUUID();
        UUID sharedMediaId = UUID.randomUUID();
        UUID anchorId = UUID.randomUUID();
        UUID duplicateId = UUID.randomUUID();
        UUID coOccurId = UUID.randomUUID();

        PersonCluster anchor = new PersonCluster();
        setField(anchor, "id", anchorId);
        anchor.setDisplayName("Iniyan");
        anchor.setConfirmed(true);
        anchor.setCentroidJson("[1.0, 0.0]");

        PersonCluster duplicate = new PersonCluster();
        setField(duplicate, "id", duplicateId);
        duplicate.setConfirmed(false);
        duplicate.setCentroidJson("[0.95, 0.05]");

        PersonCluster coOccur = new PersonCluster();
        setField(coOccur, "id", coOccurId);
        coOccur.setConfirmed(false);
        coOccur.setCentroidJson("[0.92, 0.08]");

        MediaFile sharedPhoto = new MediaFile();
        setField(sharedPhoto, "id", sharedMediaId);

        DetectedFace fAnchor = new DetectedFace();
        setField(fAnchor, "id", UUID.randomUUID());
        fAnchor.setMediaFile(sharedPhoto);
        fAnchor.setPersonCluster(anchor);
        fAnchor.setQualityScore(0.9);
        fAnchor.setConfidence(0.95);
        fAnchor.setEmbeddingJson("[1.0, 0.0]");

        DetectedFace fCoOccur = new DetectedFace();
        setField(fCoOccur, "id", UUID.randomUUID());
        fCoOccur.setMediaFile(sharedPhoto);
        fCoOccur.setPersonCluster(coOccur);
        fCoOccur.setQualityScore(0.88);
        fCoOccur.setConfidence(0.94);
        fCoOccur.setEmbeddingJson("[0.92, 0.08]");

        DetectedFace fDup = new DetectedFace();
        setField(fDup, "id", UUID.randomUUID());
        fDup.setPersonCluster(duplicate);
        fDup.setQualityScore(0.85);
        fDup.setConfidence(0.92);
        fDup.setEmbeddingJson("[0.95, 0.05]");

        when(personClusterRepository.findByUserIdOrderByConfirmedDescFaceCountDescUpdatedAtDesc(userId))
                .thenReturn(List.of(anchor, duplicate, coOccur));
        when(personClusterRepository.findByUserIdAndHiddenFalseOrderByConfirmedDescFaceCountDescUpdatedAtDesc(userId))
                .thenReturn(List.of(anchor, coOccur));
        when(detectedFaceRepository.findByUserId(userId)).thenReturn(List.of(fAnchor, fCoOccur, fDup));
        when(detectedFaceRepository.findByPersonClusterIdAndUserIdOrderByQualityScoreDesc(any(), eq(userId)))
                .thenReturn(List.of(fAnchor));
        when(personLinkRepository.findByPersonClusterIdAndUserId(any(), eq(userId)))
                .thenReturn(List.of());

        List<PersonClusterDto> listed = faceGroupingService.listPeopleClusters(userId, false);
        assertEquals(2, listed.size());
        verify(personClusterRepository).delete(duplicate);
        verify(personClusterRepository, org.mockito.Mockito.never()).delete(coOccur);
    }

    private static MediaFile buildMedia(UUID id, User user, String fileName, String path, String category, String mime, String sha256) {
        MediaFile media = new MediaFile();
        setField(media, "id", id);
        media.setUser(user);
        media.setFileName(fileName);
        media.setNormalizedPath(path);
        media.setExtension(fileName.contains(".") ? fileName.substring(fileName.lastIndexOf('.') + 1) : "bin");
        media.setMediaCategory(category);
        media.setMimeType(mime);
        media.setFileSize(512L);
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
