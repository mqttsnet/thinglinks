package com.mqttsnet.thinglinks.video.cache;

import com.mqttsnet.thinglinks.video.enumeration.hook.ZlmHookCredentialStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * Non-secret per-node Hook credential stored in one global persistent Redis Hash.
 * The raw ZLM API secret must never be added to this value.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ZlmHookCredentialCacheVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String mediaIdentification;

    private Long tenantId;

    private Long createdOrgId;

    /**
     * Lowercase hex SHA-256 verifier of the Hook token.
     *
     * <p>The query token itself is intentionally never persisted because possession of that
     * value is sufficient to replay a Hook request.</p>
     */
    @ToString.Exclude
    private String hookTokenVerifier;

    private ZlmHookCredentialStatus status;

    /** Epoch milliseconds. */
    private Long updatedAt;
}
