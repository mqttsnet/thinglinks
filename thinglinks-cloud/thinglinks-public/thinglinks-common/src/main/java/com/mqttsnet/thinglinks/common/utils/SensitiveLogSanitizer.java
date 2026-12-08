package com.mqttsnet.thinglinks.common.utils;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sanitizes untrusted exception and remote-response text before it is written to logs.
 */
public final class SensitiveLogSanitizer {

    private static final int MAX_MESSAGE_LENGTH = 160;

    private static final String SENSITIVE_KEY =
            "(?:password|passwd|auth[_-]?secret|secret|"
                    + "(?:expected)?hook[_-]?token(?:verifier)?|publish[_-]?token|token|authorization)";

    private static final Pattern BEARER_AUTHORIZATION = Pattern.compile(
            "(?i)(\\bauthorization\\b\\s*[\\\"']?\\s*[:=]\\s*)"
                    + "[\\\"']?\\s*bearer\\s+[^\\s,;}\\]\\\"']+[\\\"']?");

    private static final Pattern SENSITIVE_VALUE = Pattern.compile(
            "(?i)(\\b" + SENSITIVE_KEY + "\\b\\s*[\\\"']?\\s*[:=]\\s*)"
                    + "(?:\\\"([^\\\"]*)\\\"|'([^']*)'|([^\\s,;}\\]]+))");

    private SensitiveLogSanitizer() {
    }

    /**
     * Replaces credential values and control characters, then bounds the result for logs.
     *
     * @param message untrusted error or response text
     * @return a single-line value no longer than 160 characters
     */
    public static String sanitize(String message) {
        if (message == null || message.isBlank()) {
            return "";
        }
        String normalized = replaceControlCharacters(message);
        String withoutBearer = BEARER_AUTHORIZATION.matcher(normalized).replaceAll("$1***");
        String masked = maskSensitiveValues(withoutBearer);
        return masked.length() <= MAX_MESSAGE_LENGTH
                ? masked
                : masked.substring(0, MAX_MESSAGE_LENGTH);
    }

    private static String replaceControlCharacters(String message) {
        StringBuilder normalized = new StringBuilder(message.length());
        message.chars().forEach(character -> normalized.append(
                Character.isISOControl(character) ? ' ' : (char) character));
        return normalized.toString();
    }

    private static String maskSensitiveValues(String message) {
        Matcher matcher = SENSITIVE_VALUE.matcher(message);
        StringBuilder masked = new StringBuilder(message.length());
        while (matcher.find()) {
            String replacement;
            if (matcher.group(2) != null) {
                replacement = matcher.group(1) + "\"***\"";
            } else if (matcher.group(3) != null) {
                replacement = matcher.group(1) + "'***'";
            } else {
                replacement = matcher.group(1) + "***";
            }
            matcher.appendReplacement(masked, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(masked);
        return masked.toString();
    }
}
