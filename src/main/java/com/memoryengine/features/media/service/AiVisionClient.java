package com.memoryengine.features.media.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.List;

@Service
public class AiVisionClient {

    public record AiDetectionItem(
            String label,
            String category,
            double confidence,
            double bboxX1,
            double bboxY1,
            double bboxX2,
            double bboxY2,
            double normX1,
            double normY1,
            double normX2,
            double normY2
    ) {
    }

    public record AiObjectDetectionResponse(
            String modelName,
            int imageWidth,
            int imageHeight,
            double processingTimeMs,
            List<AiDetectionItem> detections
    ) {
    }

    public record AiImageDescriptionResponse(
            String modelName,
            String provider,
            String device,
            String shortCaption,
            String detailedDescription,
            boolean isAiGenerated,
            int imageWidth,
            int imageHeight,
            double processingTimeMs
    ) {
    }

    public record AiMediaDescriptionResponse(
            String mediaCategory,
            String modelName,
            String provider,
            String device,
            String shortCaption,
            String detailedDescription,
            boolean isAiGenerated,
            double processingTimeMs
    ) {
    }

    public record AiFaceItem(
            double bboxX1,
            double bboxY1,
            double bboxX2,
            double bboxY2,
            double normX1,
            double normY1,
            double normX2,
            double normY2,
            double confidence,
            double qualityScore,
            List<Double> embedding,
            String cropJpegBase64,
            Double frameTimeSeconds
    ) {
    }

    public record AiFaceDetectionResponse(
            String modelName,
            String device,
            int imageWidth,
            int imageHeight,
            double processingTimeMs,
            List<AiFaceItem> faces
    ) {
    }

    public record AiEmbeddingResponse(
            String modelName,
            String device,
            int dimensions,
            List<List<Double>> embeddings,
            double processingTimeMs
    ) {
    }

    public record AiRagMemoryContext(
            String mediaFileId,
            String fileName,
            String mediaCategory,
            String capturedAt,
            String placeHint,
            List<String> people,
            List<String> objects,
            String shortCaption,
            String detailedDescription,
            List<String> personalNotes,
            double similarityScore
    ) {
    }

    public record AiRagAnswerResponse(
            String answer,
            String modelName,
            String provider,
            int groundedCount,
            boolean usedExternalLlm,
            double processingTimeMs
    ) {
    }

    private final RestClient restClient;

    public AiVisionClient(
            @Value("${app.ai-service.base-url:http://localhost:8000}") String baseUrl
    ) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(5));
        requestFactory.setReadTimeout(Duration.ofSeconds(180));

        this.restClient = RestClient.builder()
                .baseUrl(baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    public AiObjectDetectionResponse detectObjects(String fileName, String mimeType, byte[] imageBytes) {
        return postMediaMultipart(
                "/api/v1/vision/detect-objects",
                fileName,
                mimeType,
                null,
                imageBytes,
                AiObjectDetectionResponse.class,
                "AI object detection"
        );
    }

    public AiImageDescriptionResponse describeImage(
            String fileName,
            String mimeType,
            byte[] imageBytes,
            String detailLevel
    ) {
        String level = (detailLevel == null || detailLevel.isBlank()) ? "both" : detailLevel.trim().toLowerCase();
        if (!level.equals("both") && !level.equals("short") && !level.equals("detailed")) {
            level = "both";
        }
        return postMediaMultipart(
                "/api/v1/vision/describe-image?detail_level=" + level,
                fileName,
                mimeType,
                null,
                imageBytes,
                AiImageDescriptionResponse.class,
                "AI image description"
        );
    }

    public AiMediaDescriptionResponse describeVideo(
            String fileName,
            String mimeType,
            String localFilePath,
            byte[] videoBytes
    ) {
        return postMediaMultipart(
                "/api/v1/vision/describe-video",
                fileName,
                mimeType,
                localFilePath,
                videoBytes,
                AiMediaDescriptionResponse.class,
                "AI video description"
        );
    }

    public AiMediaDescriptionResponse describeDocument(
            String fileName,
            String mimeType,
            byte[] docBytes
    ) {
        MultipartBodyBuilder builder = new MultipartBodyBuilder();
        builder.part("file", new NamedByteArrayResource(docBytes, fileName), parseMediaType(mimeType));
        if (mimeType != null && !mimeType.isBlank()) {
            builder.part("mime_type", mimeType);
        }
        return executeMultipartPost("/api/v1/ingestion/describe-document", builder, AiMediaDescriptionResponse.class, "AI document description");
    }

    public AiMediaDescriptionResponse describeAudio(
            String fileName,
            String mimeType,
            String localFilePath,
            byte[] audioBytes
    ) {
        return postMediaMultipart(
                "/api/v1/transcription/describe-audio",
                fileName,
                mimeType,
                localFilePath,
                audioBytes,
                AiMediaDescriptionResponse.class,
                "AI audio description"
        );
    }

    public AiFaceDetectionResponse detectFaces(String fileName, String mimeType, byte[] imageBytes) {
        return postMediaMultipart(
                "/api/v1/vision/detect-faces",
                fileName,
                mimeType,
                null,
                imageBytes,
                AiFaceDetectionResponse.class,
                "AI face detection"
        );
    }

    public AiFaceDetectionResponse detectVideoFaces(
            String fileName,
            String mimeType,
            String localFilePath,
            byte[] videoBytes
    ) {
        return postMediaMultipart(
                "/api/v1/vision/detect-video-faces",
                fileName,
                mimeType,
                localFilePath,
                videoBytes,
                AiFaceDetectionResponse.class,
                "AI video face detection"
        );
    }

    public byte[] transcodeVideoToMp4(
            String fileName,
            String mimeType,
            String localFilePath,
            byte[] videoBytes
    ) {
        return postMediaMultipart(
                "/api/v1/vision/transcode-video",
                fileName,
                mimeType,
                localFilePath,
                videoBytes,
                byte[].class,
                "AI video transcode"
        );
    }

    public byte[] extractVideoThumbnailJpeg(
            String fileName,
            String mimeType,
            String localFilePath,
            byte[] videoBytes
    ) {
        return postMediaMultipart(
                "/api/v1/vision/video-thumbnail",
                fileName,
                mimeType,
                localFilePath,
                videoBytes,
                byte[].class,
                "AI video thumbnail"
        );
    }

    public AiEmbeddingResponse embedTexts(List<String> texts) {
        return executeJsonPost(
                "/api/v1/embeddings/embed",
                java.util.Map.of("texts", texts),
                AiEmbeddingResponse.class,
                "AI multilingual embeddings"
        );
    }

    public AiRagAnswerResponse synthesizeRagAnswer(
            String query,
            String mode,
            List<AiRagMemoryContext> memories
    ) {
        return executeJsonPost(
                "/api/v1/rag/answer",
                java.util.Map.of(
                        "query", query,
                        "mode", mode != null ? mode : "qa",
                        "memories", memories
                ),
                AiRagAnswerResponse.class,
                "AI RAG memory synthesis"
        );
    }

    private <T> T executeJsonPost(
            String uri,
            Object payload,
            Class<T> responseType,
            String operationLabel
    ) {
        try {
            T response = restClient.post()
                    .uri(uri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(responseType);

            if (response == null) {
                throw new IllegalStateException("Empty response from AI service");
            }
            return response;
        } catch (RestClientException ex) {
            throw new IllegalStateException(operationLabel + " request failed: " + ex.getMessage(), ex);
        }
    }

    private <T> T postMediaMultipart(
            String uri,
            String fileName,
            String mimeType,
            String localFilePath,
            byte[] bytes,
            Class<T> responseType,
            String operationLabel
    ) {
        MultipartBodyBuilder builder = new MultipartBodyBuilder();
        if (localFilePath != null && !localFilePath.isBlank()) {
            builder.part("file_path", localFilePath);
            builder.part("file_name", fileName != null && !fileName.isBlank() ? fileName : "media.bin");
        } else if (bytes != null) {
            builder.part("file", new NamedByteArrayResource(bytes, fileName), parseMediaType(mimeType));
        } else {
            throw new IllegalArgumentException("Neither file bytes nor local path provided for " + operationLabel);
        }
        return executeMultipartPost(uri, builder, responseType, operationLabel);
    }

    private <T> T executeMultipartPost(
            String uri,
            MultipartBodyBuilder builder,
            Class<T> responseType,
            String operationLabel
    ) {
        try {
            T response = restClient.post()
                    .uri(uri)
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(builder.build())
                    .retrieve()
                    .body(responseType);

            if (response == null) {
                throw new IllegalStateException("Empty response from AI vision service");
            }
            return response;
        } catch (RestClientException ex) {
            throw new IllegalStateException(operationLabel + " request failed: " + ex.getMessage(), ex);
        }
    }

    private static MediaType parseMediaType(String raw) {
        if (raw == null || raw.isBlank()) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
        try {
            return MediaType.parseMediaType(raw);
        } catch (Exception ex) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
    }

    private static final class NamedByteArrayResource extends ByteArrayResource {
        private final String filename;

        private NamedByteArrayResource(byte[] byteArray, String filename) {
            super(byteArray);
            this.filename = (filename != null && !filename.isBlank()) ? filename : "image.jpg";
        }

        @Override
        public String getFilename() {
            return filename;
        }
    }
}
