package com.mqttsnet.thinglinks.video.dto.gb28181.cache;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/** Short-lived transaction and registration outcome data for one platform REGISTER flow. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PlatformRegisterRuntimeCache implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long platformId;
    private String callId;
    private String fromTag;
    private Long cseq;
    private boolean authorizationRetried;
    private RegistrationState state;
    private Long nextRetryAt;
    private Integer requestedExpires;
    private Long registeredAt;
    private Long expiresAt;
    private Integer effectiveExpires;
    private String remoteIp;
    private Integer remotePort;

    public enum RegistrationState {
        PENDING,
        REGISTERED,
        RETRY_WAIT
    }
}
