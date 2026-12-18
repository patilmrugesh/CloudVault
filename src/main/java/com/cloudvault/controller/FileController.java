package com.cloudvault.controller;

import com.cloudvault.model.FileMetadata;
import com.cloudvault.service.FileService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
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