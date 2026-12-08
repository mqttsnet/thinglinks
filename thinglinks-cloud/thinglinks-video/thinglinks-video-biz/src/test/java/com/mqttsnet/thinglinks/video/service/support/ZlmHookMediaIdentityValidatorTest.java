package com.mqttsnet.thinglinks.video.service.support;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ZlmHookMediaIdentityValidatorTest {

    @Test
    void acceptsAsciiSafeNodesUpToTheFrozenTotalLengthAndParsesTenant() {
        String media = "n".repeat(252) + "@41";

        var identity = ZlmHookMediaIdentityValidator.require(media);

        assertEquals(media, identity.mediaIdentification());
        assertEquals(41L, identity.tenantId());
    }

    @Test
    void rejectsOversizeWhitespaceUnicodeAndNonCanonicalTenantSuffixes() {
        for (String invalid : List.of(
                "n".repeat(253) + "@41", "zlm main@41", "节点@41", "zlm@tenant-41",
                "zlm@０１", "zlm@0", "zlm@01", "zlm@@41",
                "zlm@9223372036854775808")) {
            assertThrows(IllegalArgumentException.class,
                    () -> ZlmHookMediaIdentityValidator.require(invalid), invalid);
        }
    }
}
