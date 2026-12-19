package com.cloudvault.service;

import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class FileCapabilityService {

    public enum PreviewCategory {
        IMAGE,
        PDF,
        TEXT,
        VIDEO,
        AUDIO,
        UNSUPPORTED
    }

    private static final Set<String> SAFE_IMAGE_TYPES = Set.of(
            "image/png", "image/jpeg", "image/jpg", "image/webp", "image/gif"
    );

    private static final Set<String> SAFE_VIDEO_TYPES = Set.of(
            "video/mp4", "video/webm"
    );

    private static final Map<String, String> SAFE_AUDIO_TYPES = Map.of(
            "audio/mpeg", "audio/mpeg",
            "audio/mp3", "audio/mpeg",
            "audio/wav", "audio/wav",
            "audio/x-wav", "audio/wav",
            "audio/wave", "audio/wav",
            "audio/ogg", "audio/ogg"
    );

    private static final Set<String> TEXT_MIME_TYPES = Set.of(
            "text/plain", "text/markdown", "text/csv", "text/tab-separated-values",
            "application/json", "application/xml", "text/xml",
            "text/html", "image/svg+xml", "application/xhtml+xml",
            "application/javascript", "text/javascript"
    );

    private static final Set<String> TEXT_EXTENSIONS = Set.of(
            "txt", "md", "markdown", "csv", "tsv", "json", "xml", "yaml", "yml",
            "log", "ini", "conf", "env", "properties",
            "java", "kt", "py", "js", "jsx", "ts", "tsx", "css", "scss",
            "html", "htm", "svg", "sql", "sh", "bash", "zsh", "c", "cpp", "h", "go", "rs"
    );

    private static final Set<String> NON_AI_TEXT_EXTENSIONS = Set.of(
            "html", "htm", "svg"
    );

    public static boolean isAiSupported(String contentType, String fileName) {
        String mime = normalizeMime(contentType);
        String ext = extractExtension(fileName);

        if ("application/pdf".equals(mime) || "pdf".equals(ext)) {
            return true;
        }
        if (SAFE_IMAGE_TYPES.contains(mime) || SAFE_VIDEO_TYPES.contains(mime) || SAFE_AUDIO_TYPES.containsKey(mime)) {
            return false;
        }
        if (mime.startsWith("image/") || mime.startsWith("video/") || mime.startsWith("audio/")) {
            return false;
        }
        if ("text/html".equals(mime) || "image/svg+xml".equals(mime) || NON_AI_TEXT_EXTENSIONS.contains(ext)) {
            return false;
        }
        if (mime.startsWith("text/") || "application/json".equals(mime) || "application/xml".equals(mime)) {
            return true;
        }
        return TEXT_EXTENSIONS.contains(ext) && !NON_AI_TEXT_EXTENSIONS.contains(ext);
    }

    public static PreviewCategory resolvePreviewCategory(String contentType, String fileName) {
        String mime = normalizeMime(contentType);
        String ext = extractExtension(fileName);

        if ("application/pdf".equals(mime) || "pdf".equals(ext)) {
            return PreviewCategory.PDF;
        }
        if (SAFE_IMAGE_TYPES.contains(mime)
                || Set.of("png", "jpg", "jpeg", "webp", "gif").contains(ext)) {
            return PreviewCategory.IMAGE;
        }
        if (SAFE_VIDEO_TYPES.contains(mime) || Set.of("mp4", "webm").contains(ext)) {
            return PreviewCategory.VIDEO;
        }
        if (SAFE_AUDIO_TYPES.containsKey(mime) || Set.of("mp3", "wav", "ogg").contains(ext)) {
            return PreviewCategory.AUDIO;
        }
        if (mime.startsWith("text/")
                || TEXT_MIME_TYPES.contains(mime)
                || TEXT_EXTENSIONS.contains(ext)) {
            return PreviewCategory.TEXT;
        }
        return PreviewCategory.UNSUPPORTED;
    }

    /**
     * Returns an explicitly allowlisted Content-Type safe for inline preview,
     * forcing active formats (HTML/SVG) to text/plain; charset=utf-8 to prevent XSS.
     */
    public static String resolveSafePreviewContentType(String contentType, String fileName) {
        PreviewCategory category = resolvePreviewCategory(contentType, fileName);
        String mime = normalizeMime(contentType);
        String ext = extractExtension(fileName);

        return switch (category) {
            case PDF -> "application/pdf";
            case IMAGE -> {
                if ("image/png".equals(mime) || "png".equals(ext)) yield "image/png";
                if ("image/webp".equals(mime) || "webp".equals(ext)) yield "image/webp";
                if ("image/gif".equals(mime) || "gif".equals(ext)) yield "image/gif";
                yield "image/jpeg";
            }
            case TEXT -> "text/plain; charset=utf-8";
            case VIDEO -> ("video/webm".equals(mime) || "webm".equals(ext)) ? "video/webm" : "video/mp4";
            case AUDIO -> {
                if (SAFE_AUDIO_TYPES.containsKey(mime)) yield SAFE_AUDIO_TYPES.get(mime);
                if ("wav".equals(ext)) yield "audio/wav";
                if ("ogg".equals(ext)) yield "audio/ogg";
                yield "audio/mpeg";
            }
            case UNSUPPORTED -> null;
        };
    }

    private static String normalizeMime(String contentType) {
        if (contentType == null) return "";
        int semi = contentType.indexOf(';');
        String base = semi >= 0 ? contentType.substring(0, semi) : contentType;
        return base.trim().toLowerCase(Locale.ROOT);
    }

    private static String extractExtension(String fileName) {
        if (fileName == null) return "";
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) return "";
        return fileName.substring(dot + 1).trim().toLowerCase(Locale.ROOT);
    }
}
