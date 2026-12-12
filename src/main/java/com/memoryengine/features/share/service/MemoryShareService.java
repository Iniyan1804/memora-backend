package com.memoryengine.features.share.service;

import com.memoryengine.features.media.dto.MediaDtos.MediaFileDto;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.service.MediaQueryService;
import com.memoryengine.features.media.service.MediaQueryService.ReadableMediaContent;
import com.memoryengine.features.media.service.PlayableVideoService;
import com.memoryengine.features.memory.model.MemorySource;
import com.memoryengine.features.memory.repository.MemorySourceRepository;
import com.memoryengine.features.share.dto.ShareDtos.CreateShareRequest;
import com.memoryengine.features.share.dto.ShareDtos.ShareDetailDto;
import com.memoryengine.features.share.dto.ShareDtos.ShareDto;
import com.memoryengine.features.share.dto.ShareDtos.ShareParticipantDto;
import com.memoryengine.features.share.dto.ShareDtos.SharedMediaItemDto;
import com.memoryengine.features.share.dto.ShareDtos.SharesOverviewDto;
import com.memoryengine.features.share.dto.ShareDtos.UpdateShareRequest;
import com.memoryengine.features.share.model.MemoryShare;
import com.memoryengine.features.share.repository.MemoryShareRepository;
import com.memoryengine.features.story.model.AlbumMediaLink;
import com.memoryengine.features.story.model.MemoryAlbum;
import com.memoryengine.features.story.repository.AlbumMediaLinkRepository;
import com.memoryengine.features.story.repository.MemoryAlbumRepository;
import com.memoryengine.features.user.model.User;
import com.memoryengine.features.user.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Service
public class MemoryShareService {

    private static final SecureRandom TOKEN_RNG = new SecureRandom();
    private static final Set<String> VALID_RESOURCE_TYPES = Set.of("ALBUM", "FOLDER", "MEDIA");
    private static final Set<String> VALID_PERMISSIONS = Set.of("VIEW", "DOWNLOAD");

    private final MemoryShareRepository shareRepository;
    private final UserRepository userRepository;
    private final MemoryAlbumRepository albumRepository;
    private final AlbumMediaLinkRepository albumMediaLinkRepository;
    private final MemorySourceRepository sourceRepository;
    private final MediaFileRepository mediaFileRepository;
    private final MediaQueryService mediaQueryService;
    private final PlayableVideoService playableVideoService;

    @Autowired
    public MemoryShareService(
            MemoryShareRepository shareRepository,
            UserRepository userRepository,
            MemoryAlbumRepository albumRepository,
            AlbumMediaLinkRepository albumMediaLinkRepository,
            MemorySourceRepository sourceRepository,
            MediaFileRepository mediaFileRepository,
            MediaQueryService mediaQueryService,
            PlayableVideoService playableVideoService
    ) {
        this.shareRepository = shareRepository;
        this.userRepository = userRepository;
        this.albumRepository = albumRepository;
        this.albumMediaLinkRepository = albumMediaLinkRepository;
        this.sourceRepository = sourceRepository;
        this.mediaFileRepository = mediaFileRepository;
        this.mediaQueryService = mediaQueryService;
        this.playableVideoService = playableVideoService;
    }

    @Transactional
    public ShareDto createShare(UUID ownerUserId, CreateShareRequest request) {
        if (request == null || request.resourceId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Target resource is required");
        }
        String resourceType = normalizeResourceType(request.resourceType());
        String permission = normalizePermission(request.permission());
        boolean wantLink = Boolean.TRUE.equals(request.generateLink());
        String rawRecipient = request.recipientIdentifier() != null ? request.recipientIdentifier().trim() : "";

        if (rawRecipient.isEmpty() && !wantLink) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Provide a recipient (@username or email) or enable a shareable link"
            );
        }

        User owner = userRepository.findById(ownerUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Owner account not found"));

        // Ensure owner actually owns the target resource
        resolveResourceTitle(ownerUserId, resourceType, request.resourceId());

        User recipient = null;
        if (!rawRecipient.isEmpty()) {
            String normalizedLookup = rawRecipient.startsWith("@") ? rawRecipient.substring(1) : rawRecipient;
            recipient = userRepository.findByEmailOrUsername(normalizedLookup)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "No MEMORA user found with @" + normalizedLookup
                    ));
            if (recipient.getId().equals(ownerUserId)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You cannot share a resource with yourself");
            }
            var duplicate = shareRepository.findByOwnerIdAndRecipientIdAndResourceTypeAndResourceIdAndStatusIn(
                    ownerUserId,
                    recipient.getId(),
                    resourceType,
                    request.resourceId(),
                    List.of("PENDING", "ACCEPTED")
            );
            if (duplicate.isPresent()) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "An active share or request for this recipient already exists"
                );
            }
        }

        MemoryShare share = new MemoryShare();
        share.setOwner(owner);
        share.setRecipient(recipient);
        share.setResourceType(resourceType);
        share.setResourceId(request.resourceId());
        share.setPermission(permission);
        // Request & Accept policy: user-to-user shares wait in PENDING until recipient accepts;
        // link-only shares are immediately accessible via the revocable token.
        share.setStatus(recipient != null ? "PENDING" : "ACCEPTED");
        share.setShareToken(wantLink || recipient == null ? generateToken() : null);
        share.setMessage(normalizeOptional(request.message(), 500));

        MemoryShare saved = shareRepository.save(share);
        return toShareDto(saved);
    }

    @Transactional(readOnly = true)
    public SharesOverviewDto listSharesOverview(UUID userId) {
        List<MemoryShare> incoming = shareRepository.findByRecipientIdOrderByUpdatedAtDesc(userId);
        List<MemoryShare> outgoing = shareRepository.findByOwnerIdOrderByCreatedAtDesc(userId);

        List<ShareDto> incomingPending = incoming.stream()
                .filter(s -> "PENDING".equalsIgnoreCase(s.getStatus()))
                .map(this::toShareDto)
                .toList();

        List<ShareDto> sharedWithMe = incoming.stream()
                .filter(s -> "ACCEPTED".equalsIgnoreCase(s.getStatus()))
                .map(this::toShareDto)
                .toList();

        List<ShareDto> sharedByMe = outgoing.stream()
                .filter(s -> !"REVOKED".equalsIgnoreCase(s.getStatus()))
                .map(this::toShareDto)
                .toList();

        return new SharesOverviewDto(incomingPending, sharedWithMe, sharedByMe);
    }

    @Transactional
    public ShareDto respondToShare(UUID recipientUserId, UUID shareId, boolean accept) {
        MemoryShare share = shareRepository.findById(shareId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Share request not found"));
        if (share.getRecipient() == null || !share.getRecipient().getId().equals(recipientUserId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the invited recipient can respond to this request");
        }
        if ("REVOKED".equalsIgnoreCase(share.getStatus())) {
            throw new ResponseStatusException(HttpStatus.GONE, "This share request was revoked by the owner");
        }

        share.setStatus(accept ? "ACCEPTED" : "DECLINED");
        share.setRespondedAt(Instant.now());
        return toShareDto(shareRepository.save(share));
    }

    @Transactional
    public ShareDto updateShare(UUID ownerUserId, UUID shareId, UpdateShareRequest request) {
        MemoryShare share = requireOwnedShare(ownerUserId, shareId);
        if ("REVOKED".equalsIgnoreCase(share.getStatus())) {
            throw new ResponseStatusException(HttpStatus.GONE, "Cannot update a revoked share");
        }
        if (request != null && request.permission() != null) {
            share.setPermission(normalizePermission(request.permission()));
        }
        if (request != null && request.enableLink() != null) {
            if (Boolean.TRUE.equals(request.enableLink())) {
                if (share.getShareToken() == null) {
                    share.setShareToken(generateToken());
                }
            } else if (share.getRecipient() != null) {
                share.setShareToken(null);
            } else {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Link-only shares cannot disable their link; revoke the share instead"
                );
            }
        }
        return toShareDto(shareRepository.save(share));
    }

    @Transactional
    public void revokeShare(UUID ownerUserId, UUID shareId) {
        MemoryShare share = requireOwnedShare(ownerUserId, shareId);
        share.setStatus("REVOKED");
        share.setShareToken(null);
        shareRepository.save(share);
    }

    @Transactional(readOnly = true)
    public ShareDetailDto getShareDetailForUser(UUID viewerUserId, UUID shareId) {
        MemoryShare share = requireAuthorizedUserShare(viewerUserId, shareId);
        return buildShareDetail(share);
    }

    @Transactional(readOnly = true)
    public ShareDetailDto getShareDetailByToken(String token) {
        MemoryShare share = requireActiveTokenShare(token);
        return buildShareDetail(share);
    }

    @Transactional(readOnly = true)
    public byte[] loadPreviewBytesForUser(UUID viewerUserId, UUID shareId, UUID mediaId) throws IOException {
        MemoryShare share = requireAuthorizedUserShare(viewerUserId, shareId);
        return loadSafePreviewBytes(share, mediaId);
    }

    @Transactional(readOnly = true)
    public byte[] loadPreviewBytesByToken(String token, UUID mediaId) throws IOException {
        MemoryShare share = requireActiveTokenShare(token);
        return loadSafePreviewBytes(share, mediaId);
    }

    @Transactional(readOnly = true)
    public ReadableMediaContent resolveMediaForUser(
            UUID viewerUserId,
            UUID shareId,
            UUID mediaId,
            boolean forDownload
    ) {
        MemoryShare share = requireAuthorizedUserShare(viewerUserId, shareId);
        return resolveAuthorizedReadableMedia(share, mediaId, forDownload);
    }

    @Transactional(readOnly = true)
    public ReadableMediaContent resolveMediaByToken(
            String token,
            UUID mediaId,
            boolean forDownload
    ) {
        MemoryShare share = requireActiveTokenShare(token);
        return resolveAuthorizedReadableMedia(share, mediaId, forDownload);
    }

    @Transactional(readOnly = true)
    public void writeZipForUser(UUID viewerUserId, UUID shareId, OutputStream out) throws IOException {
        MemoryShare share = requireAuthorizedUserShare(viewerUserId, shareId);
        writeAuthorizedZip(share, out);
    }

    @Transactional(readOnly = true)
    public void writeZipByToken(String token, OutputStream out) throws IOException {
        MemoryShare share = requireActiveTokenShare(token);
        writeAuthorizedZip(share, out);
    }

    @Transactional(readOnly = true)
    public String getShareDownloadFileName(UUID viewerUserId, UUID shareId) {
        MemoryShare share = requireAuthorizedUserShare(viewerUserId, shareId);
        return sanitizeZipName(resolveResourceTitle(share.getOwner().getId(), share.getResourceType(), share.getResourceId()));
    }

    @Transactional(readOnly = true)
    public String getShareDownloadFileNameByToken(String token) {
        MemoryShare share = requireActiveTokenShare(token);
        return sanitizeZipName(resolveResourceTitle(share.getOwner().getId(), share.getResourceType(), share.getResourceId()));
    }

    private MemoryShare requireOwnedShare(UUID ownerUserId, UUID shareId) {
        MemoryShare share = shareRepository.findById(shareId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Share not found"));
        if (!share.getOwner().getId().equals(ownerUserId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the owner can manage this share");
        }
        return share;
    }

    private MemoryShare requireAuthorizedUserShare(UUID viewerUserId, UUID shareId) {
        MemoryShare share = shareRepository.findById(shareId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Share not found"));
        if ("REVOKED".equalsIgnoreCase(share.getStatus()) || "DECLINED".equalsIgnoreCase(share.getStatus())) {
            throw new ResponseStatusException(HttpStatus.GONE, "This share is no longer active");
        }
        boolean isOwner = share.getOwner().getId().equals(viewerUserId);
        boolean isRecipient = share.getRecipient() != null && share.getRecipient().getId().equals(viewerUserId);
        if (!isOwner && !isRecipient) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have access to this share");
        }
        if (isRecipient && !isOwner && !"ACCEPTED".equalsIgnoreCase(share.getStatus())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Please accept this share request first to view its contents"
            );
        }
        return share;
    }

    private MemoryShare requireActiveTokenShare(String token) {
        if (token == null || token.isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Invalid share link");
        }
        MemoryShare share = shareRepository.findByShareToken(token.trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Share link not found or revoked"));
        if ("REVOKED".equalsIgnoreCase(share.getStatus()) || "DECLINED".equalsIgnoreCase(share.getStatus())) {
            throw new ResponseStatusException(HttpStatus.GONE, "This share link is no longer active");
        }
        return share;
    }

    private ReadableMediaContent resolveAuthorizedReadableMedia(
            MemoryShare share,
            UUID mediaId,
            boolean forDownload
    ) {
        if (forDownload && !"DOWNLOAD".equalsIgnoreCase(share.getPermission())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Owner set this share to View Only");
        }
        MediaFile target = requireMediaMember(share, mediaId);
        UUID ownerId = share.getOwner().getId();
        if (!forDownload && "VIDEO".equalsIgnoreCase(target.getMediaCategory()) && playableVideoService != null) {
            try {
                Path playable = playableVideoService.getOrTranscodePlayableVideo(ownerId, target.getId(), null);
                return new ReadableMediaContent(playable, "video/mp4", target.getFileName() + ".mp4");
            } catch (Exception ignored) {
                // Fall back to direct media content stream
            }
        }
        return mediaQueryService.resolveReadableContent(ownerId, target.getId());
    }

    private byte[] loadSafePreviewBytes(MemoryShare share, UUID mediaId) throws IOException {
        MediaFile target = requireMediaMember(share, mediaId);
        UUID ownerId = share.getOwner().getId();
        if ("VIDEO".equalsIgnoreCase(target.getMediaCategory()) && playableVideoService != null) {
            Path thumbPath = playableVideoService.getOrExtractVideoThumbnail(ownerId, mediaId, null);
            return Files.readAllBytes(thumbPath);
        }
        return mediaQueryService.loadThumbnailBytes(ownerId, mediaId);
    }

    private void writeAuthorizedZip(MemoryShare share, OutputStream out) throws IOException {
        if (!"DOWNLOAD".equalsIgnoreCase(share.getPermission())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Owner set this share to View Only");
        }
        UUID ownerId = share.getOwner().getId();
        List<MediaFile> files = resolveTargetMediaFiles(ownerId, share.getResourceType(), share.getResourceId());
        if (files.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No files available in this share");
        }

        Set<String> usedNames = new HashSet<>();
        int writtenCount = 0;
        try (ZipOutputStream zos = new ZipOutputStream(out)) {
            for (MediaFile file : files) {
                ReadableMediaContent content;
                try {
                    content = mediaQueryService.resolveReadableContent(ownerId, file.getId());
                } catch (Exception ex) {
                    continue;
                }
                String entryName = uniqueZipEntryName(content.fileName(), usedNames);
                zos.putNextEntry(new ZipEntry(entryName));
                Files.copy(content.path(), zos);
                zos.closeEntry();
                writtenCount++;
            }
        }
        if (writtenCount == 0) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Shared files exist only inside a browser-restricted folder and cannot be zipped from server storage"
            );
        }
    }

    private MediaFile requireMediaMember(MemoryShare share, UUID mediaId) {
        List<MediaFile> members = resolveTargetMediaFiles(
                share.getOwner().getId(),
                share.getResourceType(),
                share.getResourceId()
        );
        return members.stream()
                .filter(f -> f.getId().equals(mediaId))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Requested memory is not part of this share"
                ));
    }

    private ShareDetailDto buildShareDetail(MemoryShare share) {
        UUID ownerId = share.getOwner().getId();
        List<MediaFile> files = resolveTargetMediaFiles(ownerId, share.getResourceType(), share.getResourceId());
        Map<UUID, MediaFileDto> dtoMap = files.isEmpty()
                ? Map.of()
                : mediaQueryService.hydrateMediaFileMap(ownerId, files);

        List<SharedMediaItemDto> safeItems = new ArrayList<>(files.size());
        for (MediaFile file : files) {
            MediaFileDto dto = dtoMap.get(file.getId());
            if (dto == null) continue;
            // Privacy isolation: strip personal notes, local filesystem paths, raw GPS, and raw face boxes
            String caption = dto.imageDescription() != null ? dto.imageDescription().shortCaption() : null;
            boolean hasPreview = "IMAGE".equalsIgnoreCase(dto.mediaCategory())
                    ? dto.thumbnailUrl() != null
                    : "VIDEO".equalsIgnoreCase(dto.mediaCategory());
            Instant capturedAt = dto.exifCapturedAt() != null
                    ? dto.exifCapturedAt()
                    : (dto.fileModifiedAt() != null ? dto.fileModifiedAt() : dto.createdAt());

            safeItems.add(new SharedMediaItemDto(
                    dto.id(),
                    dto.fileName(),
                    dto.extension(),
                    dto.mediaCategory(),
                    dto.mimeType(),
                    dto.fileSize(),
                    capturedAt,
                    caption,
                    hasPreview
            ));
        }
        return new ShareDetailDto(toShareDto(share, safeItems.size()), safeItems);
    }

    private ShareDto toShareDto(MemoryShare share) {
        UUID ownerId = share.getOwner().getId();
        int count = countTargetMediaFiles(ownerId, share.getResourceType(), share.getResourceId());
        return toShareDto(share, count);
    }

    private ShareDto toShareDto(MemoryShare share, int itemCount) {
        User owner = share.getOwner();
        User recipient = share.getRecipient();
        String title = resolveResourceTitle(owner.getId(), share.getResourceType(), share.getResourceId());
        return new ShareDto(
                share.getId(),
                share.getResourceType(),
                share.getResourceId(),
                title,
                share.getPermission(),
                share.getStatus(),
                share.getShareToken(),
                share.getMessage(),
                itemCount,
                new ShareParticipantDto(owner.getId(), owner.getFullName(), owner.getUsername()),
                recipient != null ? new ShareParticipantDto(recipient.getId(), recipient.getFullName(), recipient.getUsername()) : null,
                share.getRespondedAt(),
                share.getCreatedAt(),
                share.getUpdatedAt()
        );
    }

    private String resolveResourceTitle(UUID ownerId, String resourceType, UUID resourceId) {
        return switch (resourceType) {
            case "ALBUM" -> albumRepository.findByIdAndUserId(resourceId, ownerId)
                    .map(MemoryAlbum::getTitle)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Album not found"));
            case "FOLDER" -> sourceRepository.findByIdAndUserId(resourceId, ownerId)
                    .map(MemorySource::getFolderName)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Folder source not found"));
            case "MEDIA" -> mediaFileRepository.findByIdAndUserId(resourceId, ownerId)
                    .map(MediaFile::getFileName)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory file not found"));
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported resourceType: " + resourceType);
        };
    }

    private List<MediaFile> resolveTargetMediaFiles(UUID ownerId, String resourceType, UUID resourceId) {
        return switch (resourceType) {
            case "ALBUM" -> {
                albumRepository.findByIdAndUserId(resourceId, ownerId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Album not found"));
                yield albumMediaLinkRepository.findByAlbumIdOrderBySortOrderAsc(resourceId).stream()
                        .map(AlbumMediaLink::getMediaFile)
                        .toList();
            }
            case "FOLDER" -> {
                sourceRepository.findByIdAndUserId(resourceId, ownerId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Folder source not found"));
                yield mediaFileRepository.findRegisteredFilesBySourceId(ownerId, resourceId);
            }
            case "MEDIA" -> {
                MediaFile file = mediaFileRepository.findByIdAndUserId(resourceId, ownerId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory file not found"));
                yield List.of(file);
            }
            default -> List.of();
        };
    }

    private int countTargetMediaFiles(UUID ownerId, String resourceType, UUID resourceId) {
        try {
            return resolveTargetMediaFiles(ownerId, resourceType, resourceId).size();
        } catch (ResponseStatusException ex) {
            return 0;
        }
    }

    private static String normalizeResourceType(String value) {
        String upper = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        if (!VALID_RESOURCE_TYPES.contains(upper)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "resourceType must be ALBUM, FOLDER, or MEDIA"
            );
        }
        return upper;
    }

    private static String normalizePermission(String value) {
        if (value == null || value.isBlank()) {
            return "DOWNLOAD";
        }
        String upper = value.trim().toUpperCase(Locale.ROOT);
        if (!VALID_PERMISSIONS.contains(upper)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "permission must be VIEW or DOWNLOAD");
        }
        return upper;
    }

    private static String normalizeOptional(String value, int maxLen) {
        if (value == null) return null;
        String trimmed = value.trim();
        if (trimmed.isEmpty()) return null;
        return trimmed.substring(0, Math.min(maxLen, trimmed.length()));
    }

    private static String generateToken() {
        byte[] bytes = new byte[24];
        TOKEN_RNG.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String uniqueZipEntryName(String rawName, Set<String> usedNames) {
        String safe = (rawName == null || rawName.isBlank()) ? "memory_file" : rawName.replaceAll("[\\\\/]+", "_");
        if (usedNames.add(safe)) {
            return safe;
        }
        int dot = safe.lastIndexOf('.');
        String stem = dot > 0 ? safe.substring(0, dot) : safe;
        String ext = dot > 0 ? safe.substring(dot) : "";
        int suffix = 2;
        while (!usedNames.add(stem + "_" + suffix + ext)) {
            suffix++;
        }
        return stem + "_" + suffix + ext;
    }

    private static String sanitizeZipName(String title) {
        String base = (title == null || title.isBlank()) ? "memora-share" : title.trim();
        return base.replaceAll("[^a-zA-Z0-9._-]+", "_") + ".zip";
    }
}
