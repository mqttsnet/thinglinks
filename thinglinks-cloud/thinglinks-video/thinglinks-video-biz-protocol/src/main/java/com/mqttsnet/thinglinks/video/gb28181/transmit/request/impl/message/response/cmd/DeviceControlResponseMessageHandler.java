package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response.cmd;

import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.enumeration.device.DeviceControlTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.DeviceControlEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.source.DeviceControlExecutedEventSource;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.SIPRequestProcessorParent;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.IMessageHandler;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response.ResponseMessageHandler;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import lombok.extern.slf4j.Slf4j;
import org.dom4j.Element;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.sip.RequestEvent;
import javax.sip.message.Response;

import static com.mqttsnet.thinglinks.video.utils.gb28181.XmlUtil.getText;

/** Handles device-control MESSAGE responses and publishes the completed result event. */
@Slf4j
@Component
public class DeviceControlResponseMessageHandler extends SIPRequestProcessorParent
        implements InitializingBean, IMessageHandler {

    private static final String CMD_TYPE = "DeviceControl";

    @Autowired
    private ResponseMessageHandler responseMessageHandler;

    @Autowired
    private DeviceControlEventPublisher deviceControlEventPublisher;

    @Override
    public void afterPropertiesSet() {
        responseMessageHandler.addHandler(CMD_TYPE, this);
    }

    @Override
    public void handForDevice(RequestEvent evt, VideoDeviceResultVO deviceInfo, Element element) {
        acknowledge(evt, deviceInfo);
        responseMessageHandler.completeDeviceControlResponse(deviceInfo, element);
        try {
            DeviceControlTypeEnum controlType = element == null
                    ? null : DeviceControlTypeEnum.typeOf(element);
            String controlTypeValue = controlType == null ? null : controlType.getValue();
            String deviceIdentification = deviceInfo == null
                    ? text(element, "DeviceID") : deviceInfo.getDeviceIdentification();
            deviceControlEventPublisher.publishDeviceControlExecutedEvent(
                    DeviceControlExecutedEventSource.builder()
                            .deviceIdentification(deviceIdentification)
                            .channelIdentification(text(element, "DeviceID"))
                            .controlType(controlTypeValue)
                            .controlValue(controlTypeValue == null ? null : text(element, controlTypeValue))
                            .result(text(element, "Result"))
                            .build());
        } catch (Exception failure) {
            log.warn("[DeviceControl应答] 事件发布失败: deviceIdentification={}, reason={}",
                    deviceInfo == null ? "" : deviceInfo.getDeviceIdentification(),
                    SensitiveLogSanitizer.sanitize(failure.getMessage()));
        }
    }

    @Override
    public void handForPlatform(RequestEvent evt, VideoPlatformInfo parentPlatform, Element element) {
        acknowledge(evt, null);
    }

    private void acknowledge(RequestEvent evt, VideoDeviceResultVO deviceInfo) {
        try {
            SIPRequest request = evt == null ? null : (SIPRequest) evt.getRequest();
            responseAck(request, Response.OK);
        } catch (Exception failure) {
            log.warn("[DeviceControl应答] 回复200失败: deviceIdentification={}, reason={}",
                    deviceInfo == null ? "" : deviceInfo.getDeviceIdentification(),
                    SensitiveLogSanitizer.sanitize(failure.getMessage()));
        }
    }

    private String text(Element element, String name) {
        return element == null ? null : getText(element, name);
    }
}
