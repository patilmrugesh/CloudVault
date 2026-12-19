package com.cloudvault.controller;

import com.cloudvault.dto.DocumentAiRequest;
import com.cloudvault.entity.AiHistory;
import com.cloudvault.model.FileMetadata;
import com.cloudvault.service.AiConsentService;
import com.cloudvault.service.AiHistoryService;
import com.cloudvault.service.AiPrivacyException;
import com.cloudvault.service.FileCapabilityService;
import com.cloudvault.service.FileService;
import com.cloudvault.service.RagService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

import java.security.Principal;
import java.util.List;

@RestController
@RequestMapping("/api/ai/documents")
public class DocumentAiController {

    private final RagService ragService;
    private final AiHistoryService aiHistoryService;
    private final FileService fileService;
    private final AiConsentService aiConsentService;

    public record PrivacyUpdateRequest(
            Boolean aiPrivateMode,
            Boolean piiRedactionEnabled,
            Boolean grantConsent
    ) {}

    @Autowired
    public DocumentAiController(
            RagService ragService,
            AiHistoryService aiHistoryService,
            FileService fileService,
            @Autowired(required = false) AiConsentService aiConsentService) {

        this.ragService = ragService;
        this.aiHistoryService = aiHistoryService;
        this.fileService = fileService;
        this.aiConsentService = aiConsentService;
    }

    @PostMapping(
            value = "/{fileId}",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE
    )
    public ResponseEntity<Flux<String>> analyzeDocument(
            @PathVariable String fileId,
            @RequestBody DocumentAiRequest request,
            Principal principal) {

        if (principal == null) {
            return ResponseEntity
                    .status(401)
                    .body(Flux.just("Authentication required"));
        }

        if (request.getAction() == null ||
                request.getAction().isBlank()) {

            return ResponseEntity
                    .badRequest()
                    .body(
                            Flux.just(
                                    "Action is required. Use SUMMARY, DETAILED_NOTES or QUESTION."
                            )
                    );
        }

        Long parsedFileId;

        try {
            parsedFileId = Long.valueOf(fileId);
        } catch (NumberFormatException e) {
            return ResponseEntity
                    .badRequest()
                    .body(Flux.just("Invalid file ID"));
        }

        String username = principal.getName();
        try {
            fileService.verifyOwnership(parsedFileId, username);
            FileMetadata metadata = fileService.getFileMetadata(parsedFileId);
            if (!FileCapabilityService.isAiSupported(metadata.getContentType(), metadata.getFileName())) {
                return ResponseEntity.status(415).body(Flux.just(
                        "UNSUPPORTED_AI_FILE_TYPE: AI analysis is not currently available for this file type. You can still preview, download and share this file."
                ));
            }
            if (aiConsentService != null) {
                aiConsentService.requireAiAuthorized(parsedFileId, username);
            }
        } catch (AiPrivacyException e) {
            return ResponseEntity.status(403).body(Flux.just(e.getCode() + ": " + e.getMessage()));
        } catch (SecurityException e) {
            return ResponseEntity.status(403).body(Flux.just("Access denied"));
        } catch (RuntimeException e) {
            return ResponseEntity.status(404).body(Flux.just("File not found"));
        }
        String action = request.getAction().toUpperCase();

        // Reuse existing completed SUMMARY / DETAILED_NOTES unless explicit regeneration is requested.
        if (!request.isRegenerate() && ("SUMMARY".equals(action) || "DETAILED_NOTES".equals(action))) {
            var cached = aiHistoryService.findLatestByAction(parsedFileId, username, action);
            if (cached.isPresent()) {
                String cachedText = cached.get().getResponse();
                if (cachedText != null && !cachedText.isBlank()
                        && !cachedText.equals(RagService.AI_FALLBACK_MESSAGE)
                        && !cachedText.equals(RagService.AI_RATE_LIMIT_MESSAGE)
                        && !cachedText.contains(RagService.TRUNCATION_NOTICE.trim())
                        && !cachedText.startsWith("AI features are currently disabled")) {
                    return ResponseEntity.ok(Flux.just(cachedText));
                }
            }
        }

        Flux<String> aiStream;

        switch (action) {

            case "SUMMARY":

                aiStream =
                        ragService.summarizeStream(
                                fileId,
                                username
                        );

                break;

            case "DETAILED_NOTES":

                aiStream =
                        ragService.generateDetailedNotesStream(
                                fileId,
                                username
                        );

                break;

            case "QUESTION":

                if (request.getQuestion() == null ||
                        request.getQuestion().isBlank()) {

                    return ResponseEntity
                            .badRequest()
                            .body(
                                    Flux.just(
                                            "Question is required"
                                    )
                            );
                }

                aiStream =
                        ragService.askStream(
                                fileId,
                                request.getQuestion(),
                                username
                        );

                break;

            default:

                return ResponseEntity
                        .badRequest()
                        .body(
                                Flux.just(
                                        "Invalid action. Use SUMMARY, DETAILED_NOTES or QUESTION."
                                )
                        );
        }

        /*
         * Accumulate the response while simultaneously
         * streaming every chunk to the frontend.
         */
        StringBuilder completeResponse =
                new StringBuilder();

        Flux<String> responseStream =
                aiStream
                        .doOnNext(completeResponse::append)
                        .doOnComplete(() -> {

                            String finalResponse =
                                    completeResponse.toString();

                            if (!finalResponse.isBlank()
                                    && !finalResponse.equals(RagService.AI_FALLBACK_MESSAGE)
                                    && !finalResponse.equals(RagService.AI_RATE_LIMIT_MESSAGE)
                                    && !finalResponse.startsWith("AI features are currently disabled")) {

                                aiHistoryService.save(
                                        parsedFileId,
                                        username,
                                        action,
                                        action.equals("QUESTION")
                                                ? request.getQuestion()
                                                : null,
                                        finalResponse
                                );
                            }
                        });

        return ResponseEntity.ok(
                responseStream
        );
    }

    @GetMapping("/{fileId}/history")
    public ResponseEntity<List<AiHistory>> getHistory(
            @PathVariable String fileId,
            Principal principal) {

        if (principal == null) {
            return ResponseEntity
                    .status(401)
                    .build();
        }

        try {

            Long parsedFileId =
                    Long.valueOf(fileId);
            fileService.verifyOwnership(parsedFileId, principal.getName());

            List<AiHistory> history =
                    aiHistoryService.getHistory(
                            parsedFileId,
                            principal.getName()
                    );

            return ResponseEntity.ok(history);

        } catch (SecurityException e) {
            return ResponseEntity.status(403).build();
        } catch (NumberFormatException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @GetMapping("/{fileId}/privacy")
    public ResponseEntity<?> getPrivacySettings(
            @PathVariable String fileId,
            Principal principal) {
        if (principal == null) {
            return ResponseEntity.status(401).build();
        }
        try {
            Long parsedFileId = Long.valueOf(fileId);
            return ResponseEntity.ok(aiConsentService.getPrivacyStatus(parsedFileId, principal.getName()));
        } catch (SecurityException e) {
            return ResponseEntity.status(403).body("Access denied");
        } catch (NumberFormatException e) {
            return ResponseEntity.badRequest().body("Invalid file ID");
        } catch (RuntimeException e) {
            return ResponseEntity.status(404).body("File not found");
        }
    }

    @PutMapping("/{fileId}/privacy")
    public ResponseEntity<?> updatePrivacySettings(
            @PathVariable String fileId,
            @RequestBody PrivacyUpdateRequest request,
            Principal principal) {
        if (principal == null) {
            return ResponseEntity.status(401).build();
        }
        try {
            Long parsedFileId = Long.valueOf(fileId);
            return ResponseEntity.ok(aiConsentService.updatePrivacySettings(
                    parsedFileId,
                    principal.getName(),
                    request.aiPrivateMode(),
                    request.piiRedactionEnabled(),
                    request.grantConsent()
            ));
        } catch (SecurityException e) {
            return ResponseEntity.status(403).body("Access denied");
        } catch (NumberFormatException e) {
            return ResponseEntity.badRequest().body("Invalid file ID");
        } catch (RuntimeException e) {
            return ResponseEntity.status(404).body("File not found");
        }
    }
}