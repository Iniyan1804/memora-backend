package com.memoryengine.features.ingestion.metadata;

import com.drew.imaging.ImageMetadataReader;
import com.drew.lang.GeoLocation;
import com.drew.lang.Rational;
import com.drew.metadata.Directory;
import com.drew.metadata.Metadata;
import com.drew.metadata.Tag;
import com.drew.metadata.exif.ExifDirectoryBase;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.ExifSubIFDDirectory;
import com.drew.metadata.exif.GpsDirectory;
import com.drew.metadata.heif.HeifDirectory;
import com.drew.metadata.jpeg.JpegDirectory;
import com.drew.metadata.png.PngDirectory;
import com.drew.metadata.webp.WebpDirectory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TimeZone;

@Service
public class ImageExifExtractorService {

    private static final Logger log = LoggerFactory.getLogger(ImageExifExtractorService.class);
    private static final Instant MIN_VALID_INSTANT = Instant.parse("1970-01-01T00:00:00Z");
    private static final Instant MAX_VALID_INSTANT = Instant.parse("2100-01-01T00:00:00Z");
    private static final int MAX_EXIF_TAGS = 120;

    public record ImageExifResult(
            Integer width,
            Integer height,
            Integer orientation,
            String orientationLabel,
            Instant capturedAt,
            String captureTimezoneOffset,
            String cameraMake,
            String cameraModel,
            String lensMake,
            String lensModel,
            Integer isoSpeed,
            String aperture,
            String shutterSpeed,
            Double focalLengthMm,
            Boolean flashFired,
            String flashDescription,
            String whiteBalance,
            String colorSpace,
            Double gpsLatitude,
            Double gpsLongitude,
            Double gpsAltitude,
            String exifStatus,
            Map<String, String> exifRawTags,
            String processingError
    ) {
    }

    public ImageExifResult extract(Path file) {
        Metadata metadata = null;
        String readError = null;
        try {
            metadata = ImageMetadataReader.readMetadata(file.toFile());
        } catch (Exception ex) {
            readError = safeMessage(ex);
            log.debug("Metadata reader fallback for {}: {}", file.getFileName(), readError);
        }

        ImageExifResult parsed = parseMetadata(metadata, readError);
        if (parsed.width() == null || parsed.height() == null) {
            int[] dims = readDimensionsFromPath(file);
            if (dims != null) {
                return withDimensions(parsed, dims[0], dims[1]);
            }
        }
        return parsed;
    }

    public ImageExifResult extractFromBytes(byte[] bytes) {
        Metadata metadata = null;
        String readError = null;
        try {
            metadata = ImageMetadataReader.readMetadata(new ByteArrayInputStream(bytes));
        } catch (Exception ex) {
            readError = safeMessage(ex);
            log.debug("Stream metadata reader fallback: {}", readError);
        }

        ImageExifResult parsed = parseMetadata(metadata, readError);
        if (parsed.width() == null || parsed.height() == null) {
            int[] dims = readDimensionsFromBytes(bytes);
            if (dims != null) {
                return withDimensions(parsed, dims[0], dims[1]);
            }
        }
        return parsed;
    }

    public static String orientationLabel(Integer orientation) {
        if (orientation == null) {
            return null;
        }
        return switch (orientation) {
            case 1 -> "Normal (Horizontal)";
            case 2 -> "Mirror Horizontal";
            case 3 -> "Rotate 180°";
            case 4 -> "Mirror Vertical";
            case 5 -> "Mirror Horizontal & Rotate 270° CW";
            case 6 -> "Rotate 90° CW";
            case 7 -> "Mirror Horizontal & Rotate 90° CW";
            case 8 -> "Rotate 270° CW";
            default -> "Unknown (" + orientation + ")";
        };
    }

    private ImageExifResult parseMetadata(Metadata metadata, String readerError) {
        if (metadata == null) {
            String status = readerError != null ? "CORRUPTED" : "NO_EXIF";
            return new ImageExifResult(
                    null, null, null, null, null, null,
                    null, null, null, null, null, null, null, null,
                    null, null, null, null, null, null, null,
                    status, Map.of(), readerError
            );
        }

        Integer width = null;
        Integer height = null;
        Integer orientation = null;
        Instant capturedAt = null;
        String tzOffset = null;
        String cameraMake = null;
        String cameraModel = null;
        String lensMake = null;
        String lensModel = null;
        Integer isoSpeed = null;
        String aperture = null;
        String shutterSpeed = null;
        Double focalLengthMm = null;
        Boolean flashFired = null;
        String flashDescription = null;
        String whiteBalance = null;
        String colorSpace = null;
        Double gpsLat = null;
        Double gpsLon = null;
        Double gpsAlt = null;

        StringBuilder errorNotes = new StringBuilder();
        if (readerError != null) {
            errorNotes.append(readerError);
        }

        boolean hadExifDirectory = false;
        boolean hadDirectoryErrors = false;

        for (Directory dir : metadata.getDirectories()) {
            if (dir.hasErrors()) {
                hadDirectoryErrors = true;
                for (String err : dir.getErrors()) {
                    if (errorNotes.length() > 0) errorNotes.append("; ");
                    errorNotes.append(dir.getName()).append(": ").append(err);
                    if (errorNotes.length() > 400) break;
                }
            }
        }

        JpegDirectory jpegDir = metadata.getFirstDirectoryOfType(JpegDirectory.class);
        if (jpegDir != null) {
            width = positiveInt(safeInteger(jpegDir, JpegDirectory.TAG_IMAGE_WIDTH));
            height = positiveInt(safeInteger(jpegDir, JpegDirectory.TAG_IMAGE_HEIGHT));
        }

        PngDirectory pngDir = metadata.getFirstDirectoryOfType(PngDirectory.class);
        if (pngDir != null) {
            if (width == null) width = positiveInt(safeInteger(pngDir, PngDirectory.TAG_IMAGE_WIDTH));
            if (height == null) height = positiveInt(safeInteger(pngDir, PngDirectory.TAG_IMAGE_HEIGHT));
        }

        WebpDirectory webpDir = metadata.getFirstDirectoryOfType(WebpDirectory.class);
        if (webpDir != null) {
            if (width == null) width = positiveInt(safeInteger(webpDir, WebpDirectory.TAG_IMAGE_WIDTH));
            if (height == null) height = positiveInt(safeInteger(webpDir, WebpDirectory.TAG_IMAGE_HEIGHT));
        }

        HeifDirectory heifDir = metadata.getFirstDirectoryOfType(HeifDirectory.class);
        if (heifDir != null) {
            if (width == null) width = positiveInt(safeInteger(heifDir, HeifDirectory.TAG_IMAGE_WIDTH));
            if (height == null) height = positiveInt(safeInteger(heifDir, HeifDirectory.TAG_IMAGE_HEIGHT));
            Integer heifRot = safeInteger(heifDir, HeifDirectory.TAG_IMAGE_ROTATION);
            if (heifRot != null) {
                orientation = switch (heifRot) {
                    case 0 -> 1;
                    case 1 -> 8;
                    case 2 -> 3;
                    case 3 -> 6;
                    default -> null;
                };
            }
        }

        ExifIFD0Directory ifd0 = metadata.getFirstDirectoryOfType(ExifIFD0Directory.class);
        if (ifd0 != null) {
            hadExifDirectory = true;
            if (width == null) width = positiveInt(safeInteger(ifd0, ExifDirectoryBase.TAG_IMAGE_WIDTH));
            if (height == null) height = positiveInt(safeInteger(ifd0, ExifDirectoryBase.TAG_IMAGE_HEIGHT));

            Integer rawOrientation = safeInteger(ifd0, ExifDirectoryBase.TAG_ORIENTATION);
            if (rawOrientation != null && rawOrientation >= 1 && rawOrientation <= 8) {
                orientation = rawOrientation;
            }

            cameraMake = sanitizeString(safeString(ifd0, ExifDirectoryBase.TAG_MAKE), 120);
            cameraModel = sanitizeString(safeString(ifd0, ExifDirectoryBase.TAG_MODEL), 120);
        }

        ExifSubIFDDirectory subIfd = metadata.getFirstDirectoryOfType(ExifSubIFDDirectory.class);
        if (subIfd != null) {
            hadExifDirectory = true;
            if (width == null) width = positiveInt(safeInteger(subIfd, ExifDirectoryBase.TAG_EXIF_IMAGE_WIDTH));
            if (height == null) height = positiveInt(safeInteger(subIfd, ExifDirectoryBase.TAG_EXIF_IMAGE_HEIGHT));

            String rawTz = sanitizeString(
                    firstNonNull(
                            safeString(subIfd, ExifDirectoryBase.TAG_TIME_ZONE_ORIGINAL),
                            safeString(subIfd, ExifDirectoryBase.TAG_TIME_ZONE),
                            safeString(subIfd, ExifDirectoryBase.TAG_TIME_ZONE_DIGITIZED)
                    ),
                    16
            );
            TimeZone tz = resolveTimeZone(rawTz);
            if (rawTz != null && tz != null) {
                tzOffset = rawTz;
            }
            TimeZone effectiveTz = tz != null ? tz : TimeZone.getDefault();

            capturedAt = extractCaptureInstant(subIfd, ifd0, effectiveTz);

            lensMake = sanitizeString(safeString(subIfd, ExifDirectoryBase.TAG_LENS_MAKE), 120);
            lensModel = sanitizeString(
                    firstNonNull(
                            safeString(subIfd, ExifDirectoryBase.TAG_LENS_MODEL),
                            safeString(subIfd, ExifDirectoryBase.TAG_LENS)
                    ),
                    120
            );

            isoSpeed = positiveInt(firstNonNullInt(
                    safeInteger(subIfd, ExifDirectoryBase.TAG_ISO_EQUIVALENT),
                    safeInteger(subIfd, ExifDirectoryBase.TAG_ISO_SPEED)
            ));

            Double fNumber = finitePositiveDouble(safeDouble(subIfd, ExifDirectoryBase.TAG_FNUMBER));
            if (fNumber != null) {
                aperture = String.format("f/%.1f", fNumber).replace(".0", "");
            }

            shutterSpeed = formatShutterSpeed(subIfd);
            focalLengthMm = finitePositiveDouble(safeDouble(subIfd, ExifDirectoryBase.TAG_FOCAL_LENGTH));

            Integer flashVal = safeInteger(subIfd, ExifDirectoryBase.TAG_FLASH);
            if (flashVal != null) {
                flashFired = (flashVal & 0x1) == 1;
                flashDescription = sanitizeString(safeDescription(subIfd, ExifDirectoryBase.TAG_FLASH), 120);
            }

            whiteBalance = sanitizeString(
                    firstNonNull(
                            safeDescription(subIfd, ExifDirectoryBase.TAG_WHITE_BALANCE_MODE),
                            safeDescription(subIfd, ExifDirectoryBase.TAG_WHITE_BALANCE)
                    ),
                    64
            );

            colorSpace = sanitizeString(safeDescription(subIfd, ExifDirectoryBase.TAG_COLOR_SPACE), 64);
        } else if (ifd0 != null) {
            capturedAt = extractCaptureInstant(null, ifd0, TimeZone.getDefault());
        }

        GpsDirectory gpsDir = metadata.getFirstDirectoryOfType(GpsDirectory.class);
        if (gpsDir != null) {
            hadExifDirectory = true;
            try {
                GeoLocation geo = gpsDir.getGeoLocation();
                if (geo != null && !geo.isZero()
                        && isValidLatitude(geo.getLatitude())
                        && isValidLongitude(geo.getLongitude())) {
                    gpsLat = geo.getLatitude();
                    gpsLon = geo.getLongitude();
                }
            } catch (Exception ex) {
                hadDirectoryErrors = true;
                if (errorNotes.length() > 0) errorNotes.append("; ");
                errorNotes.append("GPS parse error: ").append(safeMessage(ex));
            }

            Double alt = safeDouble(gpsDir, GpsDirectory.TAG_ALTITUDE);
            if (alt != null && Double.isFinite(alt) && alt > -1000 && alt < 50000) {
                Integer altRef = safeInteger(gpsDir, GpsDirectory.TAG_ALTITUDE_REF);
                gpsAlt = (altRef != null && altRef == 1) ? -Math.abs(alt) : alt;
            }
        }

        Map<String, String> rawTags = collectSafeTags(metadata);

        String exifStatus;
        if (hadDirectoryErrors && !hadExifDirectory && rawTags.isEmpty()) {
            exifStatus = "CORRUPTED";
        } else if (hadDirectoryErrors) {
            exifStatus = "PARTIAL";
        } else if (hadExifDirectory || capturedAt != null || cameraMake != null || cameraModel != null || gpsLat != null || orientation != null) {
            exifStatus = "EXTRACTED";
        } else {
            exifStatus = "NO_EXIF";
        }

        String finalError = errorNotes.isEmpty() ? null : sanitizeString(errorNotes.toString(), 1000);

        return new ImageExifResult(
                width,
                height,
                orientation,
                orientationLabel(orientation),
                capturedAt,
                tzOffset,
                cameraMake,
                cameraModel,
                lensMake,
                lensModel,
                isoSpeed,
                aperture,
                shutterSpeed,
                focalLengthMm,
                flashFired,
                flashDescription,
                whiteBalance,
                colorSpace,
                gpsLat,
                gpsLon,
                gpsAlt,
                exifStatus,
                rawTags,
                finalError
        );
    }

    private static Instant extractCaptureInstant(ExifSubIFDDirectory subIfd, ExifIFD0Directory ifd0, TimeZone tz) {
        Date candidate = null;
        if (subIfd != null) {
            try {
                candidate = subIfd.getDateOriginal(tz);
            } catch (Exception ignored) {
                candidate = null;
            }
            if (candidate == null) {
                try {
                    candidate = subIfd.getDateDigitized(tz);
                } catch (Exception ignored) {
                    candidate = null;
                }
            }
        }
        if (candidate == null && ifd0 != null) {
            try {
                candidate = ifd0.getDate(ExifDirectoryBase.TAG_DATETIME, tz);
            } catch (Exception ignored) {
                candidate = null;
            }
        }
        if (candidate == null) {
            return null;
        }
        Instant instant = candidate.toInstant();
        if (instant.isBefore(MIN_VALID_INSTANT) || instant.isAfter(MAX_VALID_INSTANT)) {
            return null;
        }
        return instant;
    }

    private static Map<String, String> collectSafeTags(Metadata metadata) {
        Map<String, String> map = new LinkedHashMap<>();
        for (Directory dir : metadata.getDirectories()) {
            String dirName = dir.getName();
            if ("Huffman".equalsIgnoreCase(dirName)) {
                continue;
            }
            for (Tag tag : dir.getTags()) {
                if (map.size() >= MAX_EXIF_TAGS) {
                    return map;
                }
                if ("MakerNote".equalsIgnoreCase(tag.getTagName()) || "PrintIM".equalsIgnoreCase(tag.getTagName())) {
                    continue;
                }
                String desc;
                try {
                    desc = tag.getDescription();
                } catch (Exception ex) {
                    continue;
                }
                String cleaned = sanitizeString(desc, 220);
                if (cleaned == null) {
                    continue;
                }
                String key = sanitizeString(dirName + " · " + tag.getTagName(), 120);
                if (key != null) {
                    map.putIfAbsent(key, cleaned);
                }
            }
        }
        return map;
    }

    private static String formatShutterSpeed(ExifSubIFDDirectory subIfd) {
        try {
            Rational r = subIfd.getRational(ExifDirectoryBase.TAG_EXPOSURE_TIME);
            if (r == null || r.getDenominator() == 0) {
                return null;
            }
            double val = r.doubleValue();
            if (!Double.isFinite(val) || val <= 0) {
                return null;
            }
            if (val < 1.0) {
                long denom = Math.round(1.0 / val);
                return denom > 0 ? "1/" + denom + " s" : String.format("%.4f s", val);
            }
            return val == Math.rint(val) ? ((long) val) + " s" : String.format("%.2f s", val);
        } catch (Exception ex) {
            return null;
        }
    }

    private static int[] readDimensionsFromPath(Path path) {
        try (InputStream raw = Files.newInputStream(path);
             ImageInputStream iis = ImageIO.createImageInputStream(raw)) {
            if (iis != null) {
                Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
                if (readers.hasNext()) {
                    ImageReader reader = readers.next();
                    try {
                        reader.setInput(iis, true, true);
                        int w = reader.getWidth(0);
                        int h = reader.getHeight(0);
                        if (w > 0 && h > 0) {
                            return new int[]{w, h};
                        }
                    } finally {
                        reader.dispose();
                    }
                }
            }
        } catch (Exception ignored) {
            // Try full image fallback below
        }
        try (InputStream raw = Files.newInputStream(path)) {
            BufferedImage img = ImageIO.read(raw);
            if (img != null && img.getWidth() > 0 && img.getHeight() > 0) {
                return new int[]{img.getWidth(), img.getHeight()};
            }
        } catch (IOException ignored) {
            // Unavailable
        }
        return null;
    }

    private static int[] readDimensionsFromBytes(byte[] bytes) {
        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (iis != null) {
                Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
                if (readers.hasNext()) {
                    ImageReader reader = readers.next();
                    try {
                        reader.setInput(iis, true, true);
                        int w = reader.getWidth(0);
                        int h = reader.getHeight(0);
                        if (w > 0 && h > 0) {
                            return new int[]{w, h};
                        }
                    } finally {
                        reader.dispose();
                    }
                }
            }
        } catch (Exception ignored) {
            // Fallback below
        }
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
            if (img != null && img.getWidth() > 0 && img.getHeight() > 0) {
                return new int[]{img.getWidth(), img.getHeight()};
            }
        } catch (Exception ignored) {
            // Unavailable
        }
        return null;
    }

    private static ImageExifResult withDimensions(ImageExifResult base, int width, int height) {
        return new ImageExifResult(
                base.width() != null ? base.width() : width,
                base.height() != null ? base.height() : height,
                base.orientation(),
                base.orientationLabel(),
                base.capturedAt(),
                base.captureTimezoneOffset(),
                base.cameraMake(),
                base.cameraModel(),
                base.lensMake(),
                base.lensModel(),
                base.isoSpeed(),
                base.aperture(),
                base.shutterSpeed(),
                base.focalLengthMm(),
                base.flashFired(),
                base.flashDescription(),
                base.whiteBalance(),
                base.colorSpace(),
                base.gpsLatitude(),
                base.gpsLongitude(),
                base.gpsAltitude(),
                base.exifStatus(),
                base.exifRawTags(),
                base.processingError()
        );
    }

    private static Integer safeInteger(Directory dir, int tagType) {
        try {
            return dir.containsTag(tagType) ? dir.getInteger(tagType) : null;
        } catch (Exception ex) {
            return null;
        }
    }

    private static Double safeDouble(Directory dir, int tagType) {
        try {
            return dir.containsTag(tagType) ? dir.getDoubleObject(tagType) : null;
        } catch (Exception ex) {
            return null;
        }
    }

    private static String safeString(Directory dir, int tagType) {
        try {
            return dir.containsTag(tagType) ? dir.getString(tagType) : null;
        } catch (Exception ex) {
            return null;
        }
    }

    private static String safeDescription(Directory dir, int tagType) {
        try {
            return dir.containsTag(tagType) ? dir.getDescription(tagType) : null;
        } catch (Exception ex) {
            return null;
        }
    }

    private static TimeZone resolveTimeZone(String offsetStr) {
        if (offsetStr == null) return null;
        try {
            ZoneOffset offset = ZoneOffset.of(offsetStr.trim());
            return TimeZone.getTimeZone(offset);
        } catch (Exception ex) {
            return null;
        }
    }

    private static Integer positiveInt(Integer v) {
        return v != null && v > 0 ? v : null;
    }

    private static Double finitePositiveDouble(Double v) {
        return v != null && Double.isFinite(v) && v > 0 ? v : null;
    }

    private static boolean isValidLatitude(double lat) {
        return Double.isFinite(lat) && lat >= -90.0 && lat <= 90.0;
    }

    private static boolean isValidLongitude(double lon) {
        return Double.isFinite(lon) && lon >= -180.0 && lon <= 180.0;
    }

    private static String firstNonNull(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }

    private static Integer firstNonNullInt(Integer... values) {
        for (Integer v : values) {
            if (v != null) return v;
        }
        return null;
    }

    private static String sanitizeString(String raw, int maxLen) {
        if (raw == null) return null;
        String cleaned = raw.replace("\u0000", "").replaceAll("\\p{Cntrl}", " ").trim();
        if (cleaned.isEmpty()) return null;
        return cleaned.length() > maxLen ? cleaned.substring(0, maxLen) : cleaned;
    }

    private static String safeMessage(Throwable t) {
        String msg = t.getMessage();
        return msg != null && !msg.isBlank() ? sanitizeString(msg, 300) : t.getClass().getSimpleName();
    }
}
