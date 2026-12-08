package com.mqttsnet.thinglinks.video.service.support;

import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Objects;

/** Derives and verifies per-node ZLM Hook tokens without exposing the raw API secret. */
@Component
public class ZlmHookTokenService {

    private static final String HMAC_SHA_256 = "HmacSHA256";
    private static final String SHA_256 = "SHA-256";
    private static final int SHA_256_BYTES = 32;
    private static final int SHA_256_HEX_CHARS = SHA_256_BYTES * 2;
    private static final char[] LOWER_HEX = "0123456789abcdef".toCharArray();

    private final ByteComparator byteComparator;

    public ZlmHookTokenService() {
        this(MessageDigest::isEqual);
    }

    ZlmHookTokenService(ByteComparator byteComparator) {
        this.byteComparator = Objects.requireNonNull(byteComparator, "byteComparator");
    }

    /** Returns lowercase hex(HMAC-SHA256(secret UTF-8, mediaIdentification UTF-8)). */
    public String deriveToken(String secret, String mediaIdentification) {
        String expectedSecret = requireText(secret, "secret");
        String expectedMedia = requireText(mediaIdentification, "mediaIdentification");
        try {
            Mac mac = Mac.getInstance(HMAC_SHA_256);
            mac.init(new SecretKeySpec(expectedSecret.getBytes(StandardCharsets.UTF_8), HMAC_SHA_256));
            return encodeLowerHex(mac.doFinal(expectedMedia.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException cryptoUnavailable) {
            throw new IllegalStateException("HmacSHA256 is unavailable", cryptoUnavailable);
        }
    }

    /** Derives the expected token, then compares decoded 32-byte values in constant time. */
    public boolean verify(String secret, String mediaIdentification, String presentedToken) {
        return matchesExpectedToken(deriveToken(secret, mediaIdentification), presentedToken);
    }

    /** Returns lowercase hex(SHA-256(canonical Hook token UTF-8)) for non-replayable storage. */
    public String deriveVerifier(String hookToken) {
        byte[] digest = hashCanonicalToken(hookToken);
        if (digest == null) {
            throw new IllegalArgumentException(
                    "hookToken must be 64 lowercase hexadecimal characters");
        }
        return encodeLowerHex(digest);
    }

    /** Hashes the presented token, then compares the two decoded 32-byte verifiers. */
    public boolean matchesVerifier(String expectedVerifier, String presentedToken) {
        byte[] expected = decodeCanonicalDigest(expectedVerifier);
        byte[] presented = hashCanonicalToken(presentedToken);
        return expected != null && presented != null && byteComparator.isEqual(expected, presented);
    }

    /**
     * Strictly decodes both lowercase 64-character tokens before invoking
     * {@link MessageDigest#isEqual(byte[], byte[])} through the configured comparator.
     */
    public boolean matchesExpectedToken(String expectedToken, String presentedToken) {
        byte[] expected = decodeCanonicalDigest(expectedToken);
        byte[] presented = decodeCanonicalDigest(presentedToken);
        return expected != null && presented != null && byteComparator.isEqual(expected, presented);
    }

    public boolean isCanonicalToken(String token) {
        return decodeCanonicalDigest(token) != null;
    }

    public boolean isCanonicalVerifier(String verifier) {
        return decodeCanonicalDigest(verifier) != null;
    }

    private static byte[] hashCanonicalToken(String token) {
        if (decodeCanonicalDigest(token) == null) {
            return null;
        }
        try {
            return MessageDigest.getInstance(SHA_256)
                    .digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException cryptoUnavailable) {
            throw new IllegalStateException("SHA-256 is unavailable", cryptoUnavailable);
        }
    }

    private static byte[] decodeCanonicalDigest(String token) {
        if (token == null || token.length() != SHA_256_HEX_CHARS) {
            return null;
        }
        byte[] decoded = new byte[SHA_256_BYTES];
        for (int index = 0; index < decoded.length; index++) {
            int high = lowerHexValue(token.charAt(index * 2));
            int low = lowerHexValue(token.charAt(index * 2 + 1));
            if (high < 0 || low < 0) {
                return null;
            }
            decoded[index] = (byte) ((high << 4) | low);
        }
        return decoded;
    }

    private static int lowerHexValue(char value) {
        if (value >= '0' && value <= '9') {
            return value - '0';
        }
        if (value >= 'a' && value <= 'f') {
            return value - 'a' + 10;
        }
        return -1;
    }

    private static String encodeLowerHex(byte[] bytes) {
        char[] encoded = new char[bytes.length * 2];
        for (int index = 0; index < bytes.length; index++) {
            int value = bytes[index] & 0xff;
            encoded[index * 2] = LOWER_HEX[value >>> 4];
            encoded[index * 2 + 1] = LOWER_HEX[value & 0x0f];
        }
        return new String(encoded);
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    @FunctionalInterface
    interface ByteComparator {
        boolean isEqual(byte[] expected, byte[] presented);
    }
}
