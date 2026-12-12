package com.memoryengine.ingestion;

import com.memoryengine.features.media.dto.MediaDtos.PersonalNoteDto;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.entity.MediaFileNoteLink;
import com.memoryengine.features.media.entity.PersonalMemoryNote;
import com.memoryengine.features.media.repository.MediaFileNoteLinkRepository;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.repository.PersonalMemoryNoteRepository;
import com.memoryengine.features.media.service.PersonalNoteService;
import com.memoryengine.features.user.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PersonalMemoryNotesStep6Test {

    @Mock
    private PersonalMemoryNoteRepository noteRepository;
    @Mock
    private MediaFileNoteLinkRepository linkRepository;
    @Mock
    private MediaFileRepository mediaFileRepository;

    private PersonalNoteService personalNoteService;

    @BeforeEach
    void setUp() {
        personalNoteService = new PersonalNoteService(noteRepository, linkRepository, mediaFileRepository);
    }

    @Test
    void createsUpdatesAndDeletesPersonalNotesSeparateFromAiDescriptions() {
        UUID userId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        UUID noteId = UUID.randomUUID();

        User user = new User();
        setField(user, "id", userId);
        MediaFile file = new MediaFile();
        setField(file, "id", mediaId);
        file.setUser(user);
        file.setFileName("bus_stop.jpg");

        when(mediaFileRepository.findByIdAndUserId(mediaId, userId)).thenReturn(Optional.of(file));
        when(noteRepository.save(any(PersonalMemoryNote.class))).thenAnswer(inv -> {
            PersonalMemoryNote n = inv.getArgument(0);
            if (n.getId() == null) setField(n, "id", noteId);
            return n;
        });

        PersonalNoteDto created = personalNoteService.createNoteForMedia(
                userId,
                mediaId,
                "Trip to Mysore",
                "Waiting for the morning bus with Arjun.",
                "Pollachi Bus Stand"
        );
        assertEquals(noteId, created.id());
        assertEquals("Trip to Mysore", created.title());
        assertEquals("Pollachi Bus Stand", created.placeContext());
        verify(linkRepository).save(any(MediaFileNoteLink.class));

        PersonalMemoryNote stored = new PersonalMemoryNote();
        setField(stored, "id", noteId);
        stored.setUser(user);
        when(noteRepository.findByIdAndUserId(noteId, userId)).thenReturn(Optional.of(stored));

        PersonalNoteDto updated = personalNoteService.updateNote(
                userId,
                noteId,
                "Mysore Bus Morning",
                "Started at 6 AM with Arjun and Karthik.",
                "Bus Stand"
        );
        assertEquals("Mysore Bus Morning", updated.title());
        assertEquals("Started at 6 AM with Arjun and Karthik.", updated.noteText());

        MediaFileNoteLink link = new MediaFileNoteLink();
        link.setMediaFile(file);
        link.setNote(stored);
        when(linkRepository.findByMediaFileIdAndNoteIdAndUserId(mediaId, noteId, userId)).thenReturn(Optional.of(link));
        when(linkRepository.countByNoteId(noteId)).thenReturn(0L);

        personalNoteService.deleteOrDetachNote(userId, mediaId, noteId);
        verify(linkRepository).delete(link);
        verify(noteRepository).delete(stored);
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
