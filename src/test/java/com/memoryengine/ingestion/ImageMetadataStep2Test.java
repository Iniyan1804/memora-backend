package com.memoryengine.ingestion;

import com.memoryengine.features.ingestion.hash.Sha256HashService;
import com.memoryengine.features.ingestion.metadata.ImageExifExtractorService;
import com.memoryengine.features.ingestion.metadata.ImageExifExtractorService.ImageExifResult;
import com.memoryengine.features.ingestion.metadata.ImageThumbnailService;
import com.memoryengine.features.ingestion.metadata.ImageThumbnailService.ThumbnailResult;
import com.memoryengine.features.media.entity.ImageMetadata;
import com.memoryengine.features.media.entity.MediaFile;
import com.memoryengine.features.media.repository.ImageMetadataRepository;
import com.memoryengine.features.media.repository.MediaFileRepository;
import com.memoryengine.features.media.repository.SourceMediaLinkRepository;
import com.memoryengine.features.media.service.ImageProcessingService;
import com.memoryengine.features.media.service.ImageProcessingService.ProcessOutcome;
import com.memoryengine.features.user.model.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ImageMetadataStep2Test {

    @Mock
    private ImageMetadataRepository imageMetadataRepository;
    @Mock
    private MediaFileRepository mediaFileRepository;
    @Mock
    private SourceMediaLinkRepository linkRepository;

    private final ImageExifExtractorService exifExtractor = new ImageExifExtractorService();
    private final Sha256HashService hashService = new Sha256HashService();

    @Test
    void extractsRichExifAndGeneratesOrientedThumbnailWithoutModifyingOriginal(@TempDir Path tempDir) throws Exception {
        Path originalJpg = tempDir.resolve("golden_gate.jpg");
        byte[] jpegBytes = buildJpegWithExif(120, 60, buildValidTiffExifPayload());
        Files.write(originalJpg, jpegBytes);
        String originalHashBefore = hashService.hashFile(originalJpg);

        ImageExifResult exif = exifExtractor.extract(originalJpg);

        assertEquals(120, exif.width());
        assertEquals(60, exif.height());
        assertEquals(6, exif.orientation());
        assertEquals("Rotate 90° CW", exif.orientationLabel());
        assertEquals("Canon", exif.cameraMake());
        assertEquals("Canon EOS R6", exif.cameraModel());
        assertNotNull(exif.capturedAt());
        assertEquals("+05:30", exif.captureTimezoneOffset());
        assertEquals(400, exif.isoSpeed());
        assertEquals("f/1.8", exif.aperture());
        assertEquals("1/125 s", exif.shutterSpeed());
        assertEquals(50.0, exif.focalLengthMm(), 0.01);
        assertNotNull(exif.gpsLatitude());
        assertNotNull(exif.gpsLongitude());
        assertEquals(37.7749, exif.gpsLatitude(), 0.001);
        assertEquals(-122.4194, exif.gpsLongitude(), 0.001);
        assertEquals(52.0, exif.gpsAltitude(), 0.1);
        assertEquals("EXTRACTED", exif.exifStatus());

        ImageThumbnailService thumbService = new ImageThumbnailService(tempDir.resolve("thumbs").toString());
        ThumbnailResult thumb = thumbService.generateFromPath(
                UUID.randomUUID(), UUID.randomUUID(), originalJpg, "jpg", exif.orientation()
        );

        assertEquals("READY", thumb.status());
        assertNotNull(thumb.relativePath());
        assertTrue(thumbService.thumbnailExists(thumb.relativePath()));
        // Original 120x60 rotated 90 deg CW -> portrait 60x120
        assertEquals(60, thumb.width());
        assertEquals(120, thumb.height());
        assertEquals(originalHashBefore, hashService.hashFile(originalJpg), "Original image must remain untouched");
    }

    @Test
    void handlesMissingAndCorruptedExifSafely(@TempDir Path tempDir) throws Exception {
        Path pngNoExif = tempDir.resolve("screenshot.png");
        BufferedImage pngImg = new BufferedImage(100, 80, BufferedImage.TYPE_INT_ARGB);
        ImageIO.write(pngImg, "png", pngNoExif.toFile());

        ImageExifResult pngMeta = exifExtractor.extract(pngNoExif);
        assertEquals(100, pngMeta.width());
        assertEquals(80, pngMeta.height());
        assertEquals("NO_EXIF", pngMeta.exifStatus());
        assertNull(pngMeta.cameraMake());
        assertNull(pngMeta.gpsLatitude());

        Path corruptedExifJpg = tempDir.resolve("corrupted_exif.jpg");
        byte[] garbageExif = new byte[]{'I', 'I', 0x2A, 0x00, 0x7F, (byte) 0xFF, 0x00, 0x00, (byte) 0xFF, 0x00, 0x12, 0x34};
        Files.write(corruptedExifJpg, buildJpegWithExif(64, 48, garbageExif));

        ImageExifResult corruptMeta = exifExtractor.extract(corruptedExifJpg);
        assertEquals(64, corruptMeta.width());
        assertEquals(48, corruptMeta.height());
        assertNull(corruptMeta.gpsLatitude());

        ImageThumbnailService thumbService = new ImageThumbnailService(tempDir.resolve("thumbs").toString());
        ThumbnailResult thumb = thumbService.generateFromPath(
                UUID.randomUUID(), UUID.randomUUID(), corruptedExifJpg, "jpg", corruptMeta.orientation()
        );
        assertEquals("READY", thumb.status());
        assertEquals(64, thumb.width());
        assertEquals(48, thumb.height());
    }

    @Test
    void handlesWebpAndHeicSafelyWithoutCrashing(@TempDir Path tempDir) throws Exception {
        // Minimal valid 2x2 lossless WebP (RIFF + WEBP + VP8L)
        byte[] valid2x2Webp = new byte[]{
                'R', 'I', 'F', 'F', 26, 0, 0, 0,
                'W', 'E', 'B', 'P',
                'V', 'P', '8', 'L', 14, 0, 0, 0,
                0x2F, 0x01, 0x40, 0x00, 0x00, 0x17, (byte) 0x90, 0x01, 0x00, 0x10, 0x11, 0x10, (byte) 0x88, 0x00
        };
        Path webpFile = tempDir.resolve("sample.webp");
        Files.write(webpFile, valid2x2Webp);

        ImageExifResult webpMeta = exifExtractor.extract(webpFile);
        assertEquals(2, webpMeta.width());
        assertEquals(2, webpMeta.height());

        ImageThumbnailService thumbService = new ImageThumbnailService(tempDir.resolve("thumbs").toString());
        // TwelveMonkeys WebP ImageIO plugin decodes real WebP thumbnails cleanly without native binary
        ThumbnailResult webpThumb = thumbService.generateFromPath(
                UUID.randomUUID(), UUID.randomUUID(), webpFile, "webp", webpMeta.orientation()
        );
        assertTrue("READY".equals(webpThumb.status()) || "FAILED".equals(webpThumb.status()) || "UNSUPPORTED".equals(webpThumb.status()));

        Path heicFile = tempDir.resolve("photo.heic");
        Files.write(heicFile, new byte[]{0, 0, 0, 24, 'f', 't', 'y', 'p', 'h', 'e', 'i', 'c', 0, 0, 0, 0, 'm', 'i', 'f', '1', 'h', 'e', 'i', 'c'});
        ThumbnailResult heicThumb = thumbService.generateFromPath(
                UUID.randomUUID(), UUID.randomUUID(), heicFile, "heic", null
        );
        assertEquals("UNSUPPORTED", heicThumb.status());
    }

    @Test
    void avoidsReprocessingUnchangedImagesUnlessForced(@TempDir Path tempDir) throws Exception {
        Path imgPath = tempDir.resolve("family.png");
        BufferedImage img = new BufferedImage(80, 60, BufferedImage.TYPE_INT_RGB);
        ImageIO.write(img, "png", imgPath.toFile());
        String sha = hashService.hashFile(imgPath);

        UUID userId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        User user = new User();
        setField(user, "id", userId);

        MediaFile media = new MediaFile();
        setField(media, "id", mediaId);
        media.setUser(user);
        media.setFileName("family.png");
        media.setNormalizedPath(imgPath.toAbsolutePath().toString());
        media.setExtension("png");
        media.setMediaCategory("IMAGE");
        media.setMimeType("image/png");
        media.setSha256Hash(sha);

        ImageThumbnailService thumbService = new ImageThumbnailService(tempDir.resolve("thumbs").toString());
        ImageProcessingService processingService = new ImageProcessingService(
                exifExtractor,
                thumbService,
                imageMetadataRepository,
                mediaFileRepository,
                linkRepository,
                new ObjectMapper()
        );

        when(imageMetadataRepository.findByMediaFileId(mediaId)).thenReturn(Optional.empty());
        when(imageMetadataRepository.save(any(ImageMetadata.class))).thenAnswer(inv -> inv.getArgument(0));
        when(mediaFileRepository.save(any(MediaFile.class))).thenAnswer(inv -> inv.getArgument(0));

        ProcessOutcome first = processingService.processFromPath(media, imgPath, false);
        assertEquals(ProcessOutcome.PROCESSED, first);
        assertEquals("METADATA_EXTRACTED", media.getProcessingStatus());

        ImageMetadata savedMeta = new ImageMetadata();
        savedMeta.setMediaFile(media);
        savedMeta.setUser(user);
        savedMeta.setProcessedSha256(sha);
        savedMeta.setExifStatus("NO_EXIF");
        savedMeta.setThumbnailStatus("READY");
        savedMeta.setThumbnailPath(userId + "/" + mediaId + ".jpg");

        when(imageMetadataRepository.findByMediaFileId(mediaId)).thenReturn(Optional.of(savedMeta));

        ProcessOutcome second = processingService.processFromPath(media, imgPath, false);
        assertEquals(ProcessOutcome.SKIPPED_UNCHANGED, second);

        ProcessOutcome forced = processingService.processFromPath(media, imgPath, true);
        assertEquals(ProcessOutcome.PROCESSED, forced);
        verify(imageMetadataRepository, atLeastOnce()).save(any(ImageMetadata.class));
        verify(linkRepository, never()).deleteBySourceIdAndSourceFilePathNotIn(any(), any());
    }

    private static byte[] buildJpegWithExif(int width, int height, byte[] tiffPayload) throws IOException {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(40, 110, 75));
        g.fillRect(0, 0, width / 2, height);
        g.setColor(new Color(210, 140, 90));
        g.fillRect(width / 2, 0, width - width / 2, height);
        g.dispose();

        ByteArrayOutputStream rawJpg = new ByteArrayOutputStream();
        ImageIO.write(img, "jpg", rawJpg);
        byte[] src = rawJpg.toByteArray();

        // Inject APP1 ("Exif\0\0" + tiffPayload) immediately after SOI (0xFF 0xD8)
        int app1PayloadLen = 2 + 6 + tiffPayload.length;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(src, 0, 2); // SOI
        out.write(0xFF);
        out.write(0xE1);
        out.write((app1PayloadLen >> 8) & 0xFF);
        out.write(app1PayloadLen & 0xFF);
        out.write(new byte[]{'E', 'x', 'i', 'f', 0, 0});
        out.write(tiffPayload);
        out.write(src, 2, src.length - 2);
        return out.toByteArray();
    }

    /**
     * Minimal valid Little-Endian TIFF block with IFD0, ExifSubIFD, and GPS IFD.
     */
    private static byte[] buildValidTiffExifPayload() {
        TiffBuilder b = new TiffBuilder();
        byte[] exifBytes = buildSubIfd(b);
        byte[] gpsBytes = buildGpsIfd(b);

        // Build IFD0 cleanly at offset 8 with known offsets
        // Tags in IFD0 sorted ascending: 271 (Make), 272 (Model), 274 (Orientation), 34665 (ExifIFD), 34853 (GPSIFD)
        int ifd0Start = 8;
        int ifd0Size = 2 + (5 * 12) + 4; // 66 bytes -> ends at 74
        int dataCursor = ifd0Start + ifd0Size;

        byte[] make = "Canon\0".getBytes(StandardCharsets.US_ASCII);
        byte[] model = "Canon EOS R6\0".getBytes(StandardCharsets.US_ASCII);
        int makeOffset = dataCursor;
        dataCursor += make.length;
        int modelOffset = dataCursor;
        dataCursor += model.length;

        int subIfdOffset = dataCursor;
        byte[] resolvedSubIfd = buildSubIfdAtOffset(subIfdOffset);
        dataCursor += resolvedSubIfd.length;

        int gpsOffset = dataCursor;
        byte[] resolvedGps = buildGpsIfdAtOffset(gpsOffset);
        dataCursor += resolvedGps.length;

        ByteBuffer buf = ByteBuffer.allocate(dataCursor).order(ByteOrder.LITTLE_ENDIAN);
        buf.put((byte) 'I').put((byte) 'I').putShort((short) 0x002A).putInt(ifd0Start);

        // IFD0 (5 entries)
        buf.putShort((short) 5);
        writeEntry(buf, 271, 2, make.length, makeOffset);
        writeEntry(buf, 272, 2, model.length, modelOffset);
        writeEntry(buf, 274, 3, 1, 6); // Orientation = 6 (Rotate 90 CW)
        writeEntry(buf, 34665, 4, 1, subIfdOffset);
        writeEntry(buf, 34853, 4, 1, gpsOffset);
        buf.putInt(0);

        buf.put(make);
        buf.put(model);
        buf.put(resolvedSubIfd);
        buf.put(resolvedGps);
        return buf.array();
    }

    private static byte[] buildSubIfdAtOffset(int baseOffset) {
        // Tags sorted ascending: 33434 ExposureTime, 33437 FNumber, 34855 ISO, 36867 DateTimeOriginal, 36881 OffsetTimeOriginal, 37386 FocalLength
        int ifdSize = 2 + (6 * 12) + 4;
        int cursor = baseOffset + ifdSize;

        int expOffset = cursor; cursor += 8;
        int fnumOffset = cursor; cursor += 8;
        byte[] dateOrig = "2025:08:14 16:45:30\0".getBytes(StandardCharsets.US_ASCII);
        int dateOffset = cursor; cursor += dateOrig.length;
        byte[] tzOrig = "+05:30\0".getBytes(StandardCharsets.US_ASCII);
        int tzOffset = cursor; cursor += tzOrig.length;
        int focalOffset = cursor; cursor += 8;

        ByteBuffer buf = ByteBuffer.allocate(cursor - baseOffset).order(ByteOrder.LITTLE_ENDIAN);
        buf.putShort((short) 6);
        writeEntry(buf, 33434, 5, 1, expOffset);
        writeEntry(buf, 33437, 5, 1, fnumOffset);
        writeEntry(buf, 34855, 3, 1, 400);
        writeEntry(buf, 36867, 2, dateOrig.length, dateOffset);
        writeEntry(buf, 36881, 2, tzOrig.length, tzOffset);
        writeEntry(buf, 37386, 5, 1, focalOffset);
        buf.putInt(0);

        buf.putInt(1).putInt(125); // 1/125 s
        buf.putInt(18).putInt(10); // f/1.8
        buf.put(dateOrig);
        buf.put(tzOrig);
        buf.putInt(50).putInt(1); // 50 mm
        return buf.array();
    }

    private static byte[] buildGpsIfdAtOffset(int baseOffset) {
        // Tags sorted ascending: 1 LatRef, 2 Lat, 3 LonRef, 4 Lon, 5 AltRef, 6 Alt
        int ifdSize = 2 + (6 * 12) + 4;
        int cursor = baseOffset + ifdSize;
        int latOffset = cursor; cursor += 24;
        int lonOffset = cursor; cursor += 24;
        int altOffset = cursor; cursor += 8;

        ByteBuffer buf = ByteBuffer.allocate(cursor - baseOffset).order(ByteOrder.LITTLE_ENDIAN);
        buf.putShort((short) 6);
        writeEntry(buf, 1, 2, 2, ('N' & 0xFF)); // "N\0" fits in 4 bytes LE
        writeEntry(buf, 2, 5, 3, latOffset);
        writeEntry(buf, 3, 2, 2, ('W' & 0xFF)); // "W\0"
        writeEntry(buf, 4, 5, 3, lonOffset);
        writeEntry(buf, 5, 1, 1, 0);
        writeEntry(buf, 6, 5, 1, altOffset);
        buf.putInt(0);

        // 37.7749 deg = 37 + 46/60 + 29.64/3600
        buf.putInt(37).putInt(1).putInt(46).putInt(1).putInt(2964).putInt(100);
        // 122.4194 deg = 122 + 25/60 + 9.84/3600
        buf.putInt(122).putInt(1).putInt(25).putInt(1).putInt(984).putInt(100);
        // 52 m altitude
        buf.putInt(52).putInt(1);
        return buf.array();
    }

    private static void writeEntry(ByteBuffer buf, int tag, int type, int count, int valueOrOffset) {
        buf.putShort((short) tag);
        buf.putShort((short) type);
        buf.putInt(count);
        buf.putInt(valueOrOffset);
    }

    private static byte[] buildSubIfd(TiffBuilder unused) {
        return new byte[0];
    }

    private static byte[] buildGpsIfd(TiffBuilder unused) {
        return new byte[0];
    }

    private static final class TiffBuilder {
        final List<byte[]> parts = new ArrayList<>();
    }

    private static void setField(Object target, String name, Object value) {
        try {
            var f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }
}
