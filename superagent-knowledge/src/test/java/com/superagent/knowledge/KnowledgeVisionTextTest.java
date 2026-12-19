package com.superagent.knowledge;

import com.superagent.core.file.WorkFile;
import com.superagent.core.file.WorkFileKind;
import com.superagent.core.usage.UsageContext;
import com.superagent.core.usage.UsageRecorder;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Images and scanned PDFs are read by the vision model when one is configured, and booked to the company. */
class KnowledgeVisionTextTest {

    @TempDir
    Path tmp;

    @Test
    void anImageIsDescribedWhenVisionIsOnAndItsTokensAreRecordedAsKnowledgeSpend() throws Exception {
        Path png = Files.write(tmp.resolve("流程图.png"), new byte[]{1, 2, 3});
        KnowledgeVisionService vision = mock(KnowledgeVisionService.class);
        UsageRecorder recorder = mock(UsageRecorder.class);
        when(vision.describe(any(), eq("image/png")))
                .thenReturn(new KnowledgeVisionService.Result("gpt-4o-mini", "一张部署流程图", 100, 5));
        KnowledgeVisionText text = new KnowledgeVisionText(vision, provider(recorder));

        when(vision.enabled()).thenReturn(false);
        assertThat(text.text(file("流程图.png"), png)).as("no vision model: by name only").isEmpty();
        org.mockito.Mockito.verify(vision, org.mockito.Mockito.never()).describe(any(), any());

        when(vision.enabled()).thenReturn(true);
        assertThat(text.text(file("流程图.png"), png)).contains("一张部署流程图");
        ArgumentCaptor<UsageContext> context = ArgumentCaptor.forClass(UsageContext.class);
        ArgumentCaptor<String> tokens = ArgumentCaptor.forClass(String.class);
        verify(recorder).record(context.capture(), tokens.capture());
        assertThat(context.getValue().user()).as("the company pays for indexing").isNull();
        assertThat(context.getValue().source()).isEqualTo(UsageContext.SOURCE_KNOWLEDGE);
        assertThat(tokens.getValue()).contains("\"model\":\"gpt-4o-mini\"").contains("\"input\":100")
                .contains("\"output\":5");
    }

    @Test
    void aScannedPdfIsRenderedPageByPageAndStopsWhenTheModelRefuses() throws Exception {
        Path pdf = tmp.resolve("扫描件.pdf");
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage(PDRectangle.A4));
            doc.addPage(new PDPage(PDRectangle.A4));
            doc.save(pdf.toFile());
        }
        KnowledgeVisionService vision = mock(KnowledgeVisionService.class);
        when(vision.enabled()).thenReturn(true);
        when(vision.describe(any(), eq("image/png")))
                .thenReturn(new KnowledgeVisionService.Result("gpt-4o-mini", "第一页的文字", 10, 2))
                .thenThrow(new IllegalStateException("视觉模型接口返回 401"));
        KnowledgeVisionText text = new KnowledgeVisionText(vision, provider(null));

        assertThat(text.text(file("扫描件.pdf"), pdf)).contains("第一页的文字");
        verify(vision, org.mockito.Mockito.times(2)).describe(any(), eq("image/png"));

        assertThat(text.text(file("说明.docx"), pdf)).as("a kind vision does not read").isEmpty();
    }

    private static ObjectProvider<UsageRecorder> provider(UsageRecorder usage) {
        return new ObjectProvider<>() {
            @Override public UsageRecorder getObject() { return usage; }
            @Override public UsageRecorder getObject(Object... args) { return usage; }
            @Override public UsageRecorder getIfAvailable() { return usage; }
            @Override public UsageRecorder getIfUnique() { return usage; }
        };
    }

    private static WorkFile file(String name) {
        return new WorkFile("f1", name, WorkFileKind.DOCUMENT, "application/octet-stream", 3, WorkFile.INTERNAL, "f1",
                "bob", "dev", "t1", WorkFile.ORIGIN_CHAT, false, Instant.now(), Instant.now(), List.of(),
                WorkFile.TAGS_PENDING);
    }
}
