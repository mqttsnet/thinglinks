package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response;


import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.ErrorCodeEnum;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.SipMessageTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.MessageSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.MessageHandlerAbstract;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.MessageRequestProcessor;
import org.dom4j.Element;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.sip.RequestEvent;

import static com.mqttsnet.thinglinks.video.utils.gb28181.XmlUtil.getText;

/**
 * 命令类型： 请求动作的应答
 * 命令类型： 设备控制, 报警通知, 设备目录信息查询, 目录信息查询, 目录收到, 设备信息查询, 设备状态信息查询 ......
 */
@Component
public class ResponseMessageHandler extends MessageHandlerAbstract implements InitializingBean {

    private static final String DEVICE_CONTROL_CMD = "DeviceControl";
    private static final String RECORD_INFO_CMD = "RecordInfo";

    private final String messageType = SipMessageTypeEnum.RESPONSE.getValue();

    @Autowired
    private MessageRequestProcessor messageRequestProcessor;

    @Autowired
    private MessageSubscribe messageSubscribe;

    @Override
    public void afterPropertiesSet() throws Exception {
        messageRequestProcessor.addHandler(messageType, this);
    }

    @Override
    public void handForDevice(RequestEvent evt, VideoDeviceResultVO deviceInfo, Element element) {
        super.handForDevice(evt, deviceInfo, element);
        String cmd = text(element, "CmdType");
        if (!DEVICE_CONTROL_CMD.equals(cmd) && !RECORD_INFO_CMD.equals(cmd)) {
            handMessageEvent(deviceInfo, element, null);
        }
    }

    public void handMessageEvent(Element element, Object data) {
        handMessageEvent(null, element, data);
    }

    public void handMessageEvent(VideoDeviceResultVO deviceInfo, Element element, Object data) {
        String cmd = text(element, "CmdType");
        String sn = text(element, "SN");
        Long tenantId = ContextUtil.getTenantId();
        String deviceId = resolveDeviceId(deviceInfo, element);
        if (messageSubscribe.hasSubscribe(tenantId, deviceId, cmd, sn)) {
            String result = text(element, "Result");
            if (result == null || "OK".equalsIgnoreCase(result) || data != null) {
                messageSubscribe.complete(
                        tenantId, deviceId, cmd, sn,
                        ErrorCodeEnum.SUCCESS.getCode(), ErrorCodeEnum.SUCCESS.getMsg(), data);
            } else {
                messageSubscribe.complete(
                        tenantId, deviceId, cmd, sn,
                        ErrorCodeEnum.ERROR100.getCode(), ErrorCodeEnum.ERROR100.getMsg(), result);
            }
        }
    }

    /**
     * Completes a DeviceControl wait using the strict GB28181 result contract.
     * Only a non-blank {@code OK} result is successful.
     */
    public boolean completeDeviceControlResponse(VideoDeviceResultVO deviceInfo, Element element) {
        String cmd = text(element, "CmdType");
        if (!DEVICE_CONTROL_CMD.equals(cmd)) {
            return false;
        }
        Long tenantId = ContextUtil.getTenantId();
        String deviceId = resolveDeviceId(deviceInfo, element);
        String sn = text(element, "SN");
        if (!messageSubscribe.hasSubscribe(tenantId, deviceId, cmd, sn)) {
            return false;
        }
        String result = text(element, "Result");
        boolean successful = result != null && "OK".equalsIgnoreCase(result.trim());
        return messageSubscribe.complete(
                tenantId, deviceId, cmd, sn,
                successful ? ErrorCodeEnum.SUCCESS.getCode() : ErrorCodeEnum.ERROR100.getCode(),
                successful ? ErrorCodeEnum.SUCCESS.getMsg() : ErrorCodeEnum.ERROR100.getMsg(),
                result);
    }

    private String resolveDeviceId(VideoDeviceResultVO deviceInfo, Element element) {
        if (deviceInfo != null && deviceInfo.getDeviceIdentification() != null
                && !deviceInfo.getDeviceIdentification().isBlank()) {
            return deviceInfo.getDeviceIdentification();
        }
        return text(element, "DeviceID");
    }

    private String text(Element element, String name) {
        return element == null ? null : getText(element, name);
    }
}
