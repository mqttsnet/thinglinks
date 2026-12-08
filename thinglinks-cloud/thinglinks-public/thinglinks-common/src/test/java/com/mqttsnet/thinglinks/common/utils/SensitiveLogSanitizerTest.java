package com.mqttsnet.thinglinks.common.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SensitiveLogSanitizerTest {

    @Test
    void masksSupportedCredentialNamesInQuotedJsonAndPlainKeyValueText() {
        String message = "{\"password\":\"password-value\",\"passwd\":'passwd-value',"
                + "\"authSecret\":\"auth-value\",\"secret\":\"secret-value\","
                + "\"token\":\"token-value\",\"authorization\":\"Basic basic-value\"} "
                + "password=plain-password passwd:plain-passwd authSecret = plain-auth "
                + "secret=plain-secret token:plain-token authorization=plain-authorization";

        String sanitized = SensitiveLogSanitizer.sanitize(message);

        assertFalse(sanitized.contains("password-value"));
        assertFalse(sanitized.contains("passwd-value"));
        assertFalse(sanitized.contains("auth-value"));
        assertFalse(sanitized.contains("secret-value"));
        assertFalse(sanitized.contains("token-value"));
        assertFalse(sanitized.contains("basic-value"));
        assertFalse(sanitized.contains("plain-password"));
        assertFalse(sanitized.contains("plain-passwd"));
        assertFalse(sanitized.contains("plain-auth"));
        assertFalse(sanitized.contains("plain-secret"));
        assertFalse(sanitized.contains("plain-token"));
        assertFalse(sanitized.contains("plain-authorization"));
        assertTrue(sanitized.contains("***"));
    }

    @Test
    void masksBearerAuthorizationHeaderIncludingTokenWithPunctuation() {
        String sanitized = SensitiveLogSanitizer.sanitize(
                "upstream failed; Authorization: Bearer eyJhbGci.abc-123_def+/=; retry=false");

        assertFalse(sanitized.contains("Bearer"));
        assertFalse(sanitized.contains("eyJhbGci"));
        assertTrue(sanitized.contains("Authorization: ***"));
        assertTrue(sanitized.contains("retry=false"));
    }

    @Test
    void replacesAllControlCharactersAndTruncatesAtOneHundredSixtyCharacters() {
        String sanitized = SensitiveLogSanitizer.sanitize(
                "before\u0000\u0007\t\n\r\u001bafter " + "x".repeat(300));

        assertEquals(160, sanitized.length());
        assertFalse(sanitized.chars().anyMatch(Character::isISOControl));
        assertTrue(sanitized.startsWith("before      after"));
    }

    @Test
    void nullAndBlankMessagesProduceAnEmptySafeValue() {
        assertEquals("", SensitiveLogSanitizer.sanitize(null));
        assertEquals("", SensitiveLogSanitizer.sanitize(" \t\n "));
    }

    @Test
    void masksHookTokenCamelCaseAndVerifierFieldNames() {
        String sanitized = SensitiveLogSanitizer.sanitize(
                "hookToken=replay-me expectedHookToken:'old-replay' "
                        + "hookTokenVerifier=stored-verifier hook_token=snake-replay "
                        + "publishToken=publish-replay publish_token=snake-publish-replay");

        assertFalse(sanitized.contains("replay-me"));
        assertFalse(sanitized.contains("old-replay"));
        assertFalse(sanitized.contains("stored-verifier"));
        assertFalse(sanitized.contains("snake-replay"));
        assertFalse(sanitized.contains("publish-replay"));
        assertFalse(sanitized.contains("snake-publish-replay"));
        assertEquals(6, sanitized.split("\\*\\*\\*", -1).length - 1);
    }
}
