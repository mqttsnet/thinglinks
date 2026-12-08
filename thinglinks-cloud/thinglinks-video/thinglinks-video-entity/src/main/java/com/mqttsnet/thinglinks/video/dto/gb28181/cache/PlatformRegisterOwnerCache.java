package com.mqttsnet.thinglinks.video.dto.gb28181.cache;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/** Stable owner and upstream target data for one platform REGISTER flow. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PlatformRegisterOwnerCache implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long platformId;
    private Long tenantId;
    private Long createdOrgId;
    private String serverGbId;
    private String serverGbDomain;
    private String serverIp;
    private Integer serverPort;
    private String deviceGbId;
    private String transport;
    private String sipIp;
    private Integer sipPort;
    private Integer expires;
    private Integer registerExpires;
}
