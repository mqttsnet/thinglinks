package com.mqttsnet.thinglinks.video.dto.gb28181.subscribe;

import java.util.Arrays;

/**
 * 平台发往设备的订阅逻辑事件。
 *
 * <p>这里只定义业务语义；SIP {@code Event} Header 的协议映射由协议层负责，
 * 例如移动位置的逻辑事件不能在这里硬编码成 {@code presence}。</p>
 */
public enum DeviceSubscribeEventType {

    CATALOG("Catalog"),
    ALARM("Alarm"),
    MOBILE_POSITION("MobilePosition"),
    RECORD_STATUS("RecordStatus");

    private final String logicalValue;

    DeviceSubscribeEventType(String logicalValue) {
        this.logicalValue = logicalValue;
    }

    public String getLogicalValue() {
        return logicalValue;
    }

    /**
     * 严格按冻结的逻辑值解析，避免大小写折叠或 SIP Header 别名进入缓存键空间。
     */
    public static DeviceSubscribeEventType fromLogicalValue(String logicalValue) {
        return Arrays.stream(values())
                .filter(candidate -> candidate.logicalValue.equals(logicalValue))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "unsupported device subscribe event type: " + logicalValue));
    }
}
