package com.mqttsnet.thinglinks.common.ws;

/**
 * Immutable identity captured from gateway-authenticated WebSocket handshake headers.
 *
 * <p>The snapshot deliberately contains only database-routing and audit identity. Security
 * credentials such as tokens must remain request-scoped and must never be retained by a
 * long-lived WebSocket session.
 *
 * @param tenantId  tenant database identifier
 * @param companyId organization identifier carried through for write-side auditing only;
 *                  it never gates behaviour, so any value the gateway sends is accepted as-is
 * @param deptId    optional department identifier
 * @param userId    authenticated user identifier
 */
public record WebSocketIdentitySnapshot(Long tenantId, Long companyId, Long deptId, Long userId) {

    public WebSocketIdentitySnapshot {
        requirePositive(tenantId, "tenantId");
        if (deptId != null) {
            requirePositive(deptId, "deptId");
        }
        requirePositive(userId, "userId");
    }

    private static void requirePositive(Long value, String fieldName) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
    }
}
