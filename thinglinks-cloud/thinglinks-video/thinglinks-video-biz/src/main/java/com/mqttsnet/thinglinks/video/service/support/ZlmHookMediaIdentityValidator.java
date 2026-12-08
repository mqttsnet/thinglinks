package com.mqttsnet.thinglinks.video.service.support;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Strict, allocation-bounded parser for the globally indexed ZLM media identity. */
public final class ZlmHookMediaIdentityValidator {

    public static final int MAX_MEDIA_IDENTIFICATION_LENGTH = 255;

    private static final Pattern MEDIA_SERVER_ID_PATTERN = Pattern.compile(
            "([A-Za-z0-9][A-Za-z0-9._:-]*)@([1-9][0-9]*)");

    private ZlmHookMediaIdentityValidator() {
    }

    /**
     * Requires {@code ASCII-safe-node@canonical-positive-long-tenant}.
     * The O(1) String length gate intentionally runs before regex work.
     */
    public static MediaIdentity require(String mediaIdentification) {
        if (mediaIdentification == null || mediaIdentification.length() == 0
                || mediaIdentification.length() > MAX_MEDIA_IDENTIFICATION_LENGTH) {
            throw new IllegalArgumentException("invalid mediaIdentification");
        }
        Matcher matcher = MEDIA_SERVER_ID_PATTERN.matcher(mediaIdentification);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("invalid mediaIdentification");
        }
        try {
            long tenantId = Long.parseLong(matcher.group(2));
            if (tenantId <= 0L) {
                throw new IllegalArgumentException("invalid mediaIdentification tenant suffix");
            }
            return new MediaIdentity(mediaIdentification, tenantId);
        } catch (NumberFormatException invalidTenant) {
            throw new IllegalArgumentException(
                    "invalid mediaIdentification tenant suffix", invalidTenant);
        }
    }

    public record MediaIdentity(String mediaIdentification, long tenantId) {
    }
}
