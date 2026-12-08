package com.mqttsnet.thinglinks.video.dto.gb28181.cache;

import java.io.Serial;
import java.io.Serializable;

/**
 * Immutable tenant and organization identity captured when a SIP transaction is sent.
 *
 * @param tenantId    tenant that owns the transaction
 * @param createdOrgId organization that owns the transaction
 */
public record SipSubscribeOwnerContext(Long tenantId, Long createdOrgId) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public SipSubscribeOwnerContext {
        requirePositive(tenantId, "tenantId");
    }

    private static void requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
