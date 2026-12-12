package com.memoryengine.features.memory.service;

import com.memoryengine.features.memory.dto.MemorySourceDtos.BrowseResponse;
import com.memoryengine.features.memory.dto.MemorySourceDtos.ConnectAndScanRequest;
import com.memoryengine.features.memory.dto.MemorySourceDtos.ConnectSourceItem;
import com.memoryengine.features.memory.dto.MemorySourceDtos.DashboardSummaryResponse;
import com.memoryengine.features.memory.dto.MemorySourceDtos.DirectoryEntry;
import com.memoryengine.features.memory.dto.MemorySourceDtos.DriveInfo;
import com.memoryengine.features.memory.dto.MemorySourceDtos.InspectResponse;
import com.memoryengine.features.memory.dto.MemorySourceDtos.MemorySourceDetailDto;
import com.memoryengine.features.memory.dto.MemorySourceDtos.MemorySourceDto;
import com.memoryengine.features.memory.dto.MemorySourceDtos.QuickLocation;
import com.memoryengine.features.memory.dto.MemorySourceDtos.RegisterSourceRequest;
import com.memoryengine.features.memory.dto.MemorySourceDtos.ScanResultResponse;
import com.memoryengine.features.memory.dto.MemorySourceDtos.SourceCounts;
import com.memoryengine.features.memory.model.Memory;
import com.memoryengine.features.memory.model.MemorySource;
import com.memoryengine.features.memory.repository.MemoryRepository;
import com.memoryengine.features.memory.repository.MemorySourceRepository;
import com.memoryengine.features.scan.dto.ScanDtos.ScanJobDto;
import com.memoryengine.features.scan.entity.ScanJob;
import com.memoryengine.features.scan.repository.ScanJobRepository;
import com.memoryengine.features.user.model.User;
import com.memoryengine.features.user.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import javax.swing.filechooser.FileSystemView;
import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

@Service
public class MemorySourceService {

    private static final Set<String> PHOTO_EXTENSIONS = Set.of(
            "jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp", "tiff", "tif", "raw", "cr2", "nef", "arw", "dng"
    );

    private static final Set<String> VIDEO_EXTENSIONS = Set.of(
            "mp4", "mov", "mkv", "avi", "wmv", "webm", "m4v", "3gp", "mts"
    );

    private static final Set<String> AUDIO_EXTENSIONS = Set.of(
            "mp3", "wav", "m4a", "aac", "flac", "ogg", "opus", "wma"
    );

    private static final Set<String> DOCUMENT_EXTENSIONS = Set.of(
            "pdf", "doc", "docx", "txt", "md", "rtf", "csv", "xls", "xlsx", "ppt", "pptx", "odt"
    );

    private static final Set<String> SKIPPED_SYSTEM_DIRS = Set.of(
            "$recycle.bin",
            "system volume information",
            "windows",
            "program files",
            "program files (x86)",
            "programdata",
            "recovery",
            "msocache",
            "perflogs",
            "node_modules",
            ".git",
            ".venv",
            "appdata"
    );

    private static final int MAX_INDEXED_FILES_PER_SCAN = 25_000;

    private final MemorySourceRepository sourceRepository;
    private final MemoryRepository memoryRepository;
    private final UserRepository userRepository;
    private final ScanJobRepository scanJobRepository;

    public MemorySourceService(
            MemorySourceRepository sourceRepository,
            MemoryRepository memoryRepository,
            UserRepository userRepository,
            ScanJobRepository scanJobRepository
    ) {
        this.sourceRepository = sourceRepository;
        this.memoryRepository = memoryRepository;
        this.userRepository = userRepository;
        this.scanJobRepository = scanJobRepository;
    }

    public BrowseResponse browse(String requestedPath) {
        List<DriveInfo> drives = listSystemDrives();
        List<QuickLocation> quickLocations = listQuickLocations();

        if (requestedPath == null || requestedPath.isBlank()) {
            return new BrowseResponse(null, null, drives, quickLocations, List.of());
        }

        Path target = normalizeDirectory(requestedPath);
        Path parent = target.getParent();
        String parentPath = parent != null ? parent.toString() : null;

        List<DirectoryEntry> folders = new ArrayList<>();
        try (Stream<Path> children = Files.list(target)) {
            children.filter(Files::isDirectory)
                    .filter(p -> !isSkippedDirectoryName(p))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .forEach(dir -> {
                        String name = dir.getFileName() != null ? dir.getFileName().toString() : dir.toString();
                        boolean hasChildren = hasReadableSubfolders(dir);
                        folders.add(new DirectoryEntry(name, dir.toString(), hasChildren));
                    });
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Cannot read folders inside " + target);
        }

        return new BrowseResponse(target.toString(), parentPath, drives, quickLocations, folders);
    }

    public InspectResponse inspectPath(String rawPath) {
        Path path = normalizeDirectory(rawPath);
        boolean isDrive = isDriveRoot(path);
        String folderName = resolveDisplayName(path, isDrive);
        ScanStats stats = walkAndCollect(path, false);

        return new InspectResponse(
                folderName,
                path.toString(),
                isDrive,
                true,
                stats.toCounts()
        );
    }

    @Transactional(readOnly = true)
    public List<MemorySourceDto> listUserSources(UUID userId) {
        return sourceRepository.findByUserIdOrderByCreatedAtAsc(userId)
                .stream()
                .map(s -> toDto(s, userId))
                .toList();
    }

    @Transactional
    public MemorySourceDto registerSource(UUID userId, RegisterSourceRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        String mode = request.sourceMode() != null && !request.sourceMode().isBlank()
                ? request.sourceMode().trim().toUpperCase(Locale.ROOT)
                : "WEB_HANDLE";

        String resolvedPath = "DESKTOP_PATH".equals(mode)
                ? normalizeDirectory(request.rootPath()).toString()
                : sanitizeClientPath(request.rootPath());

        if (sourceRepository.findByUserIdAndRootPathIgnoreCase(userId, resolvedPath).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This folder source is already registered");
        }

        MemorySource source = new MemorySource();
        source.setUser(user);
        source.setSourceMode(mode);
        source.setFolderName(request.folderName().trim());
        source.setRootPath(resolvedPath);
        source.setDrive(request.drive());
        source.setEnabled(true);
        source.setScanStatus("PENDING");
        return toDto(sourceRepository.save(source), userId);
    }

    @Transactional(readOnly = true)
    public MemorySourceDetailDto getSourceDetail(UUID userId, UUID sourceId) {
        MemorySource source = sourceRepository.findByIdAndUserId(sourceId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory source not found"));

        List<ScanJobDto> jobs = scanJobRepository.findTop10BySourceIdAndUserIdOrderByCreatedAtDesc(sourceId, userId)
                .stream()
                .map(MemorySourceService::toScanJobDto)
                .toList();

        return new MemorySourceDetailDto(toDto(source, userId), jobs);
    }

    @Transactional
    public MemorySourceDto toggleSourceEnabled(UUID userId, UUID sourceId) {
        MemorySource source = sourceRepository.findByIdAndUserId(sourceId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory source not found"));
        source.setEnabled(!source.isEnabled());
        return toDto(sourceRepository.save(source), userId);
    }

    @Transactional(readOnly = true)
    public DashboardSummaryResponse getDashboardSummary(UUID userId) {
        List<MemorySourceDto> sources = listUserSources(userId);
        SourceCounts totals = sumCounts(sources);
        return new DashboardSummaryResponse(!sources.isEmpty(), sources.size(), totals, sources);
    }

    @Transactional
    public ScanResultResponse connectAndScan(UUID userId, ConnectAndScanRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        long newlyIndexedTotal = 0;
        List<MemorySourceDto> savedSources = new ArrayList<>();

        for (ConnectSourceItem item : request.sources()) {
            String mode = item.sourceMode() != null && !item.sourceMode().isBlank()
                    ? item.sourceMode().trim().toUpperCase(Locale.ROOT)
                    : "DESKTOP_PATH";

            if ("WEB_HANDLE".equals(mode)) {
                MemorySource source = upsertSource(user, mode, item.folderName(), item.rootPath(), item.drive());
                source.setPhotoCount(safeCount(item.photoCount()));
                source.setVideoCount(safeCount(item.videoCount()));
                source.setAudioCount(safeCount(item.audioCount()));
                source.setDocumentCount(safeCount(item.documentCount()));
                source.setOtherCount(safeCount(item.otherCount()));
                source.setTotalBytes(safeCount(item.totalBytes()));
                source.setScanStatus("INDEXED");
                source.setLastScannedAt(Instant.now());
                savedSources.add(toDto(sourceRepository.save(source)));
                continue;
            }

            Path path = normalizeDirectory(item.rootPath());
            boolean isDrive = item.drive() || isDriveRoot(path);
            String folderName = resolveDisplayName(path, isDrive);

            MemorySource source = upsertSource(user, "DESKTOP_PATH", folderName, path.toString(), isDrive);
            source.setScanStatus("SCANNING");
            source = sourceRepository.save(source);

            long added = performDesktopScan(user, source, path);
            newlyIndexedTotal += added;
            savedSources.add(toDto(sourceRepository.save(source)));
        }

        List<MemorySourceDto> allUserSources = listUserSources(userId);
        return new ScanResultResponse(allUserSources, sumCounts(allUserSources), newlyIndexedTotal);
    }

    @Transactional
    public ScanResultResponse rescanSource(UUID userId, UUID sourceId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        MemorySource source = sourceRepository.findByIdAndUserId(sourceId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory source not found"));

        if (!"DESKTOP_PATH".equals(source.getSourceMode())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Web folder handles must be rescanned from the browser");
        }

        Path path = normalizeDirectory(source.getRootPath());
        long added = performDesktopScan(user, source, path);
        sourceRepository.save(source);

        List<MemorySourceDto> allSources = listUserSources(userId);
        return new ScanResultResponse(allSources, sumCounts(allSources), added);
    }

    @Transactional
    public void disconnectSource(UUID userId, UUID sourceId) {
        MemorySource source = sourceRepository.findByIdAndUserId(sourceId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory source not found"));
        sourceRepository.delete(source);
    }

    private MemorySource upsertSource(User user, String mode, String folderName, String rootPath, boolean isDrive) {
        return sourceRepository.findByUserIdAndRootPathIgnoreCase(user.getId(), rootPath)
                .map(existing -> {
                    existing.setSourceMode(mode);
                    existing.setFolderName(folderName);
                    existing.setDrive(isDrive);
                    return existing;
                })
                .orElseGet(() -> {
                    MemorySource created = new MemorySource();
                    created.setUser(user);
                    created.setSourceMode(mode);
                    created.setFolderName(folderName);
                    created.setRootPath(rootPath);
                    created.setDrive(isDrive);
                    return created;
                });
    }

    private long performDesktopScan(User user, MemorySource source, Path path) {
        ScanStats stats = walkAndCollect(path, true);

        source.setPhotoCount(stats.photoCount);
        source.setVideoCount(stats.videoCount);
        source.setAudioCount(stats.audioCount);
        source.setDocumentCount(stats.documentCount);
        source.setOtherCount(stats.otherCount);
        source.setTotalBytes(stats.totalBytes);
        source.setScanStatus("INDEXED");
        source.setLastScannedAt(Instant.now());

        long inserted = 0;
        List<Memory> toSave = new ArrayList<>();

        for (IndexedFileCandidate candidate : stats.candidates) {
            if (memoryRepository.findByUserIdAndStorageKey(user.getId(), candidate.fullPath).isPresent()) {
                continue;
            }
            Memory memory = new Memory();
            memory.setUser(user);
            memory.setSource(source);
            memory.setTitle(candidate.fileName);
            memory.setMediaType(candidate.mediaType);
            memory.setStorageKey(candidate.fullPath);
            memory.setMimeType(candidate.mimeType);
            memory.setFileSize(candidate.size);
            memory.setCapturedAt(candidate.capturedAt);
            memory.setStatus("INDEXED");
            toSave.add(memory);
            inserted++;

            if (toSave.size() >= 500) {
                memoryRepository.saveAll(toSave);
                toSave.clear();
            }
        }

        if (!toSave.isEmpty()) {
            memoryRepository.saveAll(toSave);
        }

        // Remove indexed rows whose original files were deleted from this folder
        List<Memory> existingMemories = memoryRepository.findBySourceId(source.getId());
        if (!existingMemories.isEmpty()) {
            Set<String> presentPaths = new HashSet<>();
            for (IndexedFileCandidate candidate : stats.candidates) {
                presentPaths.add(candidate.fullPath);
            }
            List<Memory> deleted = existingMemories.stream()
                    .filter(m -> !presentPaths.contains(m.getStorageKey()))
                    .toList();
            if (!deleted.isEmpty()) {
                memoryRepository.deleteAllInBatch(deleted);
            }
        }

        return inserted;
    }

    private ScanStats walkAndCollect(Path root, boolean collectCandidates) {
        ScanStats stats = new ScanStats();
        Set<String> seenKeys = new HashSet<>();

        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (!dir.equals(root) && isSkippedDirectoryName(dir)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (!attrs.isRegularFile()) {
                        return FileVisitResult.CONTINUE;
                    }

                    String name = file.getFileName() != null ? file.getFileName().toString() : "";
                    if (name.startsWith(".") || "desktop.ini".equalsIgnoreCase(name) || "thumbs.db".equalsIgnoreCase(name)) {
                        return FileVisitResult.CONTINUE;
                    }

                    long size = attrs.size();
                    stats.totalBytes += size;
                    String mediaType = classifyExtension(name);

                    switch (mediaType) {
                        case "PHOTO" -> stats.photoCount++;
                        case "VIDEO" -> stats.videoCount++;
                        case "AUDIO" -> stats.audioCount++;
                        case "DOCUMENT" -> stats.documentCount++;
                        default -> stats.otherCount++;
                    }

                    if (collectCandidates && !"OTHER".equals(mediaType) && stats.candidates.size() < MAX_INDEXED_FILES_PER_SCAN) {
                        String fullPath = file.toString();
                        if (fullPath.length() <= 512 && seenKeys.add(fullPath)) {
                            String mimeType = probeMimeType(file, mediaType);
                            Instant capturedAt = attrs.lastModifiedTime() != null
                                    ? attrs.lastModifiedTime().toInstant()
                                    : Instant.now();
                            stats.candidates.add(new IndexedFileCandidate(name, mediaType, fullPath, mimeType, size, capturedAt));
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
            });
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unable to read path: " + root);
        }

        return stats;
    }

    private List<DriveInfo> listSystemDrives() {
        FileSystemView fsv = FileSystemView.getFileSystemView();
        File[] roots = File.listRoots();
        if (roots == null) return List.of();

        List<DriveInfo> drives = new ArrayList<>();
        for (File root : roots) {
            if (!root.exists()) continue;
            String displayName = fsv.getSystemDisplayName(root);
            if (displayName == null || displayName.isBlank()) {
                displayName = "Drive (" + root.getAbsolutePath() + ")";
            }
            drives.add(new DriveInfo(
                    displayName,
                    root.getAbsolutePath(),
                    root.getTotalSpace(),
                    root.getUsableSpace()
            ));
        }
        return drives;
    }

    private List<QuickLocation> listQuickLocations() {
        String userHome = System.getProperty("user.home");
        if (userHome == null || userHome.isBlank()) return List.of();

        List<String> names = List.of("Pictures", "Videos", "Documents", "Music", "Desktop", "Downloads");
        List<QuickLocation> locations = new ArrayList<>();
        for (String name : names) {
            Path candidate = Paths.get(userHome, name);
            if (Files.isDirectory(candidate) && Files.isReadable(candidate)) {
                locations.add(new QuickLocation(name, candidate.toString()));
            }
        }
        return locations;
    }

    private static Path normalizeDirectory(String rawPath) {
        try {
            Path path = Paths.get(rawPath.trim()).toAbsolutePath().normalize();
            if (!Files.exists(path) || !Files.isDirectory(path)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Folder or drive does not exist: " + rawPath);
            }
            return path;
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid folder path: " + rawPath);
        }
    }

    private static boolean isDriveRoot(Path path) {
        return path.getParent() == null;
    }

    private static String resolveDisplayName(Path path, boolean isDrive) {
        if (isDrive) {
            FileSystemView fsv = FileSystemView.getFileSystemView();
            String display = fsv.getSystemDisplayName(path.toFile());
            return display != null && !display.isBlank() ? display : path.toString();
        }
        return path.getFileName() != null ? path.getFileName().toString() : path.toString();
    }

    private static boolean hasReadableSubfolders(Path dir) {
        try (Stream<Path> s = Files.list(dir)) {
            return s.anyMatch(p -> Files.isDirectory(p) && !isSkippedDirectoryName(p));
        } catch (IOException ex) {
            return false;
        }
    }

    public static boolean isSkippedDirectoryName(Path dir) {
        Path fileName = dir.getFileName();
        if (fileName == null) return false;
        String lower = fileName.toString().toLowerCase(Locale.ROOT);
        return lower.startsWith(".") || lower.startsWith("$") || SKIPPED_SYSTEM_DIRS.contains(lower);
    }

    private static String classifyExtension(String filename) {
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            return "OTHER";
        }
        String ext = filename.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (PHOTO_EXTENSIONS.contains(ext)) return "PHOTO";
        if (VIDEO_EXTENSIONS.contains(ext)) return "VIDEO";
        if (AUDIO_EXTENSIONS.contains(ext)) return "AUDIO";
        if (DOCUMENT_EXTENSIONS.contains(ext)) return "DOCUMENT";
        return "OTHER";
    }

    private static String probeMimeType(Path file, String mediaType) {
        try {
            String detected = Files.probeContentType(file);
            if (detected != null) return detected;
        } catch (IOException ignored) {
            // Fall through to category default
        }
        return switch (mediaType) {
            case "PHOTO" -> "image/jpeg";
            case "VIDEO" -> "video/mp4";
            case "AUDIO" -> "audio/mpeg";
            case "DOCUMENT" -> "application/octet-stream";
            default -> "application/octet-stream";
        };
    }

    private static long safeCount(Long value) {
        return value != null && value >= 0 ? value : 0L;
    }

    private MemorySourceDto toDto(MemorySource source) {
        return toDto(source, source.getUser().getId());
    }

    private MemorySourceDto toDto(MemorySource source, UUID userId) {
        long totalFiles = source.getPhotoCount()
                + source.getVideoCount()
                + source.getAudioCount()
                + source.getDocumentCount()
                + source.getOtherCount();

        ScanJobDto latestJob = source.getId() != null
                ? scanJobRepository.findFirstBySourceIdAndUserIdOrderByCreatedAtDesc(source.getId(), userId)
                        .map(MemorySourceService::toScanJobDto)
                        .orElse(null)
                : null;

        return new MemorySourceDto(
                source.getId(),
                source.getSourceMode(),
                source.getFolderName(),
                source.getRootPath(),
                source.isDrive(),
                source.isEnabled(),
                new SourceCounts(
                        source.getPhotoCount(),
                        source.getVideoCount(),
                        source.getAudioCount(),
                        source.getDocumentCount(),
                        source.getOtherCount(),
                        totalFiles,
                        source.getTotalBytes()
                ),
                source.getDuplicateCount(),
                source.getSkippedCount(),
                source.getErrorCount(),
                source.getScanStatus(),
                source.getLastScannedAt(),
                source.getCreatedAt(),
                latestJob
        );
    }

    private static ScanJobDto toScanJobDto(ScanJob job) {
        return new ScanJobDto(
                job.getId(),
                job.getSource().getId(),
                job.getStatus(),
                job.getTotalDiscovered(),
                job.getProcessedFiles(),
                job.getNewlyIndexed(),
                job.getUpdatedFiles(),
                job.getDuplicateFiles(),
                job.getSkippedFiles(),
                job.getErrorCount(),
                job.getCurrentFile(),
                job.getErrorMessage(),
                job.getStartedAt(),
                job.getCompletedAt(),
                job.getCreatedAt()
        );
    }

    private static String sanitizeClientPath(String rawPath) {
        String cleaned = rawPath.trim();
        if (cleaned.contains("\0") || cleaned.contains("..")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid folder path");
        }
        return cleaned;
    }

    private static SourceCounts sumCounts(List<MemorySourceDto> sources) {
        long photos = 0;
        long videos = 0;
        long audio = 0;
        long docs = 0;
        long other = 0;
        long bytes = 0;
        for (MemorySourceDto s : sources) {
            photos += s.counts().photoCount();
            videos += s.counts().videoCount();
            audio += s.counts().audioCount();
            docs += s.counts().documentCount();
            other += s.counts().otherCount();
            bytes += s.counts().totalBytes();
        }
        long total = photos + videos + audio + docs + other;
        return new SourceCounts(photos, videos, audio, docs, other, total, bytes);
    }

    private static final class ScanStats {
        long photoCount;
        long videoCount;
        long audioCount;
        long documentCount;
        long otherCount;
        long totalBytes;
        final List<IndexedFileCandidate> candidates = new ArrayList<>();

        SourceCounts toCounts() {
            long total = photoCount + videoCount + audioCount + documentCount + otherCount;
            return new SourceCounts(photoCount, videoCount, audioCount, documentCount, otherCount, total, totalBytes);
        }
    }

    private record IndexedFileCandidate(
            String fileName,
            String mediaType,
            String fullPath,
            String mimeType,
            long size,
            Instant capturedAt
    ) {
    }
}
