package com.cloudvault.service;

import org.springframework.stereotype.Service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight, deterministic PII masker applied before external LLM inference.
 * Automated redaction reduces privacy exposure but cannot guarantee complete anonymization.
 */
@Service
public class PiiRedactionService {

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b");

    private static final Pattern PHONE_PATTERN =
            Pattern.compile("(?:\\+?\\d{1,3}[\\s.-]?)?(?:\\(\\d{2,4}\\)|\\d{2,4})[\\s.-]?\\d{3,4}[\\s.-]?\\d{4}\\b");

    private static final Pattern SSN_PATTERN =
            Pattern.compile("\\b\\d{3}-\\d{2}-\\d{4}\\b");

    private static final Pattern AADHAAR_PATTERN =
            Pattern.compile("\\b\\d{4}[\\s-]\\d{4}[\\s-]\\d{4}\\b");

    private static final Pattern PAN_PATTERN =
            Pattern.compile("\\b[A-Z]{5}\\d{4}[A-Z]\\b");

    private static final Pattern LABELED_GOV_ID_PATTERN =
            Pattern.compile("(?i)\\b(passport|ssn|sin|aadhaar|pan|tax\\s*id|national\\s*id|driver'?s?\\s*license)\\s*[:#-]?\\s*[A-Z0-9-]{5,18}\\b");

    private static final Pattern CARD_CANDIDATE_PATTERN =
            Pattern.compile("\\b(?:\\d[ -]*?){13,19}\\b");

    private static final Pattern SECRET_PATTERN =
            Pattern.compile("(?i)\\b(sk-[A-Za-z0-9_-]{16,}|gsk_[A-Za-z0-9_-]{16,}|Bearer\\s+[A-Za-z0-9._-]{20,})\\b");

    public String redact(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }

        String out = SECRET_PATTERN.matcher(text).replaceAll("[REDACTED_SECRET]");
        out = EMAIL_PATTERN.matcher(out).replaceAll("[REDACTED_EMAIL]");
        out = SSN_PATTERN.matcher(out).replaceAll("[REDACTED_GOV_ID]");
        out = PAN_PATTERN.matcher(out).replaceAll("[REDACTED_GOV_ID]");
        out = LABELED_GOV_ID_PATTERN.matcher(out).replaceAll("$1: [REDACTED_GOV_ID]");
        out = redactPaymentCards(out);
        out = AADHAAR_PATTERN.matcher(out).replaceAll("[REDACTED_GOV_ID]");
        out = PHONE_PATTERN.matcher(out).replaceAll("[REDACTED_PHONE]");
        return out;
    }

    private String redactPaymentCards(String input) {
        Matcher m = CARD_CANDIDATE_PATTERN.matcher(input);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String candidate = m.group();
            String digits = candidate.replaceAll("\\D", "");
            if (digits.length() >= 13 && digits.length() <= 19 && passesLuhn(digits)) {
                m.appendReplacement(sb, "[REDACTED_CARD]");
            } else {
                m.appendReplacement(sb, Matcher.quoteReplacement(candidate));
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private boolean passesLuhn(String digits) {
        int sum = 0;
        boolean alternate = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int n = digits.charAt(i) - '0';
            if (alternate) {
                n *= 2;
                if (n > 9) n -= 9;
            }
            sum += n;
            alternate = !alternate;
        }
        return sum % 10 == 0;
    }
}
