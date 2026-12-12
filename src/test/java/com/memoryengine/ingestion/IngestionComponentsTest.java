package com.memoryengine.ingestion;

import com.memoryengine.features.ingestion.hash.Sha256HashService;
import com.memoryengine.features.ingestion.metadata.FileTypeDetectorService;
import com.memoryengine.features.ingestion.metadata.FileTypeDetectorService.DetectedFileType;
import com.memoryengine.features.ingestion.metadata.MediaMetadataExtractorService;
import com.memoryengine.features.ingestion.metadata.MediaMetadataExtractorService.ExtractedMetadata;
import com.memoryengine.features.ingestion.scanner.RecursiveDirectoryScanner;
import com.memoryengine.features.ingestion.scanner.RecursiveDirectoryScanner.TraversalSummary;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IngestionComponentsTest {

    private final FileTypeDetectorService detector = new FileTypeDetectorService();
    private final MediaMetadataExtractorService extractor = new MediaMetadataExtractorService();
    private final Sha256HashService hasher = new Sha256HashService();
    private final RecursiveDirectoryScanner scanner = new RecursiveDirectoryScanner();

    @Test
    void detectsRealMediaAndRejectsSpoofedExtension(@TempDir Path tempDir) throws IOException {
        Path realPng = tempDir.resolve("sample.png");
        writePng(realPng, 120, 80);

        Path spoofedJpg = tempDir.resolve("fake.jpg");
        Files.writeString(spoofedJpg, "#!/bin/sh\necho not an image", StandardCharsets.UTF_8);

        Path realTxt = tempDir.resolve("notes.txt");
        Files.writeString(realTxt, "Memory diary note", StandardCharsets.UTF_8);

        Optional<DetectedFileType> pngResult = detector.detectSupported(realPng);
        Optional<DetectedFileType> spoofedResult = detector.detectSupported(spoofedJpg);
        Optional<DetectedFileType> txtResult = detector.detectSupported(realTxt);

        assertTrue(pngResult.isPresent());
        assertEquals("IMAGE", pngResult.get().mediaCategory());
        assertEquals("image/png", pngResult.get().mimeType());

        assertFalse(spoofedResult.isPresent(), "Spoofed .jpg containing shell script text must be rejected");
        assertTrue(txtResult.isPresent());
        assertEquals("DOCUMENT", txtResult.get().mediaCategory());
    }

    @Test
    void extractsImageDimensionsAndPdfPageCount(@TempDir Path tempDir) throws IOException {
        Path png = tempDir.resolve("photo.png");
        writePng(png, 320, 240);

        Path pdf = tempDir.resolve("album.pdf");
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            doc.addPage(new PDPage());
            doc.addPage(new PDPage());
            doc.save(pdf.toFile());
        }

        ExtractedMetadata imgMeta = extractor.extract(png, "IMAGE", "png");
        ExtractedMetadata pdfMeta = extractor.extract(pdf, "DOCUMENT", "pdf");

        assertEquals(320, imgMeta.width());
        assertEquals(240, imgMeta.height());
        assertEquals(3, pdfMeta.pageCount());
    }

    @Test
    void hashesIdenticalContentConsistentlyAndDetectsChanges(@TempDir Path tempDir) throws IOException {
        Path folderA = Files.createDirectory(tempDir.resolve("A"));
        Path folderB = Files.createDirectory(tempDir.resolve("B"));
        Path fileA = folderA.resolve("copy1.png");
        Path fileB = folderB.resolve("copy2.png");

        writePng(fileA, 64, 64);
        Files.copy(fileA, fileB);

        String hashA = hasher.hashFile(fileA);
        String hashB = hasher.hashFile(fileB);
        assertEquals(64, hashA.length());
        assertEquals(hashA, hashB);

        writePng(fileB, 96, 96);
        assertNotEquals(hashA, hasher.hashFile(fileB));
    }

    @Test
    void scansNestedEmptyAndLargeFoldersInBatches(@TempDir Path tempDir) throws IOException {
        Path emptyDir = Files.createDirectory(tempDir.resolve("empty"));
        List<Path> emptyFound = new ArrayList<>();
        TraversalSummary emptySummary = scanner.scanInBatches(
                emptyDir,
                new AtomicBoolean(false),
                batch -> batch.forEach(e -> emptyFound.add(e.path()))
        );
        assertEquals(0, emptySummary.totalDiscovered());
        assertTrue(emptyFound.isEmpty());

        Path largeRoot = Files.createDirectory(tempDir.resolve("large"));
        Path nested = Files.createDirectories(largeRoot.resolve("2025/trip"));
        for (int i = 0; i < 60; i++) {
            Path target = (i % 2 == 0 ? largeRoot : nested).resolve("note-" + i + ".txt");
            Files.writeString(target, "Entry " + i, StandardCharsets.UTF_8);
        }

        List<Integer> batchSizes = new ArrayList<>();
        TraversalSummary largeSummary = scanner.scanInBatches(
                largeRoot,
                new AtomicBoolean(false),
                batch -> batchSizes.add(batch.size())
        );

        assertEquals(60, largeSummary.totalDiscovered());
        assertEquals(3, batchSizes.size(), "60 files with batch size 25 should emit 3 batches (25, 25, 10)");
        assertEquals(List.of(25, 25, 10), batchSizes);
    }

    @Test
    void detectsExtendedVideoContainersAndRejectsSpoofedVideos() {
        byte[] ebmlWebmHeader = new byte[]{0x1a, 0x45, (byte) 0xdf, (byte) 0xa3, 0x01, 0x00};
        Optional<DetectedFileType> webm = detector.detectSupported("clip.webm", ebmlWebmHeader, null);
        assertTrue(webm.isPresent());
        assertEquals("VIDEO", webm.get().mediaCategory());

        byte[] binaryHeader = new byte[]{0x00, 0x01, 0x02, 0x03, 0x04, 0x05};
        Optional<DetectedFileType> m4v = detector.detectSupported("reel.m4v", binaryHeader, null);
        assertTrue(m4v.isPresent());
        assertEquals("VIDEO", m4v.get().mediaCategory());
        assertEquals("video/x-m4v", m4v.get().mimeType());

        Optional<DetectedFileType> spoofedMp4 = detector.detectSupported(
                "fake.mp4",
                "just plain text".getBytes(StandardCharsets.UTF_8),
                "text/plain"
        );
        assertFalse(spoofedMp4.isPresent());
    }

    private static void writePng(Path target, int width, int height) throws IOException {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        ImageIO.write(img, "png", target.toFile());
    }
}
