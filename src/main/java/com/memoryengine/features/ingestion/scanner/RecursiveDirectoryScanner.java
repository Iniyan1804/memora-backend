package com.memoryengine.features.ingestion.scanner;

import com.memoryengine.features.memory.service.MemorySourceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

@Component
public class RecursiveDirectoryScanner {

    private static final Logger log = LoggerFactory.getLogger(RecursiveDirectoryScanner.class);
    private static final int BATCH_SIZE = 25;

    public record ScannedEntry(Path path, BasicFileAttributes attributes) {
    }

    public record TraversalSummary(long totalDiscovered, long skippedEntries) {
    }

    /**
     * Walks a directory tree recursively without following symbolic links,
     * streaming discovered files in bounded batches and safely skipping inaccessible paths.
     */
    public TraversalSummary scanInBatches(
            Path root,
            AtomicBoolean cancelledFlag,
            Consumer<List<ScannedEntry>> batchConsumer
    ) throws IOException {
        List<ScannedEntry> buffer = new ArrayList<>(BATCH_SIZE);
        final long[] discovered = {0};
        final long[] skipped = {0};

        // EnumSet.noneOf(FileVisitOption.class) ensures symbolic links are NOT followed (prevents symlink loops)
        Files.walkFileTree(root, EnumSet.noneOf(FileVisitOption.class), Integer.MAX_VALUE, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (cancelledFlag.get()) {
                    return FileVisitResult.TERMINATE;
                }
                if (attrs.isSymbolicLink() || !Files.isReadable(dir)) {
                    skipped[0]++;
                    return FileVisitResult.SKIP_SUBTREE;
                }
                if (!dir.equals(root) && MemorySourceService.isSkippedDirectoryName(dir)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (cancelledFlag.get()) {
                    return FileVisitResult.TERMINATE;
                }
                if (attrs.isSymbolicLink() || !attrs.isRegularFile() || !Files.isReadable(file)) {
                    skipped[0]++;
                    return FileVisitResult.CONTINUE;
                }

                String name = file.getFileName() != null ? file.getFileName().toString() : "";
                if (name.startsWith(".") || "desktop.ini".equalsIgnoreCase(name) || "thumbs.db".equalsIgnoreCase(name)) {
                    return FileVisitResult.CONTINUE;
                }

                discovered[0]++;
                buffer.add(new ScannedEntry(file, attrs));
                if (buffer.size() >= BATCH_SIZE) {
                    batchConsumer.accept(new ArrayList<>(buffer));
                    buffer.clear();
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                log.debug("Skipping inaccessible path {}: {}", file, exc.getMessage());
                skipped[0]++;
                return FileVisitResult.SKIP_SUBTREE;
            }
        });

        if (!buffer.isEmpty() && !cancelledFlag.get()) {
            batchConsumer.accept(buffer);
        }

        return new TraversalSummary(discovered[0], skipped[0]);
    }
}
