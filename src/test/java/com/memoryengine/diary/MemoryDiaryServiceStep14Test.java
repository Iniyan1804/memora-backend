package com.memoryengine.diary;

import com.memoryengine.features.diary.dto.DiaryDtos.AddDiaryEntriesRequest;
import com.memoryengine.features.diary.dto.DiaryDtos.CompileDiaryRequest;
import com.memoryengine.features.diary.dto.DiaryDtos.MemoryDiaryDto;
import com.memoryengine.features.diary.dto.DiaryDtos.UpdateDiaryEntryRequest;
import com.memoryengine.features.diary.dto.DiaryDtos.UpdateDiaryRequest;
import com.memoryengine.features.diary.model.MemoryDiary;
import com.memoryengine.features.diary.model.MemoryDiaryEntry;
import com.memoryengine.features.diary.repository.MemoryDiaryEntryRepository;
import com.memoryengine.features.diary.repository.MemoryDiaryRepository;
import com.memoryengine.features.diary.service.DiaryPdfRenderer;
import com.memoryengine.features.diary.service.MemoryDiaryService;
import com.memoryengine.features.diary.service.MemoryDiaryService.PdfExportPayload;
import com.memoryengine.features.ingestion.metadata.ImageThumbnailService;
import com.memoryengine.features.media.dto.MediaDtos.ImageDescriptionDto;
import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;
import com.memoryengine.features.media.dto.MediaDtos.PersonalNoteDto;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.story.model.AlbumMediaLink;
import com.memoryengine.features.story.model.MemoryAlbum;
import com.memoryengine.features.story.repository.AlbumMediaLinkRepository;
import com.memoryengine.features.story.repository.MemoryAlbumRepository;
import com.memoryengine.features.timeline.model.ReconstructedEvent;
import com.memoryengine.features.timeline.model.ReconstructedEventMedia;
import com.memoryengine.features.timeline.repository.ReconstructedEventMediaRepository;
import com.memoryengine.features.timeline.repository.ReconstructedEventRepository;
import com.memoryengine.features.user.model.User;
import com.memoryengine.features.user.repository.UserRepository;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MemoryDiaryServiceStep14Test {

    @Mock
    private MemoryDiaryRepository diaryRepository;
    @Mock
    private MemoryDiaryEntryRepository entryRepository;
    @Mock
    private MediaFileRepository mediaFileRepository;
    @Mock
    private MediaQueryService mediaQueryService;
    @Mock
    private UserRepository userRepository;
    @Mock
    private MemoryAlbumRepository albumRepository;
    @Mock
    private AlbumMediaLinkRepository albumMediaLinkRepository;
    @Mock
    private ReconstructedEventRepository eventRepository;
    @Mock
    private ReconstructedEventMediaRepository eventMediaRepository;
    @Mock
    private ImageThumbnailService thumbnailService;

    private DiaryPdfRenderer pdfRenderer;
    private MemoryDiaryService diaryService;

    private UUID userId;
    private User user;

    @BeforeEach
    void setUp() {
        pdfRenderer = new DiaryPdfRenderer();
        diaryService = new MemoryDiaryService(
                diaryRepository,
                entryRepository,
                mediaFileRepository,
                mediaQueryService,
                userRepository,
                albumRepository,
                albumMediaLinkRepository,
                eventRepository,
                eventMediaRepository,
                thumbnailService,
                pdfRenderer
        );
        userId = UUID.randomUUID();
        user = new User();
        setId(user, userId);
    }

    @Test
    void compileDiaryFromAlbumHydratesEntriesAndPersonalNotes() {
        UUID albumId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();

        MediaFile photo = buildMediaFile(mediaId, "pondicherry-sunset.jpg", "IMAGE");
        MemoryAlbum album = new MemoryAlbum();
        setId(album, albumId);
        album.setUser(user);
        album.setTitle("Pondicherry Roadtrip");
        album.setCategory("Travel");
        album.setDescription("Coastal memories from our sixth semester trip.");
        album.setCoverMediaFile(photo);

        AlbumMediaLink link = new AlbumMediaLink();
        link.setAlbum(album);
        link.setMediaFile(photo);
        link.setSortOrder(0);

        UUID diaryId = UUID.randomUUID();
        UUID entryId = UUID.randomUUID();

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(albumRepository.findByIdAndUserId(albumId, userId)).thenReturn(Optional.of(album));
        when(albumMediaLinkRepository.findByAlbumIdOrderBySortOrderAsc(albumId)).thenReturn(List.of(link));
        when(mediaFileRepository.findByIdAndUserId(mediaId, userId)).thenReturn(Optional.of(photo));
        when(diaryRepository.save(any(MemoryDiary.class))).thenAnswer(inv -> {
            MemoryDiary d = inv.getArgument(0);
            if (d.getId() == null) {
                setId(d, diaryId);
            }
            return d;
        });
        when(entryRepository.findByDiaryIdOrderBySortOrderAscCreatedAtAsc(diaryId)).thenReturn(List.of());
        when(entryRepository.save(any(MemoryDiaryEntry.class))).thenAnswer(inv -> {
            MemoryDiaryEntry e = inv.getArgument(0);
            if (e.getId() == null) {
                setId(e, entryId);
            }
            return e;
        });

        MediaFileDto hydratedDto = buildMediaDto(
                mediaId,
                "pondicherry-sunset.jpg",
                "IMAGE",
                "Golden sunset waves along Rock Beach.",
                "Promenade Walk",
                "We stayed until dusk watching fishing boats return.",
                "Rock Beach, Pondicherry"
        );
        when(mediaQueryService.hydrateMediaFileMap(any(), anyList())).thenReturn(Map.of(mediaId, hydratedDto));

        MemoryDiaryEntry persistedEntry = new MemoryDiaryEntry();
        setId(persistedEntry, entryId);
        MemoryDiary persistedDiary = new MemoryDiary();
        setId(persistedDiary, diaryId);
        persistedDiary.setUser(user);
        persistedDiary.setTitle("Pondicherry Roadtrip");
        persistedDiary.setSubtitle("Travel");
        persistedDiary.setSourceType("ALBUM");
        persistedDiary.setSourceRefId(albumId);
        persistedDiary.setNarrativeIntro("Coastal memories from our sixth semester trip.");
        persistedDiary.setThemeStyle("WARM_JOURNAL");
        persistedDiary.setCoverMediaFile(photo);

        persistedEntry.setDiary(persistedDiary);
        persistedEntry.setMediaFile(photo);
        persistedEntry.setEntryTitle("Promenade Walk");
        persistedEntry.setCaptionText("Golden sunset waves along Rock Beach.");
        persistedEntry.setStoryNote("We stayed until dusk watching fishing boats return.");
        persistedEntry.setMemoryDateLabel("Jan 18, 2026");
        persistedEntry.setLocationLabel("Rock Beach, Pondicherry");
        persistedEntry.setSortOrder(0);

        when(entryRepository.findByDiaryIdInOrderBySortOrderAscCreatedAtAsc(anyCollection()))
                .thenReturn(List.of(persistedEntry));

        MemoryDiaryDto compiled = diaryService.compileDiary(
                userId,
                new CompileDiaryRequest(null, null, "ALBUM", albumId, null, "WARM_JOURNAL", null)
        );

        assertEquals("Pondicherry Roadtrip", compiled.title());
        assertEquals("ALBUM", compiled.sourceType());
        assertEquals(1, compiled.entryCount());
        assertEquals("Promenade Walk", compiled.entries().get(0).entryTitle());
        assertEquals("Rock Beach, Pondicherry", compiled.entries().get(0).locationLabel());
    }

    @Test
    void compileDiaryFromEventUsesEventSummaryAndLinks() {
        UUID eventId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        UUID diaryId = UUID.randomUUID();
        UUID entryId = UUID.randomUUID();

        MediaFile photo = buildMediaFile(mediaId, "convocation.jpg", "IMAGE");
        ReconstructedEvent event = new ReconstructedEvent();
        setId(event, eventId);
        event.setUser(user);
        event.setTitle("Campus Project Expo");
        event.setPlaceName("Main Auditorium");
        event.setSummary("Demonstrated Memora live in front of reviewers.");
        event.setStartedAt(Instant.parse("2026-03-10T10:00:00Z"));
        event.setEndedAt(Instant.parse("2026-03-10T16:00:00Z"));

        ReconstructedEventMedia link = new ReconstructedEventMedia();
        link.setEvent(event);
        link.setMediaFile(photo);
        link.setSortOrder(0);

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(eventRepository.findByIdAndUserId(eventId, userId)).thenReturn(Optional.of(event));
        when(eventMediaRepository.findByEventIdOrderBySortOrderAsc(eventId)).thenReturn(List.of(link));
        when(mediaFileRepository.findByIdAndUserId(mediaId, userId)).thenReturn(Optional.of(photo));
        when(diaryRepository.save(any(MemoryDiary.class))).thenAnswer(inv -> {
            MemoryDiary d = inv.getArgument(0);
            if (d.getId() == null) {
                setId(d, diaryId);
            }
            return d;
        });
        when(entryRepository.findByDiaryIdOrderBySortOrderAscCreatedAtAsc(diaryId)).thenReturn(List.of());
        when(entryRepository.save(any(MemoryDiaryEntry.class))).thenAnswer(inv -> {
            MemoryDiaryEntry e = inv.getArgument(0);
            if (e.getId() == null) {
                setId(e, entryId);
            }
            return e;
        });

        MediaFileDto dto = buildMediaDto(mediaId, "convocation.jpg", "IMAGE", "Team demo booth setup", null, null, null);
        when(mediaQueryService.hydrateMediaFileMap(any(), anyList())).thenReturn(Map.of(mediaId, dto));
        when(entryRepository.findByDiaryIdInOrderBySortOrderAscCreatedAtAsc(anyCollection())).thenReturn(List.of());

        MemoryDiaryDto compiled = diaryService.compileDiary(
                userId,
                new CompileDiaryRequest(null, null, "EVENT", eventId, null, "FOREST_CHRONICLE", null)
        );

        assertEquals("Campus Project Expo", compiled.title());
        assertEquals("FOREST_CHRONICLE", compiled.themeStyle());
        assertTrue(compiled.subtitle().contains("Main Auditorium"));
        assertEquals("Demonstrated Memora live in front of reviewers.", compiled.narrativeIntro());
    }

    @Test
    void updateDiaryAndEntriesSupportsInlineEditingAndTextReflections() {
        UUID diaryId = UUID.randomUUID();
        UUID entryId = UUID.randomUUID();

        MemoryDiary diary = new MemoryDiary();
        setId(diary, diaryId);
        diary.setUser(user);
        diary.setTitle("Original Title");
        diary.setThemeStyle("WARM_JOURNAL");

        MemoryDiaryEntry entry = new MemoryDiaryEntry();
        setId(entry, entryId);
        entry.setDiary(diary);
        entry.setEntryTitle("Note 1");
        entry.setSortOrder(0);

        when(diaryRepository.findByIdAndUserId(diaryId, userId)).thenReturn(Optional.of(diary));
        when(diaryRepository.save(any(MemoryDiary.class))).thenAnswer(inv -> inv.getArgument(0));
        when(entryRepository.findByDiaryIdOrderBySortOrderAscCreatedAtAsc(diaryId)).thenReturn(List.of(entry));
        when(entryRepository.findByIdAndDiaryId(entryId, diaryId)).thenReturn(Optional.of(entry));
        when(entryRepository.save(any(MemoryDiaryEntry.class))).thenAnswer(inv -> inv.getArgument(0));
        when(entryRepository.findByDiaryIdInOrderBySortOrderAscCreatedAtAsc(anyCollection())).thenReturn(List.of(entry));

        MemoryDiaryDto updatedDiary = diaryService.updateDiary(
                userId,
                diaryId,
                new UpdateDiaryRequest("Updated Memory Book", "2026 Highlights", "Edited prologue", "CLASSIC_MONO", null)
        );
        assertEquals("Updated Memory Book", updatedDiary.title());
        assertEquals("CLASSIC_MONO", updatedDiary.themeStyle());

        diaryService.addEntries(
                userId,
                diaryId,
                new AddDiaryEntriesRequest(List.of(), "Reflection", "Pure text milestone", "Feeling grateful", "Apr 1, 2026", "Home")
        );

        MemoryDiaryDto afterEntryUpdate = diaryService.updateEntry(
                userId,
                diaryId,
                entryId,
                new UpdateDiaryEntryRequest("Renamed Moment", "Refined caption", "Personal thought", "Apr 2, 2026", "Chennai", 0)
        );
        assertEquals("Renamed Moment", afterEntryUpdate.entries().get(0).entryTitle());
        assertEquals("Chennai", afterEntryUpdate.entries().get(0).locationLabel());
    }

    @Test
    void exportDiaryPdfProducesValidReadablePdfWithUnicodeAndCorruptImageResilience() throws Exception {
        UUID diaryId = UUID.randomUUID();
        UUID goodMediaId = UUID.randomUUID();
        UUID brokenMediaId = UUID.randomUUID();

        BufferedImage img = new BufferedImage(120, 80, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(new Color(194, 89, 52));
        g.fillRect(0, 0, 120, 80);
        g.dispose();
        ByteArrayOutputStream jpegOut = new ByteArrayOutputStream();
        ImageIO.write(img, "jpg", jpegOut);
        byte[] validJpeg = jpegOut.toByteArray();

        MediaFile goodMedia = buildMediaFile(goodMediaId, "sunrise.jpg", "IMAGE");
        MediaFile brokenMedia = buildMediaFile(brokenMediaId, "voice-note.mp3", "AUDIO");

        MemoryDiary diary = new MemoryDiary();
        setId(diary, diaryId);
        diary.setUser(user);
        diary.setTitle("Memora Demo Book \u2014 Day 1 \uD83D\uDCF8");
        diary.setSubtitle("A test subtitle with smart quotes \u201Chello\u201D");
        diary.setSourceType("RAG");
        diary.setNarrativeIntro("Generated story combining \u2022 sunsets, \u2022 audio reflections, and memories.");
        diary.setThemeStyle("WARM_JOURNAL");
        diary.setCoverMediaFile(goodMedia);

        MemoryDiaryEntry e1 = new MemoryDiaryEntry();
        setId(e1, UUID.randomUUID());
        e1.setDiary(diary);
        e1.setMediaFile(goodMedia);
        e1.setEntryTitle("Sunrise Over Marina \u2600");
        e1.setCaptionText("Warm morning glow across the shoreline.");
        e1.setStoryNote("Best morning coffee after exams!");
        e1.setMemoryDateLabel("Feb 14, 2026");
        e1.setLocationLabel("Marina Beach");
        e1.setSortOrder(0);

        MemoryDiaryEntry e2 = new MemoryDiaryEntry();
        setId(e2, UUID.randomUUID());
        e2.setDiary(diary);
        e2.setMediaFile(brokenMedia);
        e2.setEntryTitle("Evening Voice Reflection");
        e2.setCaptionText("Audio recording recapping the day.");
        e2.setMemoryDateLabel("Feb 14, 2026");
        e2.setSortOrder(1);

        when(diaryRepository.findByIdAndUserId(diaryId, userId)).thenReturn(Optional.of(diary));
        when(entryRepository.findByDiaryIdInOrderBySortOrderAscCreatedAtAsc(anyCollection())).thenReturn(List.of(e1, e2));
        when(mediaQueryService.hydrateMediaFileMap(any(), anyList())).thenReturn(Map.of(
                goodMediaId, buildMediaDto(goodMediaId, "sunrise.jpg", "IMAGE", "Sunrise", null, null, null),
                brokenMediaId, buildMediaDto(brokenMediaId, "voice-note.mp3", "AUDIO", "Voice reflection", null, null, null)
        ));
        when(mediaQueryService.loadThumbnailBytes(userId, goodMediaId)).thenReturn(validJpeg);
        when(mediaQueryService.loadThumbnailBytes(userId, brokenMediaId)).thenReturn(new byte[]{1, 2, 3});

        PdfExportPayload payload = diaryService.exportDiaryPdf(userId, diaryId);

        assertNotNull(payload);
        assertTrue(payload.filename().endsWith(".pdf"));
        assertTrue(payload.bytes().length > 500);
        String header = new String(payload.bytes(), 0, 5, StandardCharsets.US_ASCII);
        assertEquals("%PDF-", header);

        try (PDDocument parsed = Loader.loadPDF(payload.bytes())) {
            assertFalse(parsed.getPages().getCount() == 0);
            String extracted = new PDFTextStripper().getText(parsed);
            assertTrue(extracted.contains("Memora Demo Book"));
            assertTrue(extracted.contains("Sunrise Over Marina"));
            assertTrue(extracted.contains("Marina Beach"));
            assertTrue(extracted.contains("Evening Voice Reflection"));
        }
    }

    private static MediaFile buildMediaFile(UUID id, String name, String category) {
        MediaFile file = new MediaFile();
        setId(file, id);
        file.setFileName(name);
        file.setMediaCategory(category);
        file.setExtension(category.equals("IMAGE") ? "jpg" : "mp3");
        file.setMimeType(category.equals("IMAGE") ? "image/jpeg" : "audio/mpeg");
        file.setFileSize(2048);
        file.setSha256Hash("hash-" + id);
        return file;
    }

    private static MediaFileDto buildMediaDto(
            UUID id,
            String fileName,
            String category,
            String caption,
            String noteTitle,
            String noteText,
            String placeContext
    ) {
        ImageDescriptionDto desc = caption == null
                ? null
                : new ImageDescriptionDto(UUID.randomUUID(), caption, caption, "Florence-2", "local", true, Instant.now());
        List<PersonalNoteDto> notes = noteText == null
                ? List.of()
                : List.of(new PersonalNoteDto(UUID.randomUUID(), noteTitle, noteText, placeContext, Instant.now(), Instant.now()));
        return new MediaFileDto(
                id, fileName, "/" + fileName, "jpg", category, "image/jpeg", 2048,
                Instant.now(), Instant.now(), "hash-" + id, false, 1200, 800, Instant.now(),
                null, null, null, null, null, null, null, null, "COMPLETED", Instant.now(),
                "/api/v1/images/" + id + "/thumbnail", null, null, null, null, null, List.of(),
                desc, "COMPLETED", null, Instant.now(), "COMPLETED", null, Instant.now(),
                List.of(), notes, List.of()
        );
    }

    private static void setId(Object target, UUID id) {
        try {
            Field f = target.getClass().getDeclaredField("id");
            f.setAccessible(true);
            f.set(target, id);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
