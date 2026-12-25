package com.superagent.files;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The text of a reference document page by page: a deck's slides, a PDF's pages, an Excel workbook's sheets; Word,
 * HTML, plain text, CSV and subtitles are one page.
 */
public final class DocumentText {

    private static final Pattern SLIDE = Pattern.compile("ppt/slides/slide(\\d+)\\.xml");
    private static final Pattern RUN = Pattern.compile("<a:t>([^<]*)</a:t>|</a:p>");
    private static final long MAX_TEXT_BYTES = 2L * 1024 * 1024;
    private static final Set<String> HTML_BLOCKS = Set.of("address", "article", "aside", "blockquote", "dd", "div",
            "dl", "dt", "figcaption", "figure", "footer", "form", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hr",
            "li", "main", "nav", "ol", "p", "pre", "section", "table", "tbody", "tfoot", "thead", "tr", "ul");

    private DocumentText() {
    }

    /** One page of a document; {@code number} from 1. */
    public record Page(int number, String text) {
    }

    /** A part of a document with where it sits: a slide, a page, a sheet, a Markdown chapter (null: the whole text). */
    public record Section(String locator, String text) {
    }

    /**
     * The text split where the document itself splits: a deck's slides, a PDF's pages, an Excel workbook's sheets,
     * a Markdown file's chapters. A document without such boundaries comes back as one section without a locator.
     */
    public static List<Section> sections(Path file) throws IOException {
        if (!readable(file)) {
            return List.of();
        }
        return switch (extension(file)) {
            case "pptx" -> nonEmpty(pages(file).stream()
                    .map(p -> new Section("slide " + p.number(), p.text())).toList());
            case "pdf" -> nonEmpty(pages(file).stream()
                    .map(p -> new Section("第 " + p.number() + " 页", p.text())).toList());
            case "xlsx" -> xlsxSections(file);
            case "md" -> Files.size(file) > MAX_TEXT_BYTES ? List.of()
                    : markdownSections(Files.readString(file, StandardCharsets.UTF_8));
            default -> {
                List<String> texts = pages(file).stream().map(Page::text).filter(t -> !t.isBlank()).toList();
                yield texts.isEmpty() ? List.of() : List.of(new Section(null, String.join("\n", texts)));
            }
        };
    }

    private static List<Section> nonEmpty(List<Section> sections) {
        return sections.stream().filter(s -> !s.text().isBlank()).toList();
    }

    private static final Pattern HEADING = Pattern.compile("^(#{1,6})[ \\t]+(.+?)[ \\t]*$");

    /** Chapters by heading path; text before the first heading stays at the top of the first chapter. */
    private static List<Section> markdownSections(String raw) {
        String text = raw.replace("\r\n", "\n").replace('\r', '\n');
        List<Section> out = new ArrayList<>();
        StringBuilder preamble = new StringBuilder();
        List<Integer> levels = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        StringBuilder body = null;
        String locator = null;
        for (String line : text.split("\n", -1)) {
            Matcher m = HEADING.matcher(line);
            if (m.matches()) {
                if (body != null) {
                    out.add(new Section(locator, body.toString().strip()));
                }
                int level = m.group(1).length();
                while (!levels.isEmpty() && levels.get(levels.size() - 1) >= level) {
                    levels.remove(levels.size() - 1);
                    titles.remove(titles.size() - 1);
                }
                levels.add(level);
                String title = m.group(2).strip().replaceAll("\\s+#+$", "");
                titles.add(title);
                locator = "章节：" + String.join(" > ", titles);
                body = new StringBuilder();
                if (!preamble.isEmpty()) {
                    body.append(preamble);
                    preamble.setLength(0);
                }
                body.append(title);
            } else if (body != null) {
                body.append('\n').append(line);
            } else {
                preamble.append(line).append('\n');
            }
        }
        if (body != null) {
            out.add(new Section(locator, body.toString().strip()));
            return out;
        }
        return List.of(new Section(null, raw));
    }

    /** Whether {@link #pages} can read it. */
    public static boolean readable(Path file) {
        return List.of("pptx", "pdf", "docx", "xlsx", "html", "htm", "txt", "md", "csv", "srt", "vtt")
                .contains(extension(file));
    }

    /** Empty for a kind it can't read. */
    public static List<Page> pages(Path file) throws IOException {
        return switch (extension(file)) {
            case "pptx" -> slides(file);
            case "pdf" -> pdf(file);
            case "docx" -> docx(file);
            case "xlsx" -> xlsx(file);
            case "html", "htm" -> html(file);
            case "txt", "md", "csv" -> Files.size(file) > MAX_TEXT_BYTES ? List.of()
                    : List.of(new Page(1, cap(Files.readString(file, StandardCharsets.UTF_8))));
            case "srt", "vtt" -> Files.size(file) > MAX_TEXT_BYTES ? List.of()
                    : List.of(new Page(1, subtitleText(Files.readString(file, StandardCharsets.UTF_8))));
            default -> List.of();
        };
    }

    /** A subtitle file's words only: no WEBVTT header, notes or style blocks, cue numbers or timings. */
    static String subtitleText(String subtitles) {
        StringBuilder sb = new StringBuilder();
        boolean skipBlock = false;
        for (String raw : subtitles.replace("\uFEFF", "").split("\\R")) {
            String line = raw.strip();
            if (line.isEmpty()) {
                skipBlock = false;
                continue;
            }
            if (skipBlock || line.contains("-->") || line.matches("\\d+")) {
                continue;
            }
            if (line.startsWith("WEBVTT") || line.startsWith("NOTE") || line.equals("STYLE") || line.equals("REGION")) {
                skipBlock = true;
                continue;
            }
            sb.append(line.replaceAll("<[^>]+>", "")).append('\n');
        }
        return sb.toString().strip();
    }

    private static List<Page> slides(Path file) throws IOException {
        TreeMap<Integer, String> slides = new TreeMap<>();
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(file))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                Matcher m = SLIDE.matcher(e.getName());
                if (m.matches()) {
                    slides.put(Integer.parseInt(m.group(1)), text(zip));
                }
            }
        }
        List<Page> out = new ArrayList<>();
        slides.forEach((n, t) -> out.add(new Page(n, t)));
        return out;
    }

    private static String text(InputStream in) throws IOException {
        String xml = new String(in.readNBytes((int) MAX_TEXT_BYTES), StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder();
        Matcher m = RUN.matcher(xml);
        while (m.find()) {
            if (m.group(1) == null) {
                if (!sb.isEmpty() && sb.charAt(sb.length() - 1) != '\n') {
                    sb.append('\n');
                }
            } else {
                sb.append(unescape(m.group(1)));
            }
        }
        return sb.toString().strip();
    }

    private static List<Page> docx(Path file) throws IOException {
        try (XWPFDocument doc = new XWPFDocument(Files.newInputStream(file))) {
            StringBuilder sb = new StringBuilder();
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFParagraph p) {
                    line(sb, p.getText());
                } else if (element instanceof XWPFTable table) {
                    for (XWPFTableRow row : table.getRows()) {
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell cell : row.getTableCells()) {
                            cells.add(cell.getText().strip());
                        }
                        line(sb, String.join("\t", cells));
                    }
                }
            }
            return List.of(new Page(1, cap(sb.toString().strip())));
        }
    }

    private static List<Page> xlsx(Path file) throws IOException {
        List<Page> out = new ArrayList<>();
        try (XSSFWorkbook book = new XSSFWorkbook(Files.newInputStream(file))) {
            DataFormatter formatter = new DataFormatter();
            FormulaEvaluator evaluator = book.getCreationHelper().createFormulaEvaluator();
            for (int i = 0; i < book.getNumberOfSheets(); i++) {
                String text = sheetText(book.getSheetAt(i), formatter, evaluator);
                if (!text.isEmpty()) {
                    out.add(new Page(i + 1, text));
                }
            }
        }
        return out;
    }

    private static List<Section> xlsxSections(Path file) throws IOException {
        List<Section> out = new ArrayList<>();
        try (XSSFWorkbook book = new XSSFWorkbook(Files.newInputStream(file))) {
            DataFormatter formatter = new DataFormatter();
            FormulaEvaluator evaluator = book.getCreationHelper().createFormulaEvaluator();
            for (int i = 0; i < book.getNumberOfSheets(); i++) {
                XSSFSheet sheet = book.getSheetAt(i);
                String text = sheetText(sheet, formatter, evaluator);
                if (!text.isEmpty()) {
                    out.add(new Section("工作表「" + sheet.getSheetName() + "」", text));
                }
            }
        }
        return out;
    }

    private static String sheetText(XSSFSheet sheet, DataFormatter formatter, FormulaEvaluator evaluator) {
        StringBuilder sb = new StringBuilder();
        for (Row row : sheet) {
            List<String> cells = new ArrayList<>();
            for (int c = 0; c < row.getLastCellNum(); c++) {
                Cell cell = row.getCell(c);
                cells.add(cell == null ? "" : formatter.formatCellValue(cell, evaluator).strip());
            }
            while (!cells.isEmpty() && cells.get(cells.size() - 1).isEmpty()) {
                cells.remove(cells.size() - 1);
            }
            if (!cells.isEmpty()) {
                sb.append(String.join("\t", cells)).append('\n');
            }
        }
        return sb.isEmpty() ? "" : cap(sb.toString().strip());
    }

    private static List<Page> html(Path file) throws IOException {
        if (Files.size(file) > MAX_TEXT_BYTES) {
            return List.of();
        }
        org.jsoup.nodes.Document doc;
        try (InputStream in = Files.newInputStream(file)) {
            doc = Jsoup.parse(in, null, "");
        }
        Element body = doc.body() == null ? doc : doc.body();
        StringBuilder raw = new StringBuilder();
        htmlText(body, raw);
        StringBuilder sb = new StringBuilder();
        for (String rawLine : raw.toString().split("\\R")) {
            line(sb, rawLine.replaceAll("[ \\t\\x0B\\f]+", " "));
        }
        return List.of(new Page(1, cap(sb.toString().strip())));
    }

    /** A block element ends the line; {@code <br>} breaks one; script, style and templates contribute nothing. */
    private static void htmlText(Node node, StringBuilder sb) {
        if (node instanceof TextNode text) {
            sb.append(text.getWholeText());
            return;
        }
        if (!(node instanceof Element element)) {
            return;
        }
        String tag = element.normalName();
        if (tag.equals("script") || tag.equals("style") || tag.equals("noscript") || tag.equals("template")) {
            return;
        }
        if (tag.equals("br")) {
            sb.append('\n');
            return;
        }
        boolean block = HTML_BLOCKS.contains(tag);
        boolean cell = tag.equals("td") || tag.equals("th");
        if (block || cell) {
            sb.append('\n');
        }
        for (Node child : element.childNodes()) {
            htmlText(child, sb);
        }
        if (block || cell) {
            sb.append('\n');
        }
    }

    private static void line(StringBuilder sb, String text) {
        if (text != null && !text.isBlank()) {
            sb.append(text.strip()).append('\n');
        }
    }

    /** Extracted text never exceeds the cap, however large the source file is. */
    private static String cap(String text) {
        return text.length() <= MAX_TEXT_BYTES ? text : text.substring(0, (int) MAX_TEXT_BYTES);
    }

    private static List<Page> pdf(Path file) throws IOException {
        List<Page> out = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(file.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper();
            for (int p = 1; p <= doc.getNumberOfPages(); p++) {
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                out.add(new Page(p, stripper.getText(doc).strip()));
            }
        }
        return out;
    }

    private static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
    }

    private static String extension(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
