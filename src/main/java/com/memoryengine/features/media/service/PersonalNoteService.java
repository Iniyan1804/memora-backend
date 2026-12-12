package com.memoryengine.features.media.service;

import com.memoryengine.features.media.dto.MediaDtos.PersonalNoteDto;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.entity.MediaFileNoteLink;
import com.memoryengine.features.media.entity.PersonalMemoryNote;
import com.memoryengine.features.media.repository.MediaFileNoteLinkRepository;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.repository.PersonalMemoryNoteRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@Service
public class PersonalNoteService {

    private final PersonalMemoryNoteRepository noteRepository;
    private final MediaFileNoteLinkRepository linkRepository;
    private final MediaFileRepository mediaFileRepository;

    public PersonalNoteService(
            PersonalMemoryNoteRepository noteRepository,
            MediaFileNoteLinkRepository linkRepository,
            MediaFileRepository mediaFileRepository
    ) {
        this.noteRepository = noteRepository;
        this.linkRepository = linkRepository;
        this.mediaFileRepository = mediaFileRepository;
    }

    @Transactional(readOnly = true)
    public List<PersonalNoteDto> listNotesForMedia(UUID userId, UUID mediaFileId) {
        mediaFileRepository.findByIdAndUserId(mediaFileId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Media file not found"));
        return linkRepository.findByMediaFileIdAndUserIdOrderByCreatedAtDesc(mediaFileId, userId)
                .stream()
                .map(link -> toDto(link.getNote()))
                .toList();
    }

    @Transactional
    public PersonalNoteDto createNoteForMedia(
            UUID userId,
            UUID mediaFileId,
            String title,
            String noteText,
            String placeContext
    ) {
        MediaFile file = mediaFileRepository.findByIdAndUserId(mediaFileId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Media file not found"));

        return attachSharedNoteToFiles(userId, List.of(file), title, noteText, placeContext);
    }

    @Transactional
    public PersonalNoteDto attachSharedNoteToFiles(
            UUID userId,
            List<MediaFile> files,
            String title,
            String noteText,
            String placeContext
    ) {
        if (files == null || files.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select at least one memory file");
        }
        String cleanNote = VisionMediaUtils.sanitize(noteText, 8000);
        if (cleanNote.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Personal note text cannot be empty");
        }

        PersonalMemoryNote note = new PersonalMemoryNote();
        note.setUser(files.get(0).getUser());
        note.setTitle(nullableSanitize(title, 200));
        note.setNoteText(cleanNote);
        note.setPlaceContext(nullableSanitize(placeContext, 120));
        PersonalMemoryNote saved = noteRepository.save(note);

        for (MediaFile file : files) {
            if (!file.getUser().getId().equals(userId)) continue;
            MediaFileNoteLink link = new MediaFileNoteLink();
            link.setUser(file.getUser());
            link.setMediaFile(file);
            link.setNote(saved);
            linkRepository.save(link);
        }

        return toDto(saved);
    }

    @Transactional
    public PersonalNoteDto updateNote(
            UUID userId,
            UUID noteId,
            String title,
            String noteText,
            String placeContext
    ) {
        PersonalMemoryNote note = noteRepository.findByIdAndUserId(noteId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Personal note not found"));

        String cleanNote = VisionMediaUtils.sanitize(noteText, 8000);
        if (cleanNote.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Personal note text cannot be empty");
        }

        note.setTitle(nullableSanitize(title, 200));
        note.setNoteText(cleanNote);
        note.setPlaceContext(nullableSanitize(placeContext, 120));
        return toDto(noteRepository.save(note));
    }

    @Transactional
    public void deleteOrDetachNote(UUID userId, UUID mediaFileId, UUID noteId) {
        MediaFileNoteLink link = linkRepository.findByMediaFileIdAndNoteIdAndUserId(mediaFileId, noteId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Note link not found for this file"));
        linkRepository.delete(link);
        linkRepository.flush();

        if (linkRepository.countByNoteId(noteId) == 0) {
            noteRepository.findByIdAndUserId(noteId, userId).ifPresent(noteRepository::delete);
        }
    }

    public static PersonalNoteDto toDto(PersonalMemoryNote n) {
        return new PersonalNoteDto(
                n.getId(),
                n.getTitle(),
                n.getNoteText(),
                n.getPlaceContext(),
                n.getCreatedAt(),
                n.getUpdatedAt()
        );
    }

    private static String nullableSanitize(String raw, int maxLen) {
        if (raw == null) return null;
        String cleaned = VisionMediaUtils.sanitize(raw, maxLen);
        return cleaned.isBlank() ? null : cleaned;
    }
}
