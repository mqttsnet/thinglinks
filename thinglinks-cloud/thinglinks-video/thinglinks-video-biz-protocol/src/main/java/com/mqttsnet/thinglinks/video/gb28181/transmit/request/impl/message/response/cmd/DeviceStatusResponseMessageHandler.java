package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response.cmd;

import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.CmdTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.SIPRequestProcessorParent;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.IMessageHandler;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response.ResponseMessageHandler;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.utils.gb28181.XmlUtil;
import com.mqttsnet.thinglinks.video.vo.update.device.VideoDeviceUpdateVO;
import gov.nist.javax.sip.message.SIPRequest;
import lombok.extern.slf4j.Slf4j;
import org.dom4j.Element;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.sip.InvalidArgumentException;
import javax.sip.RequestEvent;
import javax.sip.SipException;
import javax.sip.message.Response;
import java.text.ParseException;
import com.mqttsnet.thinglinks.video.utils.clock.VideoStatusEventClock;

@Slf4j
@Component
public class DeviceStatusResponseMessageHandler extends SIPRequestProcessorParent implements InitializingBean, IMessageHandler {

    private final String cmdType = CmdTypeEnum.DEVICE_STATUS.getValue();

    @Autowired
    private ResponseMessageHandler responseMessageHandler;

    @Autowired
    private VideoDeviceService videoDeviceService;

    @Override
    public void afterPropertiesSet() throws Exception {
        responseMessageHandler.addHandler(cmdType, this);
    }

    /**
     * 处理设备对 DeviceStatus 查询的应答。
     *
     * <p>在线判定遵循一条原则：<strong>设备能应答这条查询，本身就是它活着的证据</strong>。
     * 因此只有明确回 {@code OFFLINE} 才判离线，字段缺失或取值非标准一律视为在线，
     * 与 Keepalive 对 {@code Status} 的处理保持一致。
     *
     * <p>反过来按"等于 {@code ONLINE} 才算在线"来判会很危险：只要设备的
     * {@code <Online>} 字段拼写不同、大小写不同或干脆没带，一台正在推流的设备就会被
     * 判成离线，随后点播被"设备离线"挡下——而设备侧一切正常，排查时极难往这里想。
     *
     * <p>状态经 {@code updateDeviceLiveness} 的 HLC CAS 落库，与心跳、注册在同一条
     * 事件时间线上定序，不会因为应答到达得晚而盖掉更新的状态。
     */
    @Override
    public void handForDevice(RequestEvent evt, VideoDeviceResultVO deviceInfoResultDTO, Element element) {
        log.info("接收到DeviceStatus应答消息");
        // 检查设备是否存在， 不存在则不回复
        if (deviceInfoResultDTO == null) {
            return;
        }
        // 回复200 OK
        try {
            responseAck((SIPRequest) evt.getRequest(), Response.OK);
        } catch (SipException | InvalidArgumentException | ParseException e) {
            log.error("[命令发送失败] 国标级联 设备状态应答回复200OK: {}", e.getMessage());
        }
        // 解析在线状态
        String onlineText = XmlUtil.getText(element, "Online");
        String statusText = XmlUtil.getText(element, "Status");
        String reason = XmlUtil.getText(element, "Reason");

        log.info("[设备状态] 设备: {}, Online={}, Status={}, Reason={}",
                deviceInfoResultDTO.getDeviceIdentification(), onlineText, statusText, reason);

        // 回写设备在线状态到 DB。设备能应答这条查询本身就是它活着的证据,
        // 因此只有明确回 OFFLINE 才判离线;字段缺失或取值非标准一律视为在线,
        // 与 Keepalive 对 Status 的处理保持一致(否则一个字段拼写差异就能把在线设备刷成离线)。
        try {
            boolean isOnline = !"OFFLINE".equalsIgnoreCase(onlineText);
            videoDeviceService.updateDeviceLiveness(
                    deviceInfoResultDTO.getDeviceIdentification(), null, isOnline,
                    VideoStatusEventClock.next());
        } catch (Exception e) {
            log.warn("[设备状态] 回写失败: {}", e.getMessage());
        }

        responseMessageHandler.handMessageEvent(element, onlineText);
    }

    @Override
    public void handForPlatform(RequestEvent evt, VideoPlatformInfo parentPlatform, Element rootElement) {


    }
}
