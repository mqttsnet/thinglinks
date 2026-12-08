package com.mqttsnet.thinglinks.video.dto.gb28181.cascade;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/** Immutable identity snapshot correlating one superior RecordInfo query to a device SN. */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class CascadeRecordQuery implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String queryId;
    private long tenantId;
    private Long createdOrgId;
    private String downstreamSn;
    private Long upstreamPlatformId;
    private String upstreamPlatformGbId;
    private String initialRegisteredPeerIp;
    private String upstreamSn;
    private String exposedChannelId;
    private String downstreamDeviceId;
    private String downstreamChannelId;
    private Long relationId;
    private Long relationDeviceChannelId;
    private String localSipId;
    private String localSipHost;
    private int localSipPort;
    private String localSipDomain;
    private String localSipTransport;
    private String upstreamGbVersion;
    private String upstreamServerIp;
    private int upstreamServerPort;
    private String upstreamTransport;
    private long createdAtEpochMillis;
    private long expiresAtEpochMillis;
}
