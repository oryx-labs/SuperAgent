package com.superagent.knowledge;

import com.superagent.core.file.FileExtraText;
import com.superagent.core.file.WorkFile;
import com.superagent.core.usage.UsageContext;
import com.superagent.core.usage.UsageRecorder;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Images and scanned PDFs (the ones with no text layer) get the text the vision model reads from them, or its short
 * description, when they are indexed into the built-in base. Only when a vision model is configured for the company;
 * each page sent is booked to the company as knowledge spend. A scanned PDF is read up to its first
 * {@link #MAX_PAGES} pages, and an image too large to send is indexed by name only.
 */
@Component
public class KnowledgeVisionText implements FileExtraText {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeVisionText.class);
    static final int MAX_PAGES = 20;
    private static final Map<String, String> IMAGES = Map.of("png", "image/png", "jpg", "image/jpeg",
            "jpeg", "image/jpeg", "webp", "image/webp", "gif", "image/gif");

    private final KnowledgeVisionService vision;
    private final ObjectProvider<UsageRecorder> usage; // resolved on use: the recorder reaches back to cost services

    public KnowledgeVisionText(KnowledgeVisionService vision, ObjectProvider<UsageRecorder> usage) {
        this.vision = vision;
        this.usage = usage;
    }

    @Override
    public Optional<String> text(WorkFile file, Path content) throws IOException {
        if (!vision.enabled()) {
            return Optional.empty();
        }
        String ext = extension(file.name());
        String mime = IMAGES.get(ext);
        List<String> texts = new ArrayList<>();
        if (mime != null) {
            byte[] bytes = Files.readAllBytes(content);
            if (bytes.length > KnowledgeVisionService.MAX_IMAGE_BYTES) {
                log.warn("image {} ({}): {} bytes is too large to read, indexed by name only", file.id(), file.name(),
                        bytes.length);
                return Optional.empty();
            }
            describe(bytes, mime, texts);
        } else if ("pdf".equals(ext)) {
            pages(file, content, texts);
        } else {
            return Optional.empty();
        }
        String text = String.join("\n", texts).strip();
        return text.isEmpty() ? Optional.empty() : Optional.of(text);
    }

    /** A scanned PDF: render page by page and ask the vision model for the text on each. */
    private void pages(WorkFile file, Path content, List<String> texts) throws IOException {
        try (PDDocument doc = Loader.loadPDF(content.toFile())) {
            PDFRenderer renderer = new PDFRenderer(doc);
            int pages = Math.min(doc.getNumberOfPages(), MAX_PAGES);
            if (doc.getNumberOfPages() > MAX_PAGES) {
                log.info("scanned PDF {} ({}): {} pages, only the first {} are read for the index", file.id(),
                        file.name(), doc.getNumberOfPages(), MAX_PAGES);
            }
            for (int i = 0; i < pages; i++) {
                BufferedImage image = renderer.renderImageWithDPI(i, 144, ImageType.RGB);
                ByteArrayOutputStream png = new ByteArrayOutputStream();
                ImageIO.write(image, "png", png);
                if (png.size() > KnowledgeVisionService.MAX_IMAGE_BYTES) {
                    log.warn("scanned PDF {} page {}: rendered page is too large to read, skipped", file.id(), i + 1);
                    continue;
                }
                if (!describe(png.toByteArray(), "image/png", texts)) {
                    break; // the model refused: no point paying for the rest of the pages
                }
            }
        }
    }

    /** One image to the model; false when the call failed (the rest of the file is left to the file name). */
    private boolean describe(byte[] image, String mime, List<String> texts) {
        try {
            KnowledgeVisionService.Result result = vision.describe(image, mime);
            record(result);
            if (result.text() != null && !result.text().isBlank()) {
                texts.add(result.text().strip());
            }
            return true;
        } catch (RuntimeException e) {
            log.warn("vision model failed while indexing: {}", e.getMessage());
            return false;
        }
    }

    /** Knowledge spend by the company, like the embeddings of the index: not any one person's. */
    private void record(KnowledgeVisionService.Result result) {
        UsageRecorder recorder = usage.getIfAvailable();
        if (recorder == null || (result.inputTokens() == 0 && result.outputTokens() == 0)) {
            return;
        }
        String model = result.model() == null ? "vision" : result.model().replace("\\", "\\\\").replace("\"", "\\\"");
        recorder.record(new UsageContext(null, UsageContext.SOURCE_KNOWLEDGE, null, null, null, null),
                "[{\"model\":\"" + model + "\",\"input\":" + result.inputTokens() + ",\"output\":"
                        + result.outputTokens() + "}]");
    }

    private static String extension(String name) {
        String n = name == null ? "" : name;
        int dot = n.lastIndexOf('.');
        return dot < 0 ? "" : n.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
