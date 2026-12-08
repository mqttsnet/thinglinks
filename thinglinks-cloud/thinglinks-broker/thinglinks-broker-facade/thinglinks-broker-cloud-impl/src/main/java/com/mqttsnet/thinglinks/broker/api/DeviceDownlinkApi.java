package com.mqttsnet.thinglinks.broker.api;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.vo.query.DownlinkCommand;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.http.MediaType;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * 设备下行派发 ── 开放接口 HTTP Interface 客户端(cloud 部署)。对标 {@link MqttBrokerOpenInnerApi}。
 *
 * @author mqttsnet
 */
@HttpExchange("/inner/deviceDownlinkOpen")
public interface DeviceDownlinkApi {

    /**
     * 设备下行派发。
     *
     * @param command 协议无关下行命令
     * @return {@link R} 投递结果
     */
    @Operation(summary = "设备下行派发", description = "按协议类型分流下发到设备(MQTT / WebSocket / …)")
    @PostExchange(url = "/dispatch", contentType = MediaType.APPLICATION_JSON_VALUE)
    R<?> dispatch(@RequestBody DownlinkCommand command);
}
