package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message;

import cn.hutool.core.util.IdUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.config.UserSetting;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.dto.gb28181.event.DeviceNotFoundEvent;
import com.mqttsnet.thinglinks.video.dto.gb28181.sip.SsrcTransaction;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.SipCommandTypeEnum;

import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformRegisterService;
import com.mqttsnet.thinglinks.video.manager.stream.SipInviteSessionManager;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.observer.SIPProcessorObserver;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.ISIPRequestProcessor;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.SIPRequestProcessorParent;
import com.mqttsnet.thinglinks.video.utils.gb28181.SipUtils;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import gov.nist.javax.sip.message.SIPRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dom4j.DocumentException;
import org.dom4j.Element;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.sip.InvalidArgumentException;
import javax.sip.RequestEvent;
import javax.sip.SipException;
import javax.sip.header.CSeqHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.header.ContentLengthHeader;
import javax.sip.message.Response;
import java.text.ParseException;
import java.net.InetAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Description:
 * message 请求消息处理
 *
 * @author Sun ShiHuan
 * @version 1.0.0
 * @since 2025/5/25
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MessageRequestProcessor extends SIPRequestProcessorParent implements InitializingBean, ISIPRequestProcessor {

    private static final Map<String, IMessageHandler> MESSAGE_HANDLER_MAP = new ConcurrentHashMap<>();
    public final String method = SipCommandTypeEnum.MESSAGE.getValue();
    private final SIPProcessorObserver sipProcessorObserver;

    private final SipSubscribe sipSubscribe;

    private final SipInviteSessionManager sessionManager;

    private final VideoCacheDataHelper videoCacheDataHelper;

    @Autowired
    private VideoPlatformService videoPlatformService;

    @Autowired
    private PlatformRegisterService platformRegisterService;

    @Autowired
    private UserSetting userSetting;

    @Override
    public void afterPropertiesSet() throws Exception {
        // 添加消息处理的订阅
        sipProcessorObserver.addRequestProcessor(method, this);
    }

    public void addHandler(String name, IMessageHandler handler) {
        MESSAGE_HANDLER_MAP.put(name, handler);
    }

    @Override
    public void process(RequestEvent evt) {
        // 走 ContextUtil：同时写入 ThreadLocal 与 MDC，链路 id 才能随出站调用透传
        ContextUtil.setLogTraceId(IdUtil.fastSimpleUUID());
        SIPRequest sipRequest = (SIPRequest) evt.getRequest();
        if (rejectInvalidMessageBodySize(sipRequest)) {
            return;
        }
        try {
            handlerTenantId(sipRequest);
        } catch (RuntimeException tenantRouteFailure) {
            // A missing/legacy organization cache or Redis failure is an authorization boundary:
            // stop before any device/platform lookup and still finish the SIP transaction.
            log.warn("[SIP租户路由失败并拒绝] method={}, error={}", method,
                    SensitiveLogSanitizer.sanitize(tenantRouteFailure.getMessage()));
            try {
                responseAck(sipRequest, Response.SERVICE_UNAVAILABLE,
                        "SIP tenant routing unavailable");
            } catch (SipException | InvalidArgumentException | ParseException responseFailure) {
                log.warn("[SIP租户路由拒绝应答失败] method={}, error={}", method,
                        SensitiveLogSanitizer.sanitize(responseFailure.getMessage()));
            }
            return;
        }
        String deviceIdentification = SipUtils.getUserIdFromFromHeader(evt.getRequest());
        CallIdHeader callIdHeader = sipRequest.getCallIdHeader();
        CSeqHeader cSeqHeader = sipRequest.getCSeqHeader();
        // 入站报文可能带鉴权头、设备口令和业务 XML；只记录事务元数据，绝不序列化 request/body/headers。
        log.info("[SIP IN] method={}, from={}, callId={}, cseq={}",
                method, deviceIdentification, callIdHeader.getCallId(), cSeqHeader.getSeqNumber());

        // 先从会话内查找
        SsrcTransaction ssrcTransaction = sessionManager.getSsrcTransactionByCallId(deviceIdentification, callIdHeader.getCallId());
        // 兼容海康 媒体通知 消息from字段不是设备ID的问题
        if (ssrcTransaction != null) {
            deviceIdentification = ssrcTransaction.getDeviceIdentification();
        }
        SIPRequest request = (SIPRequest) evt.getRequest();
        // 先按设备查；设备不存在时才按已注册上级平台查，避免同编号记录改变历史设备路由。
        VideoDeviceResultVO deviceInfo = BeanPlusUtil.toBeanIgnoreError(videoCacheDataHelper.getDeviceInfo(deviceIdentification), VideoDeviceResultVO.class);
        VideoPlatform platform = deviceInfo == null
                ? videoPlatformService.getByServerGbId(deviceIdentification)
                : null;

        try {
            if (deviceInfo == null && platform == null) {
                // 不存在则回复404
                responseAck(request, Response.NOT_FOUND, "device:" + deviceIdentification + " not found");
                log.warn("[SIP发送方未找到] identification: {}, callId: {}",
                        deviceIdentification, callIdHeader.getCallId());
                String subscribeKey = callIdHeader.getCallId() + cSeqHeader.getSeqNumber();
                if (sipSubscribe.hasSubscribe(subscribeKey)) {
                    DeviceNotFoundEvent deviceNotFoundEvent = new DeviceNotFoundEvent(callIdHeader.getCallId());
                    SipSubscribe.EventResult eventResult = new SipSubscribe.EventResult(deviceNotFoundEvent);
                    sipSubscribe.complete(subscribeKey, eventResult);
                }
            } else if (platform != null && !platformRegisterService.isRegisteredPeer(
                    platform.getId(), peerIp(request))) {
                responseAck(request, Response.FORBIDDEN, "superior platform is not registered");
                log.warn("[未注册或来源不匹配的上级平台拒绝] serverGbId={}, platformId={}",
                        platform.getServerGbId(), platform.getId());
            } else {
                Element rootElement;
                try {
                    rootElement = deviceInfo == null
                            ? getRootElement(evt)
                            : getRootElement(evt, deviceInfo.getProtocolConfig());
                } catch (IllegalArgumentException invalidCharset) {
                    log.warn("处理MESSAGE请求 设备字符集配置无效: {}",
                            SensitiveLogSanitizer.sanitize(invalidCharset.getMessage()));
                    responseAck(request, Response.BAD_REQUEST, "Unsupported GB28181 charset");
                    return;
                } catch (DocumentException e) {
                    log.warn("解析XML消息内容异常: {}",
                            SensitiveLogSanitizer.sanitize(e.getMessage()));
                    responseAck(request, Response.BAD_REQUEST, "Malformed XML message");
                    return;
                }
                if (rootElement == null) {
                    log.error("处理MESSAGE请求未获取到消息体");
                    responseAck(request, Response.BAD_REQUEST, "MESSAGE请求 content is null");
                    return;
                }
                String name = rootElement.getName();
                IMessageHandler messageHandler = MESSAGE_HANDLER_MAP.get(name);
                if (messageHandler != null) {
                    if (deviceInfo != null) {
                        messageHandler.handForDevice(evt, deviceInfo, rootElement);
                    } else {
                        messageHandler.handForPlatform(evt, toPlatformInfo(platform), rootElement);
                    }
                } else {
                    log.warn("[MESSAGE 无对应根元素处理器] rootElement={}, from={}, callId={}, 已注册={}",
                            name, deviceIdentification, callIdHeader.getCallId(),
                            MESSAGE_HANDLER_MAP.keySet());
                    responseAck(request, Response.UNSUPPORTED_MEDIA_TYPE,
                            "Unsupported message type, must Control/Notify/Query/Response");
                }
            }


        } catch (SipException e) {
            log.warn("SIP 回复错误", e);
        } catch (InvalidArgumentException e) {
            log.warn("参数无效", e);
        } catch (ParseException e) {
            log.warn("SIP回复时解析异常", e);
        }
    }

    private VideoPlatformInfo toPlatformInfo(VideoPlatform platform) {
        VideoPlatformInfo info = BeanPlusUtil.toBeanIgnoreError(platform, VideoPlatformInfo.class);
        if (info == null) {
            info = new VideoPlatformInfo();
        }
        // Legacy DTO acronym properties do not match the entity's JavaBean names; copy them explicitly.
        info.setId(platform.getId());
        info.setServerGBId(platform.getServerGbId());
        info.setServerGBDomain(platform.getServerGbDomain());
        info.setDeviceGBId(platform.getDeviceGbId());
        info.setGbVersion(platform.getGbVersion());
        info.setSipIp(platform.getSipIp());
        info.setSipPort(platform.getSipPort());
        info.setCreatedOrgId(platform.getCreatedOrgId());
        return info;
    }

    /**
     * Rejects an invalid or oversized XML body before tenant routing, cache/DB access and DOM parsing.
     */
    private boolean rejectInvalidMessageBodySize(SIPRequest request) {
        ContentLengthHeader contentLengthHeader = request.getContentLengthHeader();
        Integer declaredBytes = contentLengthHeader == null ? null : contentLengthHeader.getContentLength();
        byte[] rawContent = request.getRawContent();
        int actualBytes = rawContent == null ? 0 : rawContent.length;
        int maxBytes = userSetting.getSipMessageBodyMaxSizeBytes();

        boolean invalid = declaredBytes == null
                ? actualBytes > 0
                : declaredBytes < 0 || declaredBytes != actualBytes;
        boolean oversized = actualBytes > maxBytes
                || declaredBytes != null && declaredBytes > maxBytes;
        if (!invalid && !oversized) {
            return false;
        }

        // Never log the body or serialized SIP request; byte counts are sufficient for diagnostics.
        log.warn("[SIP MESSAGE大小校验拒绝] declaredBytes={}, actualBytes={}, maxBytes={}",
                declaredBytes, actualBytes, maxBytes);
        try {
            responseAck(request, Response.REQUEST_ENTITY_TOO_LARGE,
                    "SIP MESSAGE body too large or invalid Content-Length");
        } catch (SipException | InvalidArgumentException | ParseException responseFailure) {
            log.warn("[SIP MESSAGE大小拒绝应答失败] error={}",
                    SensitiveLogSanitizer.sanitize(responseFailure.getMessage()));
        }
        return true;
    }

    private String peerIp(SIPRequest request) {
        InetAddress peer = request == null ? null : request.getPeerPacketSourceAddress();
        return peer == null ? null : peer.getHostAddress();
    }

}
