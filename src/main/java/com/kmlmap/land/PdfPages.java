package com.kmlmap.land;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.font.FontRenderContext;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.awt.geom.PathIterator;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.AttributedString;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes text, tables and pictures on A4 pages, starting a new page when one is full. Latin text is written
 * as normal (searchable) text. Sinhala and Tamil need letters to be combined, which PDFBox cannot do, so such
 * text is laid out by Java and drawn as shapes.
 */
final class PdfPages implements AutoCloseable {

    static final float MARGIN = 45;
    static final float WIDTH = PDRectangle.A4.getWidth() - 2 * MARGIN;
    private static final float BOTTOM = 55;
    private static final Color TEXT = new Color(0x1F2937);
    static final Color MUTED = new Color(0x64748B);
    private static final Color ACCENT = new Color(0x0B1F3A);
    private static final FontRenderContext LAYOUT = new FontRenderContext(null, true, true);

    private static final byte[] REGULAR = font("NotoSans-Regular");
    private static final byte[] BOLD = font("NotoSans-Bold");
    /** The first font that has a character is used for it. */
    private static final List<Font> SHAPED = List.of(awt(REGULAR), awt(font("NotoSansSinhala-Regular")),
            awt(font("NotoSansTamil-Regular")));

    private final PDDocument document = new PDDocument();
    private final PDType0Font regular;
    private final PDType0Font bold;
    private PDPageContentStream out;
    private float y;

    PdfPages(String title) throws IOException {
        regular = PDType0Font.load(document, new ByteArrayInputStream(REGULAR));
        bold = PDType0Font.load(document, new ByteArrayInputStream(BOLD));
        document.getDocumentInformation().setTitle(title);
        document.getDocumentInformation().setCreator("KML Interactive Map");
        newPage();
    }

    static Font pictureFont() {
        return SHAPED.get(0);
    }

    private static byte[] font(String name) {
        try (InputStream in = PdfPages.class.getResourceAsStream("/fonts/" + name + ".ttf")) {
            if (in == null) {
                throw new IllegalStateException("The font " + name + " is missing from the application");
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("The font " + name + " could not be read", e);
        }
    }

    private static Font awt(byte[] data) {
        try {
            return Font.createFont(Font.TRUETYPE_FONT, new ByteArrayInputStream(data));
        } catch (FontFormatException | IOException e) {
            throw new IllegalStateException("A report font could not be loaded", e);
        }
    }

    private void newPage() throws IOException {
        if (out != null) {
            out.close();
        }
        PDPage page = new PDPage(PDRectangle.A4);
        document.addPage(page);
        out = new PDPageContentStream(document, page);
        y = PDRectangle.A4.getHeight() - MARGIN;
    }

    /** Starts a new page unless {@code height} points are still free. */
    void need(float height) throws IOException {
        if (y - height < BOTTOM) {
            newPage();
        }
    }

    void space(float height) {
        y -= height;
    }

    void title(String text, String subtitle) throws IOException {
        for (String line : wrap(text, true, 19, WIDTH)) {
            y -= 22;
            draw(line, true, 19, MARGIN, y, ACCENT);
        }
        y -= 16;
        draw(subtitle, false, 9.5f, MARGIN, y, MUTED);
        y -= 8;
    }

    void heading(String text) throws IOException {
        need(70);
        y -= 24;
        draw(text, true, 12.5f, MARGIN, y, ACCENT);
        y -= 5;
        line(MARGIN, y, MARGIN + WIDTH, 0.8f, new Color(0xCBD5E1));
        y -= 4;
    }

    void subheading(String text) throws IOException {
        need(45);
        y -= 15;
        draw(text, true, 9.5f, MARGIN, y, TEXT);
        y -= 3;
    }

    void paragraph(String text, float size, Color color) throws IOException {
        for (String line : wrap(text, false, size, WIDTH)) {
            need(size * 1.45f);
            y -= size * 1.45f;
            draw(line, false, size, MARGIN, y, color);
        }
        y -= 3;
    }

    void paragraph(String text) throws IOException {
        paragraph(text, 9, TEXT);
    }

    /** A shaded box, for notices. */
    void notice(String text) throws IOException {
        List<String> lines = wrap(text, false, 8.5f, WIDTH - 20);
        float height = lines.size() * 12.5f + 12;
        need(height + 8);
        y -= 6;
        fill(MARGIN, y - height, WIDTH, height, new Color(0xFFF7ED));
        fill(MARGIN, y - height, 3, height, new Color(0xC2410C));
        float at = y - 15;
        for (String line : lines) {
            draw(line, false, 8.5f, MARGIN + 12, at, TEXT);
            at -= 12.5f;
        }
        y -= height + 4;
    }

    void picture(BufferedImage image) throws IOException {
        float height = WIDTH * image.getHeight() / image.getWidth();
        need(height + 10);
        y -= 8;
        out.drawImage(LosslessFactory.createFromImage(document, image), MARGIN, y - height, WIDTH, height);
        y -= height + 2;
    }

    /** Label and value pairs. */
    void facts(List<String[]> rows) throws IOException {
        table(null, rows, new float[] {0.33f, 0.67f}, 9, new boolean[2]);
    }

    /** A table whose cells wrap; the header is repeated on every page. Widths are parts of the page width. */
    void table(String[] header, List<String[]> rows, float[] widths, float size, boolean[] right) throws IOException {
        if (header != null) {
            need(50);
            row(header, widths, size, right, true, false);
        }
        for (String[] row : rows) {
            float height = rowHeight(row, widths, size, false);
            if (y - height < BOTTOM) {
                newPage();
                if (header != null) {
                    row(header, widths, size, right, true, false);
                }
            }
            row(row, widths, size, right, false, header == null);
        }
    }

    private float rowHeight(String[] cells, float[] widths, float size, boolean boldText) throws IOException {
        int lines = 1;
        for (int i = 0; i < cells.length; i++) {
            lines = Math.max(lines, wrap(cells[i], boldText, size, widths[i] * WIDTH - 8).size());
        }
        return lines * size * 1.38f + 5;
    }

    private void row(String[] cells, float[] widths, float size, boolean[] right, boolean isHeader, boolean facts)
            throws IOException {
        float height = rowHeight(cells, widths, size, isHeader);
        if (isHeader) {
            fill(MARGIN, y - height, WIDTH, height, new Color(0xE2E8F0));
        }
        float x = MARGIN;
        for (int i = 0; i < cells.length; i++) {
            float at = y - size - 1.5f;
            float width = widths[i] * WIDTH;
            for (String line : wrap(cells[i], isHeader, size, width - 8)) {
                float start = right[i] ? x + width - 4 - width(line, isHeader, size) : x + 4;
                draw(line, isHeader, size, start, at, facts && i == 0 ? MUTED : TEXT);
                at -= size * 1.38f;
            }
            x += width;
        }
        y -= height;
        line(MARGIN, y, MARGIN + WIDTH, 0.4f, new Color(0xE2E8F0));
    }

    byte[] finish(String footer) throws IOException {
        out.close();
        out = null;
        int pages = document.getNumberOfPages();
        for (int i = 0; i < pages; i++) {
            out = new PDPageContentStream(document, document.getPage(i), AppendMode.APPEND, true, true);
            line(MARGIN, 42, MARGIN + WIDTH, 0.5f, new Color(0xCBD5E1));
            draw(footer, false, 7.5f, MARGIN, 30, MUTED);
            String number = "Page " + (i + 1) + " of " + pages;
            draw(number, false, 7.5f, MARGIN + WIDTH - width(number, false, 7.5f), 30, MUTED);
            out.close();
            out = null;
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        document.save(bytes);
        return bytes.toByteArray();
    }

    @Override
    public void close() throws IOException {
        if (out != null) {
            out.close();
        }
        document.close();
    }

    // ---- Text ----------------------------------------------------------------------------------

    private static String clean(String text) {
        return text == null ? "" : text.replaceAll("[\\p{Cc}\\u2028\\u2029\\uFEFF]", " ");
    }

    private static boolean isPlain(String text) {
        // Scripts that are written letter by letter and are in the font: Latin, Greek, Cyrillic, punctuation.
        return text.chars().allMatch(c -> c < 0x0590 && SHAPED.get(0).canDisplay((char) c)
                || c >= 0x2010 && c <= 0x2122 && SHAPED.get(0).canDisplay((char) c));
    }

    private float width(String text, boolean boldText, float size) throws IOException {
        if (text.isEmpty()) {
            return 0;
        }
        return isPlain(text) ? (boldText ? bold : regular).getStringWidth(text) / 1000 * size
                : shaped(text, size).getAdvance();
    }

    private static TextLayout shaped(String text, float size) {
        AttributedString styled = new AttributedString(text);
        Font current = SHAPED.get(0);
        for (int i = 0; i < text.length(); i += Character.charCount(text.codePointAt(i))) {
            int c = text.codePointAt(i);
            boolean joiner = c == 0x200C || c == 0x200D || c == ' '; // stays in the font of its neighbours
            if (!joiner || i == 0) {
                current = SHAPED.stream().filter(f -> f.canDisplay(c)).findFirst().orElse(SHAPED.get(0));
            }
            styled.addAttribute(TextAttribute.FONT, current.deriveFont(size), i, i + Character.charCount(c));
        }
        return new TextLayout(styled.getIterator(), LAYOUT);
    }

    private void draw(String text, boolean boldText, float size, float x, float baseline, Color color)
            throws IOException {
        if (text.isEmpty()) {
            return;
        }
        out.setNonStrokingColor(color);
        if (isPlain(text)) {
            out.beginText();
            out.setFont(boldText ? bold : regular, size);
            out.newLineAtOffset(x, baseline);
            out.showText(text);
            out.endText();
            return;
        }
        PathIterator path = shaped(text, size).getOutline(null).getPathIterator(null);
        float[] p = new float[6];
        float lastX = 0;
        float lastY = 0;
        boolean any = false;
        for (; !path.isDone(); path.next()) {
            switch (path.currentSegment(p)) {
                case PathIterator.SEG_MOVETO -> out.moveTo(x + p[0], baseline - p[1]);
                case PathIterator.SEG_LINETO -> out.lineTo(x + p[0], baseline - p[1]);
                case PathIterator.SEG_QUADTO -> {
                    // PDF only has cubic curves.
                    float cx = p[0];
                    float cy = p[1];
                    p[0] = p[2];
                    p[1] = p[3];
                    out.curveTo(x + lastX + (cx - lastX) * 2 / 3, baseline - (lastY + (cy - lastY) * 2 / 3),
                            x + p[0] + (cx - p[0]) * 2 / 3, baseline - (p[1] + (cy - p[1]) * 2 / 3),
                            x + p[0], baseline - p[1]);
                }
                case PathIterator.SEG_CUBICTO -> {
                    out.curveTo(x + p[0], baseline - p[1], x + p[2], baseline - p[3], x + p[4], baseline - p[5]);
                    p[0] = p[4];
                    p[1] = p[5];
                }
                default -> {
                    out.closePath();
                    continue;
                }
            }
            any = true;
            lastX = p[0];
            lastY = p[1];
        }
        if (any) {
            out.fill();
        }
    }

    private List<String> wrap(String raw, boolean boldText, float size, float maxWidth) throws IOException {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : clean(raw).strip().split(" +")) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (width(candidate, boldText, size) <= maxWidth) {
                line.setLength(0);
                line.append(candidate);
                continue;
            }
            if (!line.isEmpty()) {
                lines.add(line.toString());
                line.setLength(0);
            }
            // A single word wider than the column is cut.
            while (width(word, boldText, size) > maxWidth && word.length() > 1) {
                int end = word.length() - 1;
                while (end > 1 && width(word.substring(0, end), boldText, size) > maxWidth) {
                    end--;
                }
                if (Character.isHighSurrogate(word.charAt(end - 1)) && end > 1) {
                    end--;
                }
                lines.add(word.substring(0, end));
                word = word.substring(end);
            }
            line.append(word);
        }
        lines.add(line.toString());
        return lines;
    }

    private void line(float x1, float at, float x2, float width, Color color) throws IOException {
        out.setStrokingColor(color);
        out.setLineWidth(width);
        out.moveTo(x1, at);
        out.lineTo(x2, at);
        out.stroke();
    }

    private void fill(float x, float bottom, float width, float height, Color color) throws IOException {
        out.setNonStrokingColor(color);
        out.addRect(x, bottom, width, height);
        out.fill();
    }
}
