package com.superagent.files;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

/** A deck's slides come out in slide order, one paragraph a line. */
class DocumentTextTest {

    @TempDir
    Path tmp;

    @Test
    void aDecksSlidesAreReadInOrder() throws Exception {
        Path deck = tmp.resolve("第02课.pptx");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(deck))) {
            put(zip, "ppt/slides/slide10.xml", "<p:sld><a:p><a:r><a:t>总结</a:t></a:r></a:p></p:sld>");
            put(zip, "ppt/slides/slide2.xml", "<p:sld><a:p><a:r><a:t>LoRA &amp; </a:t></a:r><a:r><a:t>QLoRA</a:t></a:r></a:p>"
                    + "<a:p><a:r><a:t>低秩适配</a:t></a:r></a:p></p:sld>");
            put(zip, "ppt/presentation.xml", "<p/>");
        }
        assertThat(DocumentText.pages(deck)).containsExactly(new DocumentText.Page(2, "LoRA & QLoRA\n低秩适配"),
                new DocumentText.Page(10, "总结"));
        assertThat(DocumentText.readable(tmp.resolve("a.mp3"))).isFalse();
    }

    @Test
    void subtitlesAreReadAsTheirWordsOnly() throws Exception {
        Path srt = Files.writeString(tmp.resolve("第02课_字幕.srt"), "\uFEFF1\n00:00:00,000 --> 00:00:03,000\n今天讲 LoRA\n\n"
                + "2\n00:00:03,000 --> 00:00:06,000\n和 RAG\n");
        Path vtt = Files.writeString(tmp.resolve("b.vtt"), "WEBVTT\n\nNOTE made by hand\nignore me\n\n"
                + "00:00.000 --> 00:03.000 align:start\n<v Ada>今天讲 QLoRA</v>\n");
        assertThat(DocumentText.readable(srt)).isTrue();
        assertThat(DocumentText.readable(vtt)).isTrue();
        assertThat(DocumentText.pages(srt)).containsExactly(new DocumentText.Page(1, "今天讲 LoRA\n和 RAG"));
        assertThat(DocumentText.pages(vtt)).containsExactly(new DocumentText.Page(1, "今天讲 QLoRA"));
    }

    @Test
    void wordDocumentsGiveParagraphsAndTables() throws Exception {
        Path docx = tmp.resolve("周报.docx");
        try (XWPFDocument doc = new XWPFDocument(); OutputStream out = Files.newOutputStream(docx)) {
            doc.createParagraph().createRun().setText("本周进展");
            XWPFTable table = doc.createTable(1, 2);
            table.getRow(0).getCell(0).setText("模块");
            table.getRow(0).getCell(1).setText("状态");
            doc.write(out);
        }
        assertThat(DocumentText.readable(docx)).isTrue();
        assertThat(DocumentText.pages(docx)).containsExactly(new DocumentText.Page(1, "本周进展\n模块\t状态"));
    }

    @Test
    void eachSheetOfAnExcelWorkbookIsAPage() throws Exception {
        Path xlsx = tmp.resolve("预算.xlsx");
        try (XSSFWorkbook book = new XSSFWorkbook()) {
            XSSFSheet people = book.createSheet("人员");
            Row head = people.createRow(0);
            head.createCell(0).setCellValue("姓名");
            head.createCell(1).setCellValue("金额");
            Row ada = people.createRow(1);
            ada.createCell(0).setCellValue("Ada");
            ada.createCell(1).setCellValue(12.5);
            book.createSheet("空表");
            XSSFSheet notes = book.createSheet("说明");
            notes.createRow(0).createCell(0).setCellValue("按季度更新");
            try (OutputStream out = Files.newOutputStream(xlsx)) {
                book.write(out);
            }
        }
        assertThat(DocumentText.readable(xlsx)).isTrue();
        assertThat(DocumentText.pages(xlsx)).containsExactly(new DocumentText.Page(1, "姓名\t金额\nAda\t12.5"),
                new DocumentText.Page(3, "按季度更新"));
    }

    @Test
    void htmlPagesAreTheirVisibleText() throws Exception {
        Path html = Files.writeString(tmp.resolve("说明.html"),
                "<html><head><title>标题</title><style>p{color:red}</style></head>"
                        + "<body><h1>部署步骤</h1><script>alert('x')</script><p>先备份，再升级。</p></body></html>");
        assertThat(DocumentText.readable(html)).isTrue();
        assertThat(DocumentText.pages(html)).containsExactly(new DocumentText.Page(1, "部署步骤\n先备份，再升级。"));
    }

    @Test
    void csvIsReadAsText() throws Exception {
        Path csv = Files.writeString(tmp.resolve("表.csv"), "姓名,部门\nAda,研发\n");
        assertThat(DocumentText.readable(csv)).isTrue();
        assertThat(DocumentText.pages(csv)).containsExactly(new DocumentText.Page(1, "姓名,部门\nAda,研发\n"));
    }

    @Test
    void sectionsSayWhereEachPartComesFrom() throws Exception {
        Path deck = tmp.resolve("第03课.pptx");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(deck))) {
            put(zip, "ppt/slides/slide2.xml", "<p:sld><a:p><a:r><a:t>LoRA</a:t></a:r></a:p></p:sld>");
            put(zip, "ppt/slides/slide3.xml", "<p:sld><a:p><a:r><a:t>总结</a:t></a:r></a:p></p:sld>");
        }
        assertThat(DocumentText.sections(deck)).containsExactly(
                new DocumentText.Section("slide 2", "LoRA"), new DocumentText.Section("slide 3", "总结"));

        Path xlsx = tmp.resolve("预算2.xlsx");
        try (XSSFWorkbook book = new XSSFWorkbook()) {
            XSSFSheet people = book.createSheet("人员");
            people.createRow(0).createCell(0).setCellValue("Ada");
            try (OutputStream out = Files.newOutputStream(xlsx)) {
                book.write(out);
            }
        }
        assertThat(DocumentText.sections(xlsx)).containsExactly(new DocumentText.Section("工作表「人员」", "Ada"));
    }

    @Test
    void markdownSectionsFollowItsHeadings() throws Exception {
        Path md = Files.writeString(tmp.resolve("手册.md"), "前言\n# 部署\n先备份\n## 回滚\n恢复旧版\n# 监控\n看板\n");

        assertThat(DocumentText.sections(md)).containsExactly(
                new DocumentText.Section("章节：部署", "前言\n部署\n先备份"),
                new DocumentText.Section("章节：部署 > 回滚", "回滚\n恢复旧版"),
                new DocumentText.Section("章节：监控", "监控\n看板"));

        Path plain = Files.writeString(tmp.resolve("便签.md"), "只有正文\n没有标题\n");
        assertThat(DocumentText.sections(plain)).containsExactly(new DocumentText.Section(null, "只有正文\n没有标题\n"));
        Path txt = Files.writeString(tmp.resolve("a.txt"), "正文\n");
        assertThat(DocumentText.sections(txt)).containsExactly(new DocumentText.Section(null, "正文\n"));
    }

    private static void put(ZipOutputStream zip, String name, String body) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(body.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
