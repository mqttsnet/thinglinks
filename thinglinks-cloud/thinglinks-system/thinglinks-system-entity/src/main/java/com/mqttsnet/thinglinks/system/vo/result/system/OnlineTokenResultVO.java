package com.mqttsnet.thinglinks.system.vo.result.system;

import lombok.Data;

import java.time.LocalDateTime;

/** 在线设备。tokenValue 和旧页面使用的 value 均为管理操作标识。 */
@Data
public class OnlineTokenResultVO {
    private int index;
    private String tokenValue;
    private String deviceType;
    private long createTime;
    private LocalDateTime sessionTime;
    private String sessionStr;
    private LocalDateTime expireTime;
    private String expireStr;

    public String getValue() {
        return tokenValue;
    }

    public String getDevice() {
        return deviceType;
    }
}
