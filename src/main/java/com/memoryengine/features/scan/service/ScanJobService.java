package com.memoryengine.features.scan.service;

import com.memoryengine.features.ingestion.scanner.RecursiveDirectoryScanner;
import com.memoryengine.features.ingestion.scanner.RecursiveDirectoryScanner.TraversalSummary;
import com.memoryengine.features.media.dto.MediaDtos.BrowserFileCheckItem;
import com.memoryengine.features.media.dto.MediaDtos.BrowserFileMetadataItem;
import com.memoryengine.features.media.dto.MediaDtos.BrowserIncrementalCheckResponse;
import com.memoryengine.features.media.repository.SourceMediaLinkRepository;
import com.memoryengine.features.media.service.MediaIngestionService;
import com.memoryengine.features.media.service.MediaIngestionService.BatchOutcome;
import com.memoryengine.features.media.service.MediaIngestionService.BrowserUploadPayload;
import com.memoryengine.features.memory.model.MemorySource;
import com.memoryengine.features.memory.repository.MemorySourceRepository;
import com.memoryengine.features.scan.dto.ScanDtos.ScanJobDto;
import com.memoryengine.features.scan.entity.ScanJob;
import com.memoryengine.features.scan.repository.ScanJobRepository;
import com.memoryengine.features.user.model.User;
import com.memoryengine.features.user.repository.UserRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class ScanJobService {

    private static final Logger log = LoggerFactory.getLogger(ScanJobService.class);
    private static final List<String> ACTIVE_STATUSES = List.of("PENDING", "RUNNING");

    private final ScanJobRepository scanJobRepository;
    private final MemorySourceRepository sourceRepository;
    private final UserRepository userRepository;
    private final SourceMediaLinkRepository linkRepository;
    private final RecursiveDirectoryScanner directoryScanner;
    private final MediaIngestionService ingestionService;

    private final ExecutorService scanExecutor = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "memory-ingestion-worker");
        t.setDaemon(true);
        return t;
    });

    private final Map<UUID, AtomicBoolean> cancellationFlags = new ConcurrentHashMap<>();

    public ScanJobService(
            ScanJobRepository scanJobRepository,
            MemorySourceRepository sourceRepository,
            UserRepository userRepository,
            SourceMediaLinkRepository linkRepository,
            RecursiveDirectoryScanner directoryScanner,
            MediaIngestionService ingestionService
    ) {
        this.scanJobRepository = scanJobRepository;
        this.sourceRepository = sourceRepository;
        this.userRepository = userRepository;
        this.linkRepository = linkRepository;
        this.directoryScanner = directoryScanner;
        this.ingestionService = ingestionService;
    }

    @PreDestroy
    public void shutdown() {
        scanExecutor.shutdownNow();
    }

    @Transactional
    public ScanJobDto startDesktopScan(UUID userId, UUID sourceId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        MemorySource source = sourceRepository.findByIdAndUserId(sourceId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory source not found"));

        if (!source.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Source is disabled. Enable it before scanning.");
        }
        if (scanJobRepository.existsBySourceIdAndStatusIn(sourceId, ACTIVE_STATUSES)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A scan is already running for this source.");
        }

        Path rootPath = Paths.get(source.getRootPath()).toAbsolutePath().normalize();
        if (!Files.exists(rootPath) || !Files.isDirectory(rootPath)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Source folder no longer exists: " + rootPath);
        }

        ScanJob job = new ScanJob();
        job.setUser(user);
        job.setSource(source);
        job.setStatus("PENDING");
        job.setStartedAt(Instant.now());
        job = scanJobRepository.save(job);

        source.setScanStatus("SCANNING");
        sourceRepository.save(source);

        UUID jobId = job.getId();
        AtomicBoolean cancelled = new AtomicBoolean(false);
        cancellationFlags.put(jobId, cancelled);

        scanExecutor.submit(() -> executeDesktopScan(jobId, userId, sourceId, rootPath, cancelled));
        return toDto(job);
    }

    @Transactional
    public ScanJobDto startBrowserScan(UUID userId, UUID sourceId, long totalDiscovered) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        MemorySource source = sourceRepository.findByIdAndUserId(sourceId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory source not found"));

        if (!source.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Source is disabled. Enable it before scanning.");
        }
        if (scanJobRepository.existsBySourceIdAndStatusIn(sourceId, ACTIVE_STATUSES)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A scan is already running for this source.");
        }

        ScanJob job = new ScanJob();
        job.setUser(user);
        job.setSource(source);
        job.setStatus("RUNNING");
        job.setTotalDiscovered(Math.max(0, totalDiscovered));
        job.setStartedAt(Instant.now());
        job = scanJobRepository.save(job);

        source.setScanStatus("SCANNING");
        sourceRepository.save(source);

        return toDto(job);
    }

    @Transactional
    public BrowserIncrementalCheckResponse checkBrowserIncremental(
            UUID userId,
            UUID sourceId,
            UUID jobId,
            List<BrowserFileCheckItem> items
    ) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        MemorySource source = sourceRepository.findByIdAndUserId(sourceId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory source not found"));
        ScanJob job = scanJobRepository.findByIdAndUserId(jobId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Scan job not found"));

        if ("CANCELLED".equals(job.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Scan job was cancelled");
        }

        BrowserIncrementalCheckResponse res = ingestionService.checkBrowserIncremental(user, source, items);
        job.setSkippedFiles(job.getSkippedFiles() + res.skippedUnchangedCount());
        job.setDuplicateFiles(job.getDuplicateFiles() + res.linkedDuplicateCount());
        job.setProcessedFiles(job.getProcessedFiles() + res.skippedUnchangedCount() + res.linkedDuplicateCount());
        scanJobRepository.save(job);
        return res;
    }

    @Transactional
    public ScanJobDto ingestBrowserBatch(
            UUID userId,
            UUID sourceId,
            UUID jobId,
            List<BrowserUploadPayload> batch
    ) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        MemorySource source = sourceRepository.findByIdAndUserId(sourceId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory source not found"));
        ScanJob job = scanJobRepository.findByIdAndUserId(jobId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Scan job not found"));

        if ("CANCELLED".equals(job.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Scan job was cancelled");
        }

        BatchOutcome outcome = ingestionService.ingestBrowserBatch(user, source, batch);
        applyOutcomeToJob(job, outcome);
        return toDto(scanJobRepository.save(job));
    }

    @Transactional
    public ScanJobDto completeBrowserScan(
            UUID userId,
            UUID sourceId,
            UUID jobId,
            long skippedFiles,
            long errorCount,
            List<String> activePaths
    ) {
        MemorySource source = sourceRepository.findByIdAndUserId(sourceId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory source not found"));
        ScanJob job = scanJobRepository.findByIdAndUserId(jobId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Scan job not found"));

        if (activePaths != null && !activePaths.isEmpty()) {
            linkRepository.deleteBySourceIdAndSourceFilePathNotIn(source.getId(), activePaths);
        }

        job.setSkippedFiles(job.getSkippedFiles() + Math.max(0, skippedFiles));
        job.setErrorCount(job.getErrorCount() + Math.max(0, errorCount));
        if (!"CANCELLED".equals(job.getStatus())) {
            job.setStatus("COMPLETED");
        }
        job.setCurrentFile(null);
        job.setCompletedAt(Instant.now());
        scanJobRepository.save(job);

        ingestionService.refreshSourceAggregates(source, job.getSkippedFiles(), job.getErrorCount());
        return toDto(job);
    }

    @Transactional(readOnly = true)
    public ScanJobDto getJob(UUID userId, UUID jobId) {
        ScanJob job = scanJobRepository.findByIdAndUserId(jobId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Scan job not found"));
        return toDto(job);
    }

    @Transactional
    public ScanJobDto cancelJob(UUID userId, UUID jobId) {
        ScanJob job = scanJobRepository.findByIdAndUserId(jobId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Scan job not found"));

        AtomicBoolean flag = cancellationFlags.get(jobId);
        if (flag != null) {
            flag.set(true);
        }
        if (ACTIVE_STATUSES.contains(job.getStatus())) {
            job.setStatus("CANCELLED");
            job.setCompletedAt(Instant.now());
            scanJobRepository.save(job);
            MemorySource source = job.getSource();
            source.setScanStatus("CANCELLED");
            sourceRepository.save(source);
        }
        return toDto(job);
    }

    public ScanJobDto toDto(ScanJob job) {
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

    private void executeDesktopScan(
            UUID jobId,
            UUID userId,
            UUID sourceId,
            Path rootPath,
            AtomicBoolean cancelled
    ) {
        try {
            User user = userRepository.findById(userId).orElseThrow();
            MemorySource source = sourceRepository.findById(sourceId).orElseThrow();

            ScanJob job = scanJobRepository.findById(jobId).orElseThrow();
            job.setStatus("RUNNING");
            scanJobRepository.save(job);

            List<String> discoveredPaths = new java.util.ArrayList<>();

            TraversalSummary traversal = directoryScanner.scanInBatches(rootPath, cancelled, batch -> {
                for (var entry : batch) {
                    discoveredPaths.add(entry.path().toAbsolutePath().normalize().toString());
                }
                BatchOutcome outcome = ingestionService.ingestDesktopBatch(user, source, batch);
                ScanJob current = scanJobRepository.findById(jobId).orElse(null);
                if (current != null && !cancelled.get()) {
                    current.setTotalDiscovered(current.getTotalDiscovered() + batch.size());
                    applyOutcomeToJob(current, outcome);
                    scanJobRepository.save(current);
                }
            });

            ScanJob finalJob = scanJobRepository.findById(jobId).orElseThrow();
            if (cancelled.get()) {
                finalJob.setStatus("CANCELLED");
                finalJob.setCompletedAt(Instant.now());
                scanJobRepository.save(finalJob);
                source.setScanStatus("CANCELLED");
                sourceRepository.save(source);
                return;
            }

            if (!discoveredPaths.isEmpty()) {
                linkRepository.deleteBySourceIdAndSourceFilePathNotIn(source.getId(), discoveredPaths);
            }

            finalJob.setTotalDiscovered(traversal.totalDiscovered());
            finalJob.setSkippedFiles(finalJob.getSkippedFiles() + traversal.skippedEntries());
            finalJob.setStatus("COMPLETED");
            finalJob.setCurrentFile(null);
            finalJob.setCompletedAt(Instant.now());
            scanJobRepository.save(finalJob);

            ingestionService.refreshSourceAggregates(source, finalJob.getSkippedFiles(), finalJob.getErrorCount());
        } catch (Exception ex) {
            log.error("Background scan job {} failed: {}", jobId, ex.getMessage(), ex);
            scanJobRepository.findById(jobId).ifPresent(failed -> {
                failed.setStatus("FAILED");
                failed.setErrorMessage(ex.getMessage());
                failed.setCompletedAt(Instant.now());
                scanJobRepository.save(failed);
            });
            sourceRepository.findById(sourceId).ifPresent(src -> {
                src.setScanStatus("ERROR");
                sourceRepository.save(src);
            });
        } finally {
            cancellationFlags.remove(jobId);
        }
    }

    private static void applyOutcomeToJob(ScanJob job, BatchOutcome outcome) {
        job.setProcessedFiles(job.getProcessedFiles() + outcome.processed());
        job.setNewlyIndexed(job.getNewlyIndexed() + outcome.newlyIndexed());
        job.setUpdatedFiles(job.getUpdatedFiles() + outcome.updated());
        job.setDuplicateFiles(job.getDuplicateFiles() + outcome.duplicates());
        job.setSkippedFiles(job.getSkippedFiles() + outcome.skipped());
        job.setErrorCount(job.getErrorCount() + outcome.errors());
        if (outcome.lastFileName() != null) {
            String name = outcome.lastFileName();
            job.setCurrentFile(name.length() > 512 ? name.substring(0, 512) : name);
        }
    }
}
