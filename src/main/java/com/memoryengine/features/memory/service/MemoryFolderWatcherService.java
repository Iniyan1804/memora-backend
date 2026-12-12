package com.memoryengine.features.memory.service;

import com.memoryengine.features.memory.model.MemorySource;
import com.memoryengine.features.memory.repository.MemorySourceRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

@Service
public class MemoryFolderWatcherService {

    private static final Logger log = LoggerFactory.getLogger(MemoryFolderWatcherService.class);
    private static final int MAX_WATCHED_DIRS_PER_SOURCE = 400;

    private final MemorySourceRepository sourceRepository;
    private final MemorySourceService sourceService;

    private WatchService watchService;
    private final Map<WatchKey, UUID> keyToSourceId = new ConcurrentHashMap<>();
    private final Map<UUID, Set<WatchKey>> sourceToKeys = new ConcurrentHashMap<>();
    private final Map<UUID, ScheduledFuture<?>> pendingRescans = new ConcurrentHashMap<>();
    private final Map<UUID, List<SseEmitter>> userEmitters = new ConcurrentHashMap<>();

    private final ExecutorService watcherExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "memory-folder-watcher");
        t.setDaemon(true);
        return t;
    });

    private final ScheduledExecutorService debounceExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "memory-rescan-debounce");
        t.setDaemon(true);
        return t;
    });

    public MemoryFolderWatcherService(
            MemorySourceRepository sourceRepository,
            MemorySourceService sourceService
    ) {
        this.sourceRepository = sourceRepository;
        this.sourceService = sourceService;
    }

    @PostConstruct
    public void start() {
        try {
            this.watchService = FileSystems.getDefault().newWatchService();
            watcherExecutor.submit(this::pollEvents);

            List<MemorySource> existing = sourceRepository.findAll();
            for (MemorySource source : existing) {
                if ("DESKTOP_PATH".equals(source.getSourceMode())) {
                    watchSource(source);
                }
            }
        } catch (IOException ex) {
            log.warn("Unable to initialize WatchService: {}", ex.getMessage());
        }
    }

    @PreDestroy
    public void stop() {
        watcherExecutor.shutdownNow();
        debounceExecutor.shutdownNow();
        if (watchService != null) {
            try {
                watchService.close();
            } catch (IOException ignored) {
                // Ignore close errors on shutdown
            }
        }
    }

    public SseEmitter registerEmitter(UUID userId) {
        SseEmitter emitter = new SseEmitter(0L);
        userEmitters.computeIfAbsent(userId, ignored -> new CopyOnWriteArrayList<>()).add(emitter);

        emitter.onCompletion(() -> removeEmitter(userId, emitter));
        emitter.onTimeout(() -> removeEmitter(userId, emitter));
        emitter.onError(ex -> removeEmitter(userId, emitter));

        try {
            emitter.send(SseEmitter.event().name("connected").data("ready"));
        } catch (IOException ex) {
            removeEmitter(userId, emitter);
        }
        return emitter;
    }

    public void watchSource(MemorySource source) {
        if (watchService == null || !"DESKTOP_PATH".equals(source.getSourceMode())) {
            return;
        }
        unwatchSource(source.getId());

        Path root = Paths.get(source.getRootPath());
        if (!Files.isDirectory(root)) {
            return;
        }

        Set<WatchKey> registeredKeys = ConcurrentHashMap.newKeySet();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (registeredKeys.size() >= MAX_WATCHED_DIRS_PER_SOURCE) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    if (!dir.equals(root) && MemorySourceService.isSkippedDirectoryName(dir)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    try {
                        WatchKey key = dir.register(
                                watchService,
                                StandardWatchEventKinds.ENTRY_CREATE,
                                StandardWatchEventKinds.ENTRY_DELETE,
                                StandardWatchEventKinds.ENTRY_MODIFY
                        );
                        keyToSourceId.put(key, source.getId());
                        registeredKeys.add(key);
                    } catch (IOException ignored) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
            });
            sourceToKeys.put(source.getId(), registeredKeys);
        } catch (IOException ex) {
            log.debug("Failed to watch source {}: {}", source.getRootPath(), ex.getMessage());
        }
    }

    public void unwatchSource(UUID sourceId) {
        Set<WatchKey> keys = sourceToKeys.remove(sourceId);
        if (keys != null) {
            for (WatchKey key : keys) {
                keyToSourceId.remove(key);
                key.cancel();
            }
        }
    }

    public void notifyUserSourcesUpdated(UUID userId) {
        List<SseEmitter> emitters = userEmitters.get(userId);
        if (emitters == null || emitters.isEmpty()) return;

        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("sources-updated").data(System.currentTimeMillis()));
            } catch (IOException ex) {
                removeEmitter(userId, emitter);
            }
        }
    }

    private void removeEmitter(UUID userId, SseEmitter emitter) {
        List<SseEmitter> emitters = userEmitters.get(userId);
        if (emitters != null) {
            emitters.remove(emitter);
        }
    }

    private void pollEvents() {
        while (!Thread.currentThread().isInterrupted()) {
            WatchKey key;
            try {
                key = watchService.take();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception ex) {
                break;
            }

            UUID sourceId = keyToSourceId.get(key);
            boolean hasChanges = false;
            for (WatchEvent<?> event : key.pollEvents()) {
                if (event.kind() != StandardWatchEventKinds.OVERFLOW) {
                    hasChanges = true;
                }
            }

            boolean valid = key.reset();
            if (!valid && sourceId != null) {
                keyToSourceId.remove(key);
            }

            if (hasChanges && sourceId != null) {
                scheduleDebouncedRescan(sourceId);
            }
        }
    }

    private void scheduleDebouncedRescan(UUID sourceId) {
        ScheduledFuture<?> existing = pendingRescans.get(sourceId);
        if (existing != null) {
            existing.cancel(false);
        }

        ScheduledFuture<?> task = debounceExecutor.schedule(() -> {
            pendingRescans.remove(sourceId);
            sourceRepository.findById(sourceId).ifPresent(source -> {
                try {
                    UUID userId = source.getUser().getId();
                    sourceService.rescanSource(userId, sourceId);
                    watchSource(source);
                    notifyUserSourcesUpdated(userId);
                } catch (Exception ex) {
                    log.debug("Auto-rescan failed for source {}: {}", sourceId, ex.getMessage());
                }
            });
        }, 900, TimeUnit.MILLISECONDS);

        pendingRescans.put(sourceId, task);
    }
}
