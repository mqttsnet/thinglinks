package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message;


import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.SIPRequestProcessorParent;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.query.cmd.CatalogQueryMessageHandler;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import lombok.extern.slf4j.Slf4j;
import org.dom4j.Element;

import javax.sip.InvalidArgumentException;
import javax.sip.RequestEvent;
import javax.sip.SipException;
import javax.sip.message.Response;
import java.text.ParseException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static com.mqttsnet.thinglinks.video.utils.gb28181.XmlUtil.getText;

@Slf4j
public abstract class MessageHandlerAbstract extends SIPRequestProcessorParent implements IMessageHandler {

    public Map<String, IMessageHandler> messageHandlerMap = new ConcurrentHashMap<>();

    public void addHandler(String cmdType, IMessageHandler messageHandler) {
        messageHandlerMap.put(cmdType, messageHandler);
    }

    @Override
    public void handForDevice(RequestEvent evt, VideoDeviceResultVO deviceInfo, Element element) {
        String cmd = getText(element, "CmdType");
        if (cmd == null) {
            try {
                responseAck((SIPRequest) evt.getRequest(), Response.OK);
            } catch (SipException | InvalidArgumentException | ParseException e) {
                log.error("[命令发送失败] 回复200 OK: {}", e.getMessage());
            }
            return;
        }
        IMessageHandler messageHandler = messageHandlerMap.get(cmd);

        if (messageHandler != null) {
            //两个国标平台互相级联时由于上一步判断导致本该在平台处理的消息 放到了设备的处理逻辑
            //所以对目录查询单独做了校验
            if (messageHandler instanceof CatalogQueryMessageHandler) {
                return;
            }
            messageHandler.handForDevice(evt, deviceInfo, element);
            return;
        }
        // 静默丢弃会让「设备明明回了消息、平台却毫无反应」变得无从排查：
        // 上层只看得到一行 [SIP IN]，之后什么都没有。
        log.warn("[MESSAGE 无对应 CmdType 处理器] cmdType={}, handler={}, 已注册={}",
                cmd, getClass().getSimpleName(), messageHandlerMap.keySet());
    }

    @Override
    public void handForPlatform(RequestEvent evt, VideoPlatformInfo parentPlatform, Element element) {
        String cmd = getText(element, "CmdType");
        IMessageHandler messageHandler = messageHandlerMap.get(cmd);
        if (messageHandler != null) {
            messageHandler.handForPlatform(evt, parentPlatform, element);
            return;
        }
        log.warn("[MESSAGE 无对应 CmdType 处理器(上级平台)] cmdType={}, handler={}, 已注册={}",
                cmd, getClass().getSimpleName(), messageHandlerMap.keySet());
    }
}
