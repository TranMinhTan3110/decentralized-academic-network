package com.network.document_service.client;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class PdfProcessingServiceTest {

    private final PdfProcessingService pdfService = new PdfProcessingService();

    @Test
    void testExtractTotalPagesAndGenerateThumbnail() throws IOException {
        byte[] pdfBytes;
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            doc.addPage(new PDPage());
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            doc.save(baos);
            pdfBytes = baos.toByteArray();
        }

        int pages = pdfService.extractTotalPages(pdfBytes);
        assertEquals(2, pages);

        int streamPages = pdfService.extractTotalPages(new ByteArrayInputStream(pdfBytes));
        assertEquals(2, streamPages);

        byte[] thumbnail = pdfService.generateThumbnailPng(pdfBytes);
        assertNotNull(thumbnail);
        assertTrue(thumbnail.length > 0);

        byte[] streamThumbnail = pdfService.generateThumbnailPng(new ByteArrayInputStream(pdfBytes));
        assertNotNull(streamThumbnail);
        assertTrue(streamThumbnail.length > 0);

        byte[] preview = pdfService.generatePreviewPdf(pdfBytes, 1);
        assertNotNull(preview);
        int previewPages = pdfService.extractTotalPages(preview);
        assertEquals(1, previewPages);
    }

    @Test
    void testThumbnailOnLargeAndEmptyPdf() throws IOException {
        byte[] largePdf;
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage(PDRectangle.A0));
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            doc.save(baos);
            largePdf = baos.toByteArray();
        }
        byte[] thumb = pdfService.generateThumbnailPng(largePdf);
        assertTrue(thumb.length > 0);

        byte[] emptyPdf;
        try (PDDocument doc = new PDDocument()) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            doc.save(baos);
            emptyPdf = baos.toByteArray();
        }
        byte[] emptyThumb = pdfService.generateThumbnailPng(emptyPdf);
        assertEquals(0, emptyThumb.length);
    }

    @Test
    void testMergeImagesToPdf() throws IOException {
        BufferedImage img = new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.BLUE);
        g.fillRect(0, 0, 100, 100);
        g.dispose();
        ByteArrayOutputStream imgOut = new ByteArrayOutputStream();
        ImageIO.write(img, "PNG", imgOut);
        byte[] validPng = imgOut.toByteArray();

        byte[] merged = pdfService.mergeImagesToPdf(List.of(validPng, "not-an-image".getBytes(StandardCharsets.UTF_8)));
        assertEquals(1, pdfService.extractTotalPages(merged));

        byte[] emptyMerged = pdfService.mergeImagesToPdf(List.of());
        assertEquals(1, pdfService.extractTotalPages(emptyMerged));
    }

    @Test
    void testGenerateOfficeOrTextPreviewPdf_txtAndCsv() throws IOException {
        StringBuilder txt = new StringBuilder();
        for (int i = 1; i <= 35; i++) {
            txt.append("Line ").append(i).append(" ").append("x".repeat(100)).append("\n");
        }
        byte[] txtPdf = pdfService.generateOfficeOrTextPreviewPdf("Long Text Document Title That Exceeds Fifty Five Characters Easily", "txt", txt.toString().getBytes(StandardCharsets.UTF_8), 3);
        assertEquals(2, pdfService.extractTotalPages(txtPdf));

        byte[] emptyTxtPdf = pdfService.generateOfficeOrTextPreviewPdf("Empty", "txt", new byte[0], 1);
        assertEquals(1, pdfService.extractTotalPages(emptyTxtPdf));

        StringBuilder csv = new StringBuilder("ColA,ColB,ColC,ColD\n");
        for (int i = 1; i <= 30; i++) {
            csv.append("VeryLongCellValueNumber").append(i).append(",ValB_").append(i).append(",ValC_").append(i).append(",ValD\n");
        }
        byte[] csvPdf = pdfService.generateOfficeOrTextPreviewPdf("CSV Preview", "csv", csv.toString().getBytes(StandardCharsets.UTF_8), 2);
        assertTrue(pdfService.extractTotalPages(csvPdf) >= 1);
    }

    @Test
    void testGenerateOfficeOrTextPreviewPdf_docxAndXlsxAndPptx() throws IOException {
        ByteArrayOutputStream docxBaos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(docxBaos)) {
            zos.putNextEntry(new ZipEntry("word/document.xml"));
            zos.write("<w:document><w:body><w:p><w:r><w:t>Hello &amp; &lt;World&gt; &quot;Test&quot; &apos;Ok&apos; </w:t></w:r></w:p></w:body></w:document>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        byte[] docxPdf = pdfService.generateOfficeOrTextPreviewPdf("Docx Title", "docx", docxBaos.toByteArray(), 2);
        assertTrue(pdfService.extractTotalPages(docxPdf) >= 1);

        ByteArrayOutputStream xlsxBaos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(xlsxBaos)) {
            zos.putNextEntry(new ZipEntry("xl/sharedStrings.xml"));
            zos.write("<sst><si><t>Header1</t></si><si><t>Header2VeryLongCellTextExceeding22</t></si></sst>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            zos.write("<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c><c r=\"C1\" t=\"inlineStr\"><is><t>Inline</t></is></c><c r=\"D1\"><v>42</v></c></row></sheetData></worksheet>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        byte[] xlsxPdf = pdfService.generateOfficeOrTextPreviewPdf("Xlsx Title", "xlsx", xlsxBaos.toByteArray(), 2);
        assertTrue(pdfService.extractTotalPages(xlsxPdf) >= 1);

        // Null / empty native conversion guards
        assertNull(pdfService.convertOfficeDocxToPdfNative(null));
        assertNull(pdfService.convertOfficeDocxToPdfNative(new byte[0]));
        assertNull(pdfService.convertOfficePptxToPdfNative(null, "pptx"));
        assertNull(pdfService.convertOfficePptxToPdfNative(new byte[0], "ppt"));
        assertNull(pdfService.convertOfficeExcelToPdfNative(null, "xlsx"));
        assertNull(pdfService.convertOfficeExcelToPdfNative(new byte[0], "xls"));
        assertNull(pdfService.convertPptxToPdfViaApachePoi(null));
        assertNull(pdfService.convertPptxToPdfViaApachePoi(new byte[0]));

        // Empty PPTX (0 slides)
        ByteArrayOutputStream emptyPptx = new ByteArrayOutputStream();
        try (XMLSlideShow ppt = new XMLSlideShow()) {
            ppt.write(emptyPptx);
        }
        assertNull(pdfService.convertPptxToPdfViaApachePoi(emptyPptx.toByteArray()));

        // Valid 1-slide PPTX through generateOfficeOrTextPreviewPdf + cache hit
        ByteArrayOutputStream validPptx = new ByteArrayOutputStream();
        try (XMLSlideShow ppt = new XMLSlideShow()) {
            ppt.createSlide();
            ppt.write(validPptx);
        }
        byte[] pptxBytes = validPptx.toByteArray();
        byte[] pptxPreview = pdfService.generateOfficeOrTextPreviewPdf("Slide Deck", "pptx", pptxBytes, 1);
        assertEquals(1, pdfService.extractTotalPages(pptxPreview));
        // Second call hits nativePptxPdfCache
        byte[] cachedPptx = pdfService.convertOfficePptxToPdfNative(pptxBytes, "pptx");
        assertNotNull(cachedPptx);
    }
}
