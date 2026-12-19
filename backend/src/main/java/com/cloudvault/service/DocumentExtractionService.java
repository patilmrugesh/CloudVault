package com.cloudvault.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

@Service
public class DocumentExtractionService {

    public record ExtractedPage(int pageNumber, String text) {}

    public String extractText(byte[] fileBytes, String contentType) throws IOException {
        List<ExtractedPage> pages = extractDocumentPages(fileBytes, contentType);
        StringBuilder sb = new StringBuilder();
        for (ExtractedPage page : pages) {
            if (!page.text().isBlank()) {
                if (!sb.isEmpty()) {
                    sb.append("\n\n");
                }
                sb.append(page.text());
            }
        }
        return sb.toString();
    }

    public List<ExtractedPage> extractDocumentPages(byte[] fileBytes, String contentType) throws IOException {
        if ("application/pdf".equalsIgnoreCase(contentType)) {
            return extractPdfPages(fileBytes);
        }
        if ("text/plain".equalsIgnoreCase(contentType)
                || (contentType != null && contentType.toLowerCase().startsWith("text/"))) {
            return List.of(new ExtractedPage(1, new String(fileBytes, StandardCharsets.UTF_8)));
        }
        throw new IllegalArgumentException(
                "Unsupported document type: " + contentType
        );
    }

    private List<ExtractedPage> extractPdfPages(byte[] fileBytes) throws IOException {
        try (PDDocument document = Loader.loadPDF(fileBytes)) {
            int totalPages = document.getNumberOfPages();
            List<ExtractedPage> pages = new ArrayList<>(totalPages);
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            for (int p = 1; p <= totalPages; p++) {
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                String pageText = stripper.getText(document);
                pages.add(new ExtractedPage(p, pageText != null ? pageText : ""));
            }
            return pages;
        }
    }
}
