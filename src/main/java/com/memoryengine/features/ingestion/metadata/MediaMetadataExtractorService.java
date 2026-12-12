package com.memoryengine.features.ingestion.metadata;

import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.Metadata;
import com.drew.metadata.file.FileTypeDirectory;
import com.drew.metadata.mov.QuickTimeDirectory;
import com.drew.metadata.mov.metadata.QuickTimeMetadataDirectory;
import com.drew.metadata.mp4.Mp4Directory;
import com.drew.metadata.mp4.media.Mp4SoundDirectory;
import com.drew.metadata.mp4.media.Mp4VideoDirectory;
import com.drew.metadata.wav.WavDirectory;
import com.memoryengine.features.ingestion.metadata.ImageExifExtractorService.ImageExifResult;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.time.Instant;

@Service
public class MediaMetadataExtractorService {

    private static final Logger log = LoggerFactory.getLogger(MediaMetadataExtractorService.class);

    private final ImageExifExtractorService imageExifExtractor;

    public MediaMetadataExtractorService() {
        this(new ImageExifExtractorService());
    }

    @Autowired
    public MediaMetadataExtractorService(ImageExifExtractorService imageExifExtractor) {
        this.imageExifExtractor = imageExifExtractor;
    }

    public record ExtractedMetadata(
            Integer width,
            Integer height,
            Instant exifCapturedAt,
            Double gpsLatitude,
            Double gpsLongitude,
            String cameraMake,
            String cameraModel,
            Double durationSeconds,
            Double frameRate,
            Integer sampleRate,
            Integer pageCount
    ) {
        public static ExtractedMetadata empty() {
            return new ExtractedMetadata(null, null, null, null, null, null, null, null, null, null, null);
        }
    }

    public ExtractedMetadata extract(Path file, String category, String extension) {
        try {
            return switch (category) {
                case "IMAGE" -> toExtractedMetadata(imageExifExtractor.extract(file));
                case "VIDEO", "AUDIO" -> extractVideoOrAudioFromPath(file);
                case "DOCUMENT" -> extractDocumentFromPath(file, extension);
                default -> ExtractedMetadata.empty();
            };
        } catch (Exception ex) {
            log.debug("Metadata extraction skipped for {}: {}", file, ex.getMessage());
            return ExtractedMetadata.empty();
        }
    }

    public ExtractedMetadata extractFromBytes(byte[] bytes, String category, String extension) {
        try {
            return switch (category) {
                case "IMAGE" -> toExtractedMetadata(imageExifExtractor.extractFromBytes(bytes));
                case "VIDEO", "AUDIO" -> extractVideoOrAudioFromStream(bytes);
                case "DOCUMENT" -> extractDocumentFromBytes(bytes, extension);
                default -> ExtractedMetadata.empty();
            };
        } catch (Exception ex) {
            log.debug("Stream metadata extraction partial: {}", ex.getMessage());
            return ExtractedMetadata.empty();
        }
    }

    private static ExtractedMetadata toExtractedMetadata(ImageExifResult exif) {
        return new ExtractedMetadata(
                exif.width(),
                exif.height(),
                exif.capturedAt(),
                exif.gpsLatitude(),
                exif.gpsLongitude(),
                exif.cameraMake(),
                exif.cameraModel(),
                null,
                null,
                null,
                null
        );
    }

    private ExtractedMetadata extractVideoOrAudioFromPath(Path file) {
        return parseMediaMetadata(readDrewMetadata(file));
    }

    private ExtractedMetadata extractVideoOrAudioFromStream(byte[] bytes) {
        return parseMediaMetadata(readDrewMetadata(bytes));
    }

    private ExtractedMetadata extractDocumentFromPath(Path file, String extension) {
        if ("pdf".equals(extension)) {
            try (PDDocument doc = Loader.loadPDF(file.toFile())) {
                return new ExtractedMetadata(null, null, null, null, null, null, null, null, null, null, doc.getNumberOfPages());
            } catch (Exception ex) {
                log.debug("Unable to read PDF page count for {}: {}", file, ex.getMessage());
            }
        }
        return ExtractedMetadata.empty();
    }

    private ExtractedMetadata extractDocumentFromBytes(byte[] bytes, String extension) {
        if ("pdf".equals(extension)) {
            try (PDDocument doc = Loader.loadPDF(bytes)) {
                return new ExtractedMetadata(null, null, null, null, null, null, null, null, null, null, doc.getNumberOfPages());
            } catch (Exception ex) {
                log.debug("Unable to read PDF page count from bytes: {}", ex.getMessage());
            }
        }
        return ExtractedMetadata.empty();
    }

    private Metadata readDrewMetadata(Path file) {
        try {
            return ImageMetadataReader.readMetadata(file.toFile());
        } catch (Exception ex) {
            return null;
        }
    }

    private Metadata readDrewMetadata(byte[] bytes) {
        try {
            return ImageMetadataReader.readMetadata(new ByteArrayInputStream(bytes));
        } catch (Exception ex) {
            return null;
        }
    }

    private ExtractedMetadata parseMediaMetadata(Metadata metadata) {
        if (metadata == null) return ExtractedMetadata.empty();

        Integer width = null;
        Integer height = null;
        Double duration = null;
        Double frameRate = null;
        Integer sampleRate = null;

        Mp4Directory mp4Dir = metadata.getFirstDirectoryOfType(Mp4Directory.class);
        if (mp4Dir != null) {
            Long durUnits = mp4Dir.getLongObject(Mp4Directory.TAG_DURATION);
            Long timeScale = mp4Dir.getLongObject(Mp4Directory.TAG_TIME_SCALE);
            if (durUnits != null && timeScale != null && timeScale > 0) {
                duration = durUnits.doubleValue() / timeScale.doubleValue();
            }
        }

        Mp4VideoDirectory mp4Video = metadata.getFirstDirectoryOfType(Mp4VideoDirectory.class);
        if (mp4Video != null) {
            width = mp4Video.getInteger(Mp4VideoDirectory.TAG_WIDTH);
            height = mp4Video.getInteger(Mp4VideoDirectory.TAG_HEIGHT);
            frameRate = mp4Video.getDoubleObject(Mp4VideoDirectory.TAG_FRAME_RATE);
        }

        Mp4SoundDirectory mp4Sound = metadata.getFirstDirectoryOfType(Mp4SoundDirectory.class);
        if (mp4Sound != null) {
            sampleRate = mp4Sound.getInteger(Mp4SoundDirectory.TAG_AUDIO_SAMPLE_RATE);
        }

        QuickTimeDirectory qtDir = metadata.getFirstDirectoryOfType(QuickTimeDirectory.class);
        if (qtDir != null && duration == null) {
            Long durUnits = qtDir.getLongObject(QuickTimeDirectory.TAG_DURATION);
            Long timeScale = qtDir.getLongObject(QuickTimeDirectory.TAG_TIME_SCALE);
            if (durUnits != null && timeScale != null && timeScale > 0) {
                duration = durUnits.doubleValue() / timeScale.doubleValue();
            }
        }

        QuickTimeMetadataDirectory qtMeta = metadata.getFirstDirectoryOfType(QuickTimeMetadataDirectory.class);
        if (qtMeta != null && width == null) {
            FileTypeDirectory ft = metadata.getFirstDirectoryOfType(FileTypeDirectory.class);
            if (ft != null) {
                log.trace("QuickTime media inspected: {}", ft.getName());
            }
        }

        WavDirectory wavDir = metadata.getFirstDirectoryOfType(WavDirectory.class);
        if (wavDir != null) {
            sampleRate = wavDir.getInteger(WavDirectory.TAG_SAMPLES_PER_SEC);
        }

        return new ExtractedMetadata(width, height, null, null, null, null, null, duration, frameRate, sampleRate, null);
    }
}
