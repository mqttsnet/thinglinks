package com.mqttsnet.thinglinks.card.service.anytenant.impl;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.card.vo.param.CardSimOpenApiParam;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CardLookupCompatibilityTest {
    private final CardSimOpenAnyTenantServiceImpl service = new CardSimOpenAnyTenantServiceImpl(null, null, null);

    @Test
    void legacySuffixAndBlankAlternateIdPreserveLookup() {
        var input = new CardSimOpenApiParam();
        input.setCardNumber(" ");
        input.setIccid("12345678901234567890_legacy-suffix");
        var normalized = service.cardIsExist(input);
        assertNull(normalized.getCardNumber());
        assertEquals("12345678901234567890", normalized.getIccid());
    }

    @Test
    void publicEntryRejectsMissingIdentifierBeforeCarrierLookup() {
        var input = new CardSimOpenApiParam();
        input.setCardNumber("_".repeat(22));
        assertThrows(BizException.class, () -> service.simBasicInfo(input));
    }
}
