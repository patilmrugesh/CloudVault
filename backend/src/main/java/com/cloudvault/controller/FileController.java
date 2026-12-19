package com.cloudvault.controller;

import com.cloudvault.model.FileMetadata;
import com.cloudvault.service.FileCapabilityService;
import com.cloudvault.service.FileService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.security.Principal;
import java.util.List;

@Slf4j
@RestController
@RequestMapping("/api/files")
public class FileController {

    @Autowired
    private FileService fileService;

    @PostMapping("/upload")
    public ResponseEntity<?> uploadFile(
            @RequestParam("file") MultipartFile file,
            Principal principal) {

        if (file == null || file.isEmpty()) {
            return ResponseEntity.badRequest().body("No file provided");
        }

        try {
            String username = principal.getName();
            FileMetadata metadata = fileService.uploadFile(file, username);
            return ResponseEntity.ok("File uploaded successfully! ID: " + metadata.getId());

        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (IllegalStateException e) {
            return ResponseEntity.status(413).body(e.getMessage());
        } catch (Exception e) {
            // FIX: log the real exception so you can see it in Spring Boot console
            log.error("Upload failed", e);
            return ResponseEntity.internalServerError().body(e.getMessage());
        }
    }

    @GetMapping("/download/{id}")
    public ResponseEntity<StreamingResponseBody> downloadFile(
            @PathVariable Long id,
            Principal principal) {

        try {
            String username = principal.getName();
            FileService.DownloadPlan plan = fileService.prepareDownload(id, username);
            FileMetadata metadata = plan.metadata();

            String contentType = metadata.getContentType();
            MediaType mediaType;
            try {
                mediaType = (contentType != null && !contentType.isBlank())
                        ? MediaType.parseMediaType(contentType)
                        : MediaType.APPLICATION_OCTET_STREAM;
            } catch (Exception e) {
                mediaType = MediaType.APPLICATION_OCTET_STREAM;
            }

            StreamingResponseBody stream = outputStream -> {
                try {
                    fileService.streamChunks(plan.chunks(), outputStream);
                } catch (IOException ioe) {
                    log.warn("Client disconnected or I/O error while streaming fileId={}: {}", id, ioe.getMessage());
                    throw ioe;
                } catch (Exception e) {
                    log.error("Streaming error after headers committed for fileId={}", id, e);
                    throw new IOException("Streaming failed for fileId=" + id, e);
                }
            };

            ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                    .contentType(mediaType)
                    .header(
                            HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"" + metadata.getFileName() + "\""
                    );
            if (metadata.getFileSize() != null && metadata.getFileSize() > 0) {
                builder.contentLength(metadata.getFileSize());
            }
            return builder.body(stream);

        } catch (SecurityException e) {
            return ResponseEntity.status(403).build();

        } catch (Exception e) {
            log.error("Download failed for fileId={}", id, e);
            return ResponseEntity.internalServerError().build();
        }
    }

    @GetMapping("/preview/{id}")
    public ResponseEntity<StreamingResponseBody> previewFile(
            @PathVariable Long id,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String rangeHeader,
            Principal principal) {
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        try {
            String username = principal.getName();
            FileService.DownloadPlan plan = fileService.prepareDownload(id, username);
            FileMetadata metadata = plan.metadata();

            String safeMime = FileCapabilityService.resolveSafePreviewContentType(
                    metadata.getContentType(), metadata.getFileName());
            if (safeMime == null) {
                return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE).build();
            }

            MediaType mediaType = MediaType.parseMediaType(safeMime);
            String safeName = (metadata.getFileName() != null ? metadata.getFileName() : "file")
                    .replaceAll("[\\r\\n\"\\\\]", "_");
            long totalSize = metadata.getFileSize() != null ? metadata.getFileSize() : 0L;

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(mediaType);
            headers.set(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + safeName + "\"");
            headers.set("X-Content-Type-Options", "nosniff");
            headers.set(HttpHeaders.CACHE_CONTROL, "private, no-store, no-cache, must-revalidate");
            headers.set(HttpHeaders.PRAGMA, "no-cache");
            headers.set("Content-Security-Policy",
                    "default-src 'none'; img-src 'self' blob:; media-src 'self' blob:; style-src 'unsafe-inline'; sandbox");
            headers.set(HttpHeaders.ACCEPT_RANGES, "bytes");

            if (rangeHeader != null && !rangeHeader.isBlank() && totalSize > 0) {
                long[] range = parseByteRange(rangeHeader, totalSize);
                if (range == null) {
                    return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                            .header(HttpHeaders.CONTENT_RANGE, "bytes */" + totalSize)
                            .build();
                }
                long start = range[0];
                long end = range[1];
                long contentLength = end - start + 1;
                headers.set(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + totalSize);
                headers.setContentLength(contentLength);

                StreamingResponseBody rangeStream = outputStream -> {
                    try {
                        fileService.streamChunkRange(plan.chunks(), start, end, outputStream);
                    } catch (IOException ioe) {
                        log.warn("Preview range stream interrupted for fileId={}: {}", id, ioe.getMessage());
                        throw ioe;
                    } catch (Exception e) {
                        log.error("Preview range streaming error for fileId={}", id, e);
                        throw new IOException("Preview streaming failed for fileId=" + id, e);
                    }
                };
                return new ResponseEntity<>(rangeStream, headers, HttpStatus.PARTIAL_CONTENT);
            }

            if (totalSize > 0) {
                headers.setContentLength(totalSize);
            }

            StreamingResponseBody stream = outputStream -> {
                try {
                    fileService.streamChunks(plan.chunks(), outputStream);
                } catch (IOException ioe) {
                    log.warn("Preview stream interrupted for fileId={}: {}", id, ioe.getMessage());
                    throw ioe;
                } catch (Exception e) {
                    log.error("Preview streaming error for fileId={}", id, e);
                    throw new IOException("Preview streaming failed for fileId=" + id, e);
                }
            };
            return new ResponseEntity<>(stream, headers, HttpStatus.OK);

        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        } catch (RuntimeException e) {
            if (e.getMessage() != null && e.getMessage().contains("not found")) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
            }
            log.error("Preview failed for fileId={}", id, e);
            return ResponseEntity.internalServerError().build();
        } catch (Exception e) {
            log.error("Preview failed for fileId={}", id, e);
            return ResponseEntity.internalServerError().build();
        }
    }

    private long[] parseByteRange(String header, long totalSize) {
        if (!header.startsWith("bytes=") || header.contains(",")) {
            return null;
        }
        String spec = header.substring("bytes=".length()).trim();
        int dash = spec.indexOf('-');
        if (dash < 0) return null;
        String startStr = spec.substring(0, dash).trim();
        String endStr = spec.substring(dash + 1).trim();
        try {
            long start;
            long end;
            if (startStr.isEmpty()) {
                long suffixLen = Long.parseLong(endStr);
                if (suffixLen <= 0) return null;
                start = Math.max(0, totalSize - suffixLen);
                end = totalSize - 1;
            } else {
                start = Long.parseLong(startStr);
                end = endStr.isEmpty() ? totalSize - 1 : Math.min(totalSize - 1, Long.parseLong(endStr));
            }
            if (start < 0 || end < start || start >= totalSize) {
                return null;
            }
            return new long[]{start, end};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @GetMapping("/list")
    public ResponseEntity<List<FileMetadata>> listUserFiles(Authentication authentication) {
        String username = authentication.getName();
        return ResponseEntity.ok(fileService.getUserFiles(username));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteFile(
            @PathVariable Long id,
            Principal principal
    ){
        try{
            String username = principal.getName();
            fileService.deleteFile(id,username);
            return ResponseEntity.ok("File deleted successfully");

        }catch (SecurityException e){
            return ResponseEntity.status(403).body("Access denied");
        }catch (Exception e){
            log.error("Delete failed for fileId={}", id, e);
            return ResponseEntity.internalServerError().body(e.getMessage());
        }
    }
}