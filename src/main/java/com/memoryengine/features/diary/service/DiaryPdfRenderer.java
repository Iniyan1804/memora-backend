package com.memoryengine.features.diary.service;

import com.memoryengine.features.diary.dto.DiaryDtos.MemoryDiaryDto;
import com.memoryengine.features.diary.dto.DiaryDtos.MemoryDiaryEntryDto;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Component
public class DiaryPdfRenderer {

    private static final Logger log = LoggerFactory.getLogger(DiaryPdfRenderer.class);

    private static final float PAGE_WIDTH = PDRectangle.A4.getWidth();
    private static final float PAGE_HEIGHT = PDRectangle.A4.getHeight();
    private static final float MARGIN = 44f;
    private static final float CONTENT_WIDTH = PAGE_WIDTH - (MARGIN * 2f);
    private static final float FOOTER_Y = 30f;
    private static final float MIN_CONTENT_Y = 62f;

    private static final DateTimeFormatter COVER_DATE_FMT =
            DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH).withZone(ZoneOffset.UTC);

    public byte[] render(MemoryDiaryDto diary, Map<UUID, byte[]> thumbnailBytesByMediaId) throws IOException {
        Palette palette = Palette.forTheme(diary.themeStyle());
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Fonts fonts = Fonts.forTheme(diary.themeStyle());
            int pageNumber = 1;

            PageWriter writer = new PageWriter(doc, fonts, palette, diary.title(), pageNumber);
            try {
                writer.drawCoverHeader(diary);

                byte[] coverBytes = diary.coverMediaFileId() != null
                        ? thumbnailBytesByMediaId.get(diary.coverMediaFileId())
                        : null;
                if (coverBytes != null && coverBytes.length > 0) {
                    writer.drawCoverHeroImage(doc, coverBytes, diary.coverMediaFileId().toString());
                }

                if (diary.narrativeIntro() != null && !diary.narrativeIntro().isBlank()) {
                    writer.drawPrologue(diary.narrativeIntro());
                }

                List<MemoryDiaryEntryDto> entries = diary.entries() != null ? diary.entries() : List.of();
                if (!entries.isEmpty()) {
                    if (writer.remainingHeight() < 260f) {
                        writer.finishPage();
                        pageNumber++;
                        writer = new PageWriter(doc, fonts, palette, diary.title(), pageNumber);
                    } else {
                        writer.drawSectionDivider("CURATED MEMORIES");
                    }

                    for (int i = 0; i < entries.size(); i++) {
                        MemoryDiaryEntryDto entry = entries.get(i);
                        float estimatedHeight = estimateEntryCardHeight(fonts, entry);
                        if (writer.remainingHeight() < estimatedHeight) {
                            writer.finishPage();
                            pageNumber++;
                            writer = new PageWriter(doc, fonts, palette, diary.title(), pageNumber);
                        }
                        byte[] thumbBytes = entry.mediaFileId() != null
                                ? thumbnailBytesByMediaId.get(entry.mediaFileId())
                                : null;
                        writer.drawEntryCard(doc, i + 1, entry, thumbBytes);
                    }
                } else {
                    writer.drawSectionDivider("EMPTY JOURNAL");
                    writer.drawMutedParagraph("No entries added yet. Add memories in Memora and re-export.");
                }

                writer.finishPage();
            } finally {
                writer.closeQuietly();
            }

            doc.save(out);
            return out.toByteArray();
        }
    }

    private float estimateEntryCardHeight(Fonts fonts, MemoryDiaryEntryDto entry) {
        float thumbHeight = 122f;
        float textWidth = CONTENT_WIDTH - 178f;
        int lineCount = 3; // title + meta line + padding
        if (entry.captionText() != null && !entry.captionText().isBlank()) {
            lineCount += Math.min(8, wrapText(fonts.body(), 9.5f, entry.captionText(), textWidth).size());
        }
        if (entry.storyNote() != null && !entry.storyNote().isBlank()) {
            lineCount += 1 + Math.min(6, wrapText(fonts.italic(), 9f, entry.storyNote(), textWidth - 12f).size());
        }
        float textHeight = 26f + (lineCount * 13f);
        return Math.max(thumbHeight + 24f, textHeight + 24f);
    }

    private static List<String> wrapText(PDFont font, float fontSize, String rawText, float maxWidth) {
        String clean = sanitizeForFont(font, rawText);
        if (clean.isBlank()) {
            return List.of();
        }
        List<String> lines = new ArrayList<>();
        String[] paragraphs = clean.split("\\n");
        for (String paragraph : paragraphs) {
            String trimmedParagraph = paragraph.trim();
            if (trimmedParagraph.isEmpty()) {
                if (!lines.isEmpty()) {
                    lines.add("");
                }
                continue;
            }
            String[] words = trimmedParagraph.split("\\s+");
            StringBuilder current = new StringBuilder();
            for (String word : words) {
                String candidate = current.isEmpty() ? word : current + " " + word;
                if (safeStringWidth(font, candidate, fontSize) <= maxWidth) {
                    current = new StringBuilder(candidate);
                } else {
                    if (!current.isEmpty()) {
                        lines.add(current.toString());
                        current = new StringBuilder();
                    }
                    if (safeStringWidth(font, word, fontSize) <= maxWidth) {
                        current.append(word);
                    } else {
                        StringBuilder chunk = new StringBuilder();
                        for (int idx = 0; idx < word.length(); idx++) {
                            String nextChunk = chunk.toString() + word.charAt(idx);
                            if (safeStringWidth(font, nextChunk, fontSize) > maxWidth && !chunk.isEmpty()) {
                                lines.add(chunk.toString());
                                chunk = new StringBuilder();
                            }
                            chunk.append(word.charAt(idx));
                        }
                        if (!chunk.isEmpty()) {
                            current.append(chunk);
                        }
                    }
                }
            }
            if (!current.isEmpty()) {
                lines.add(current.toString());
            }
        }
        return lines;
    }

    private static float safeStringWidth(PDFont font, String text, float fontSize) {
        try {
            return font.getStringWidth(text) / 1000f * fontSize;
        } catch (Exception ex) {
            return text.length() * fontSize * 0.52f;
        }
    }

    static String sanitizeForFont(PDFont font, String raw) {
        if (raw == null) {
            return "";
        }
        String normalized = raw
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .replace('\t', ' ')
                .replace("\u2014", "--")
                .replace("\u2013", "-")
                .replace('\u2018', '\'')
                .replace('\u2019', '\'')
                .replace('\u201C', '"')
                .replace('\u201D', '"')
                .replace("\u2026", "...")
                .replace('\u2022', '-')
                .replace('\u00A0', ' ');

        StringBuilder sb = new StringBuilder(normalized.length());
        for (int i = 0; i < normalized.length(); ) {
            int cp = normalized.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\n') {
                sb.append('\n');
                continue;
            }
            if (cp < 0x20 || cp == 0x7F) {
                continue;
            }
            String ch = new String(Character.toChars(cp));
            try {
                font.encode(ch);
                sb.append(ch);
            } catch (Exception ex) {
                sb.append(' ');
            }
        }
        return sb.toString().replaceAll(" {2,}", " ").trim();
    }

    private static String sanitizeSingleLine(PDFont font, String raw) {
        return sanitizeForFont(font, raw).replace('\n', ' ').trim();
    }

    private static final class PageWriter {
        private final PDDocument doc;
        private final Fonts fonts;
        private final Palette palette;
        private final String diaryTitle;
        private final int pageNumber;
        private PDPageContentStream cs;
        private float cursorY;

        PageWriter(PDDocument doc, Fonts fonts, Palette palette, String diaryTitle, int pageNumber) throws IOException {
            this.doc = doc;
            this.fonts = fonts;
            this.palette = palette;
            this.diaryTitle = diaryTitle;
            this.pageNumber = pageNumber;

            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            this.cs = new PDPageContentStream(doc, page);

            // Subtle tinted background
            cs.setNonStrokingColor(palette.pageBg);
            cs.addRect(0, 0, PAGE_WIDTH, PAGE_HEIGHT);
            cs.fill();

            // Top accent stripe
            cs.setNonStrokingColor(palette.accent);
            cs.addRect(0, PAGE_HEIGHT - 8f, PAGE_WIDTH, 8f);
            cs.fill();

            this.cursorY = PAGE_HEIGHT - MARGIN;
        }

        float remainingHeight() {
            return cursorY - MIN_CONTENT_Y;
        }

        void drawCoverHeader(MemoryDiaryDto diary) throws IOException {
            String sourceTag = switch (diary.sourceType() != null ? diary.sourceType() : "CUSTOM") {
                case "EVENT" -> "MEMORA MEMORY BOOK  |  TIMELINE EVENT";
                case "ALBUM" -> "MEMORA MEMORY BOOK  |  CURATED ALBUM";
                case "RAG" -> "MEMORA MEMORY BOOK  |  AI RECONSTRUCTED STORY";
                default -> "MEMORA MEMORY BOOK  |  PERSONAL JOURNAL";
            };
            drawSingleLine(fonts.bold(), 8.5f, palette.accent, MARGIN, cursorY, sourceTag);
            cursorY -= 24f;

            List<String> titleLines = wrapText(fonts.heading(), 24f, diary.title(), CONTENT_WIDTH);
            for (String line : titleLines) {
                drawSingleLine(fonts.heading(), 24f, palette.ink, MARGIN, cursorY, line);
                cursorY -= 28f;
            }

            if (diary.subtitle() != null && !diary.subtitle().isBlank()) {
                List<String> subLines = wrapText(fonts.italic(), 12.5f, diary.subtitle(), CONTENT_WIDTH);
                for (String line : subLines) {
                    drawSingleLine(fonts.italic(), 12.5f, palette.muted, MARGIN, cursorY, line);
                    cursorY -= 16f;
                }
            }

            String dateStr = diary.createdAt() != null ? COVER_DATE_FMT.format(diary.createdAt()) : "";
            String meta = diary.entryCount() + (diary.entryCount() == 1 ? " memory" : " memories")
                    + (dateStr.isBlank() ? "" : "  -  Compiled " + dateStr);
            cursorY -= 4f;
            drawSingleLine(fonts.bold(), 9.5f, palette.secondaryAccent, MARGIN, cursorY, meta);
            cursorY -= 14f;

            cs.setStrokingColor(palette.border);
            cs.setLineWidth(1f);
            cs.moveTo(MARGIN, cursorY);
            cs.lineTo(PAGE_WIDTH - MARGIN, cursorY);
            cs.stroke();
            cursorY -= 18f;
        }

        void drawCoverHeroImage(PDDocument document, byte[] imageBytes, String keyName) throws IOException {
            PDImageXObject image = tryCreateImage(document, imageBytes, keyName);
            if (image == null) {
                return;
            }
            float maxW = CONTENT_WIDTH;
            float maxH = 210f;
            float[] dims = fitAspect(image.getWidth(), image.getHeight(), maxW, maxH);
            float imgW = dims[0];
            float imgH = dims[1];
            float x = MARGIN + (CONTENT_WIDTH - imgW) / 2f;
            float y = cursorY - imgH;

            cs.setNonStrokingColor(palette.cardBg);
            cs.addRect(MARGIN, y - 8f, CONTENT_WIDTH, imgH + 16f);
            cs.fill();
            cs.setStrokingColor(palette.border);
            cs.addRect(MARGIN, y - 8f, CONTENT_WIDTH, imgH + 16f);
            cs.stroke();

            cs.drawImage(image, x, y, imgW, imgH);
            cursorY = y - 24f;
        }

        void drawPrologue(String narrativeIntro) throws IOException {
            List<String> lines = wrapText(fonts.body(), 10.5f, narrativeIntro, CONTENT_WIDTH - 24f);
            if (lines.isEmpty()) {
                return;
            }
            int maxCoverLines = Math.min(lines.size(), 18);
            float boxH = 26f + (maxCoverLines * 14.5f);
            if (remainingHeight() < boxH) {
                return;
            }
            float boxY = cursorY - boxH;
            cs.setNonStrokingColor(palette.noteBg);
            cs.addRect(MARGIN, boxY, CONTENT_WIDTH, boxH);
            cs.fill();
            cs.setNonStrokingColor(palette.accent);
            cs.addRect(MARGIN, boxY, 3.5f, boxH);
            cs.fill();

            float textY = cursorY - 16f;
            for (int i = 0; i < maxCoverLines; i++) {
                drawSingleLine(fonts.body(), 10.5f, palette.ink, MARGIN + 14f, textY, lines.get(i));
                textY -= 14.5f;
            }
            cursorY = boxY - 18f;
        }

        void drawSectionDivider(String label) throws IOException {
            cursorY -= 4f;
            drawSingleLine(fonts.bold(), 9.5f, palette.accent, MARGIN, cursorY, label);
            cursorY -= 8f;
            cs.setStrokingColor(palette.border);
            cs.setLineWidth(0.75f);
            cs.moveTo(MARGIN, cursorY);
            cs.lineTo(PAGE_WIDTH - MARGIN, cursorY);
            cs.stroke();
            cursorY -= 16f;
        }

        void drawMutedParagraph(String text) throws IOException {
            List<String> lines = wrapText(fonts.italic(), 10f, text, CONTENT_WIDTH);
            for (String line : lines) {
                drawSingleLine(fonts.italic(), 10f, palette.muted, MARGIN, cursorY, line);
                cursorY -= 14f;
            }
        }

        void drawEntryCard(PDDocument document, int index, MemoryDiaryEntryDto entry, byte[] thumbBytes) throws IOException {
            float padding = 12f;
            float thumbBoxW = 158f;
            float thumbBoxH = 118f;
            float textX = MARGIN + padding + thumbBoxW + 14f;
            float textW = (MARGIN + CONTENT_WIDTH - padding) - textX;

            List<String> captionLines = wrapText(fonts.body(), 9.5f, entry.captionText(), textW);
            if (captionLines.size() > 8) {
                captionLines = captionLines.subList(0, 8);
            }
            List<String> noteLines = wrapText(fonts.italic(), 9f, entry.storyNote(), textW - 10f);
            if (noteLines.size() > 6) {
                noteLines = noteLines.subList(0, 6);
            }

            float textBlockH = 38f
                    + (captionLines.size() * 12.5f)
                    + (noteLines.isEmpty() ? 0f : 16f + (noteLines.size() * 12f));
            float cardH = Math.max(thumbBoxH + (padding * 2f), textBlockH + (padding * 2f));
            float cardY = cursorY - cardH;

            // Card container
            cs.setNonStrokingColor(palette.cardBg);
            cs.addRect(MARGIN, cardY, CONTENT_WIDTH, cardH);
            cs.fill();
            cs.setStrokingColor(palette.border);
            cs.setLineWidth(0.75f);
            cs.addRect(MARGIN, cardY, CONTENT_WIDTH, cardH);
            cs.stroke();

            // Left media box
            float thumbX = MARGIN + padding;
            float thumbY = cursorY - padding - thumbBoxH;
            cs.setNonStrokingColor(palette.thumbBg);
            cs.addRect(thumbX, thumbY, thumbBoxW, thumbBoxH);
            cs.fill();

            PDImageXObject image = tryCreateImage(
                    document,
                    thumbBytes,
                    entry.mediaFileId() != null ? entry.mediaFileId().toString() : "entry-" + index
            );
            if (image != null) {
                float[] dims = fitAspect(image.getWidth(), image.getHeight(), thumbBoxW - 4f, thumbBoxH - 4f);
                float drawX = thumbX + (thumbBoxW - dims[0]) / 2f;
                float drawY = thumbY + (thumbBoxH - dims[1]) / 2f;
                cs.drawImage(image, drawX, drawY, dims[0], dims[1]);
            } else {
                String badge = entry.mediaCategory() != null ? entry.mediaCategory().toUpperCase(Locale.ROOT) : "MEMORY";
                drawSingleLine(fonts.bold(), 10f, palette.muted, thumbX + 14f, thumbY + (thumbBoxH / 2f) + 4f, badge);
                if (entry.fileName() != null && !entry.fileName().isBlank()) {
                    List<String> fnLines = wrapText(fonts.body(), 8f, entry.fileName(), thumbBoxW - 24f);
                    if (!fnLines.isEmpty()) {
                        drawSingleLine(fonts.body(), 8f, palette.muted, thumbX + 14f, thumbY + (thumbBoxH / 2f) - 10f, fnLines.get(0));
                    }
                }
            }

            // Right content column
            float textY = cursorY - padding - 10f;
            String titleText = "#" + index + "  " + firstNonBlank(entry.entryTitle(), entry.fileName(), "Untitled Memory");
            List<String> titleWrapped = wrapText(fonts.heading(), 11.5f, titleText, textW);
            String renderedTitle = titleWrapped.isEmpty() ? ("#" + index) : titleWrapped.get(0);
            drawSingleLine(fonts.heading(), 11.5f, palette.ink, textX, textY, renderedTitle);
            textY -= 14f;

            StringBuilder meta = new StringBuilder();
            if (entry.memoryDateLabel() != null && !entry.memoryDateLabel().isBlank()) {
                meta.append(entry.memoryDateLabel().trim());
            }
            if (entry.locationLabel() != null && !entry.locationLabel().isBlank()) {
                if (!meta.isEmpty()) {
                    meta.append("  |  ");
                }
                meta.append(entry.locationLabel().trim());
            }
            if (meta.isEmpty() && entry.mediaCategory() != null) {
                meta.append(entry.mediaCategory().toUpperCase(Locale.ROOT));
            }
            drawSingleLine(fonts.bold(), 8f, palette.secondaryAccent, textX, textY, meta.toString());
            textY -= 15f;

            for (String line : captionLines) {
                drawSingleLine(fonts.body(), 9.5f, palette.ink, textX, textY, line);
                textY -= 12.5f;
            }

            if (!noteLines.isEmpty()) {
                textY -= 4f;
                float noteH = 8f + (noteLines.size() * 12f);
                float noteBoxY = textY - noteH + 8f;
                cs.setNonStrokingColor(palette.noteBg);
                cs.addRect(textX, noteBoxY, textW, noteH);
                cs.fill();
                cs.setNonStrokingColor(palette.secondaryAccent);
                cs.addRect(textX, noteBoxY, 2.5f, noteH);
                cs.fill();
                for (String nLine : noteLines) {
                    drawSingleLine(fonts.italic(), 9f, palette.ink, textX + 8f, textY - 2f, nLine);
                    textY -= 12f;
                }
            }

            cursorY = cardY - 14f;
        }

        void finishPage() throws IOException {
            if (cs == null) {
                return;
            }
            cs.setStrokingColor(palette.border);
            cs.setLineWidth(0.5f);
            cs.moveTo(MARGIN, FOOTER_Y + 12f);
            cs.lineTo(PAGE_WIDTH - MARGIN, FOOTER_Y + 12f);
            cs.stroke();

            String leftFooter = firstNonBlank(diaryTitle, "MEMORA Memory Diary");
            if (leftFooter.length() > 64) {
                leftFooter = leftFooter.substring(0, 61) + "...";
            }
            drawSingleLine(fonts.body(), 8f, palette.muted, MARGIN, FOOTER_Y, leftFooter);
            String pageLabel = "Page " + pageNumber;
            float labelW = safeStringWidth(fonts.body(), pageLabel, 8f);
            drawSingleLine(fonts.body(), 8f, palette.muted, PAGE_WIDTH - MARGIN - labelW, FOOTER_Y, pageLabel);

            cs.close();
            cs = null;
        }

        void closeQuietly() {
            if (cs != null) {
                try {
                    cs.close();
                } catch (IOException ignored) {
                }
                cs = null;
            }
        }

        private void drawSingleLine(PDFont font, float size, Color color, float x, float y, String text) throws IOException {
            String safe = sanitizeSingleLine(font, text);
            if (safe.isEmpty()) {
                return;
            }
            cs.beginText();
            cs.setFont(font, size);
            cs.setNonStrokingColor(color);
            cs.newLineAtOffset(x, y);
            cs.showText(safe);
            cs.endText();
        }

        private PDImageXObject tryCreateImage(PDDocument document, byte[] bytes, String name) {
            if (bytes == null || bytes.length == 0) {
                return null;
            }
            try {
                return PDImageXObject.createFromByteArray(document, bytes, name);
            } catch (Exception ex) {
                log.debug("Skipping unreadable thumbnail in PDF export ({}): {}", name, ex.getMessage());
                return null;
            }
        }

        private static float[] fitAspect(float srcW, float srcH, float maxW, float maxH) {
            if (srcW <= 0 || srcH <= 0) {
                return new float[]{maxW, maxH};
            }
            float ratio = Math.min(maxW / srcW, maxH / srcH);
            return new float[]{srcW * ratio, srcH * ratio};
        }

        private static String firstNonBlank(String... values) {
            for (String value : values) {
                if (value != null && !value.isBlank()) {
                    return value.trim();
                }
            }
            return "";
        }
    }

    private record Fonts(PDFont heading, PDFont bold, PDFont body, PDFont italic) {
        static Fonts forTheme(String themeStyle) {
            if ("CLASSIC_MONO".equalsIgnoreCase(themeStyle)) {
                return new Fonts(
                        new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD),
                        new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD),
                        new PDType1Font(Standard14Fonts.FontName.HELVETICA),
                        new PDType1Font(Standard14Fonts.FontName.HELVETICA_OBLIQUE)
                );
            }
            return new Fonts(
                    new PDType1Font(Standard14Fonts.FontName.TIMES_BOLD),
                    new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD),
                    new PDType1Font(Standard14Fonts.FontName.HELVETICA),
                    new PDType1Font(Standard14Fonts.FontName.TIMES_ITALIC)
            );
        }
    }

    private record Palette(
            Color pageBg,
            Color cardBg,
            Color thumbBg,
            Color noteBg,
            Color ink,
            Color muted,
            Color accent,
            Color secondaryAccent,
            Color border
    ) {
        static Palette forTheme(String themeStyle) {
            if ("CLASSIC_MONO".equalsIgnoreCase(themeStyle)) {
                return new Palette(
                        new Color(255, 255, 255),
                        new Color(248, 250, 252),
                        new Color(226, 232, 240),
                        new Color(241, 245, 249),
                        new Color(17, 24, 39),
                        new Color(100, 116, 139),
                        new Color(30, 41, 59),
                        new Color(71, 85, 105),
                        new Color(203, 213, 225)
                );
            }
            if ("FOREST_CHRONICLE".equalsIgnoreCase(themeStyle)) {
                return new Palette(
                        new Color(247, 250, 247),
                        new Color(255, 255, 255),
                        new Color(233, 240, 234),
                        new Color(239, 246, 240),
                        new Color(26, 46, 33),
                        new Color(92, 114, 99),
                        new Color(34, 84, 56),
                        new Color(62, 107, 72),
                        new Color(210, 224, 212)
                );
            }
            // Default: WARM_JOURNAL
            return new Palette(
                    new Color(252, 249, 243),
                    new Color(255, 255, 255),
                    new Color(243, 236, 226),
                    new Color(248, 242, 232),
                    new Color(44, 34, 28),
                    new Color(118, 103, 94),
                    new Color(194, 89, 52),
                    new Color(62, 107, 72),
                    new Color(228, 218, 205)
            );
        }
    }
}
