package com.mqttsnet.thinglinks.video.gb28181.cmd;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.GbProtocolVersionEnum;
import com.mqttsnet.thinglinks.video.enumeration.stream.StreamModeEnum;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SipCommandEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.source.SipCommandSentEventSource;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapterFactory;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.sip.header.CallIdHeader;
import javax.sip.message.Request;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Description:
 * 语音广播/对讲命令发送器。
 * 负责构建和发送 GB/T 28181 语音广播和语音对讲相关的 SIP 命令。
 * <p>
 * 广播流程：
 * 1. 发送 Broadcast 通知（SIP MESSAGE）告知设备准备接收语音
 * 2. 设备回复 200 OK 后，发送 INVITE 建立语音流通道
 * 3. 语音流建立后开始广播/对讲
 * 4. 发送 BYE 终止广播/对讲
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BroadcastCommander {

    private final SipMessageBuilder sipMessageBuilder;
    private final SdpBuilder sdpBuilder;
    private final SIPSender sipSender;
    private final TenantSipConfigProvider tenantSipConfigProvider;
    private final SipCommandEventPublisher sipCommandEventPublisher;
    private final GbProtocolAdapterFactory gbProtocolAdapterFactory;

    /**
     * SN 序列号生成器
     */
    private final AtomicInteger snGenerator = new AtomicInteger(1);

    /**
     * 发送广播通知（第一步：通知设备准备接收广播）
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     */
    @Deprecated(since = "1.0.9")
    public void broadcastNotify(String deviceIdentification, String channelIdentification,
                                String deviceIp, int devicePort,
                                String transport) {
        BroadcastNotifyResult result = broadcastNotify(
                deviceIdentification, channelIdentification, deviceIp, devicePort,
                transport, String.valueOf(snGenerator.getAndIncrement()),
                gbProtocolAdapterFactory.getAdapterOrDefault(GbProtocolVersionEnum.DEFAULT));
        if (result.outcome() != BroadcastNotifyOutcome.SENT) {
            throw BizException.wrap("发送广播通知失败或结果未知");
        }
    }

    /**
     * 使用持久化的正整数 Broadcast SN 发送通知。
     */
    public BroadcastNotifyResult broadcastNotify(
            String deviceIdentification, String channelIdentification,
            String deviceIp, int devicePort, String transport,
            long sn, GbProtocolAdapter adapter) {
        if (sn <= 0L) {
            throw new IllegalArgumentException("Broadcast SN must be positive");
        }
        return broadcastNotify(
                deviceIdentification, channelIdentification, deviceIp, devicePort,
                transport, Long.toString(sn), adapter);
    }

    /**
     * 使用 canonical positive decimal SN 发送通知；字符串重载供恢复链路复用持久值。
     */
    public BroadcastNotifyResult broadcastNotify(
            String deviceIdentification, String channelIdentification,
            String deviceIp, int devicePort, String transport,
            String sn, GbProtocolAdapter adapter) {
        String canonicalSn = requireCanonicalPositiveDecimal(sn);
        GbProtocolAdapter protocolAdapter = Objects.requireNonNull(adapter, "adapter");
        String safeDeviceIdentification = requireSafeXmlIdentifier(
                deviceIdentification, "deviceIdentification");
        String targetId = requireSafeXmlIdentifier(
                channelIdentification, "targetId");
        CallIdHeader callId;
        String callIdValue;
        TenantSipConfig tenantConfig;
        Request request;
        try {
            tenantConfig = Objects.requireNonNull(
                    tenantSipConfigProvider.resolve(), "tenantConfig");
            String sourceId = requireSafeXmlIdentifier(
                    tenantConfig.getSipId(), "sourceId");
            String xml = buildBroadcastNotifyXml(
                    canonicalSn, sourceId, targetId, protocolAdapter);

            callId = sipSender.getNewCallIdHeader(tenantConfig.getEffectiveHost(), transport);
            if (callId == null) {
                throw new IllegalStateException("Broadcast Call-ID is unavailable");
            }
            callIdValue = requireSafeXmlIdentifier(
                    callId.getCallId(), "callId");
            request = sipMessageBuilder.buildMessageRequest(
                    safeDeviceIdentification, deviceIp, devicePort, transport,
                    xml, callId, tenantConfig, protocolAdapter.getEncoding());
        } catch (Exception definitelyNotSent) {
            log.warn("广播通知发送前失败: deviceIdentification={}, channelIdentification={}, errorType={}",
                    safeLog(safeDeviceIdentification), safeLog(targetId),
                    definitelyNotSent.getClass().getName());
            return BroadcastNotifyResult.definitelyNotSent();
        }
        try {
            sipSender.transmitRequest(tenantConfig.getEffectiveHost(), request);
        } catch (Exception outcomeUnknown) {
            // SIPSender 的 void API 不暴露 provider/send 阶段；一旦进入该调用，异常不能证明未发送。
            try {
                log.warn("广播通知发送结果未知: deviceIdentification={}, channelIdentification={}, callId={}, errorType={}",
                        safeLog(safeDeviceIdentification), safeLog(targetId),
                        safeLog(callIdValue), outcomeUnknown.getClass().getName());
            } catch (RuntimeException ignoredLoggingFailure) {
                // 观测失败不能把 UNKNOWN 降格成“确定未发送”。
            }
            return BroadcastNotifyResult.unknown(callIdValue);
        }
        try {
            log.info("发送广播通知: deviceIdentification={}, channelIdentification={}, callId={}",
                    safeLog(safeDeviceIdentification), safeLog(targetId),
                    safeLog(callIdValue));
            sipCommandEventPublisher.publishSipCommandSentEvent(
                    SipCommandSentEventSource.builder()
                            .commandType("BROADCAST_NOTIFY")
                            .deviceIdentification(safeDeviceIdentification)
                            .channelIdentification(targetId)
                            .callId(callIdValue)
                            .sipMethod("MESSAGE")
                            .build());
        } catch (RuntimeException eventFailure) {
            // MESSAGE 已交给 SIP sender；观测事件失败不能把会话误判成“未通知”。
            try {
                log.warn("广播通知事件发布失败: deviceIdentification={}, channelIdentification={}, callId={}, errorType={}",
                        safeLog(safeDeviceIdentification), safeLog(targetId),
                        safeLog(callIdValue), eventFailure.getClass().getName());
            } catch (RuntimeException ignoredLoggingFailure) {
                // SENT 已由 transmitRequest 正常返回证明，日志异常不能改变它。
            }
        }
        return BroadcastNotifyResult.sent(callIdValue);
    }

    /**
     * 发送广播/对讲 INVITE（第二步：建立音频流通道）
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param streamMode 传输模式
     * @param mediaIp    流媒体服务器 IP
     * @param rtpPort    RTP 端口
     * @param ssrc       SSRC 值
     * @param callId     CallIdHeader
     * @return SIP INVITE 请求
     */
    public Request broadcastInvite(String deviceIdentification, String channelIdentification,
                                   String deviceIp, int devicePort,
                                   String transport, StreamModeEnum streamMode,
                                   String mediaIp, int rtpPort, String ssrc,
                                   CallIdHeader callId) {
        try {
            TenantSipConfig tenantConfig = tenantSipConfigProvider.resolve();

            String sdp = sdpBuilder.buildBroadcastSdp(mediaIp, rtpPort, ssrc,
                    streamMode, deviceIdentification, channelIdentification);

            Request request = sipMessageBuilder.buildInviteRequest(
                    deviceIdentification, channelIdentification, deviceIp, devicePort,
                    sdp, transport, ssrc, callId, tenantConfig);

            sipSender.transmitRequest(tenantConfig.getEffectiveHost(), request);

            log.info("发送广播INVITE: deviceIdentification={}, channelIdentification={}, ssrc={}, callId={}",
                    safeLog(deviceIdentification), safeLog(channelIdentification),
                    safeLog(ssrc), safeLog(callId.getCallId()));

            sipCommandEventPublisher.publishSipCommandSentEvent(
                    SipCommandSentEventSource.builder()
                            .commandType("BROADCAST")
                            .deviceIdentification(deviceIdentification)
                            .channelIdentification(channelIdentification)
                            .callId(callId.getCallId())
                            .sipMethod("INVITE")
                            .build());

            return request;
        } catch (Exception e) {
            log.error("发送广播INVITE失败: deviceIdentification={}, channelIdentification={}, errorType={}",
                    safeLog(deviceIdentification), safeLog(channelIdentification),
                    e.getClass().getName());
            throw BizException.wrap("发送广播INVITE失败");
        }
    }

    /**
     * 停止广播/对讲（发送 BYE）
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param callId     CallIdHeader
     */
    /**
     * 停止广播/对讲 BYE（in-dialog）。
     *
     * @param fromTag 原 INVITE 的 From-tag
     * @param toTag   INVITE 2xx 响应的 To-tag
     * @param cseq    递增的 CSeq（SsrcTransaction.cseq + 1）
     */
    public void broadcastBye(String deviceIdentification, String channelIdentification,
                             String deviceIp, int devicePort,
                             String transport, CallIdHeader callId,
                             String fromTag, String toTag, long cseq) {
        try {
            TenantSipConfig tenantConfig = tenantSipConfigProvider.resolve();

            Request request = sipMessageBuilder.buildByeRequest(
                deviceIdentification, channelIdentification, deviceIp, devicePort,
                transport, callId, tenantConfig, fromTag, toTag, cseq);

            sipSender.transmitRequest(tenantConfig.getEffectiveHost(), request);

            log.info("发送广播BYE: deviceIdentification={}, channelIdentification={}, callId={}, fromTag={}, toTag={}, cseq={}",
                safeLog(deviceIdentification), safeLog(channelIdentification),
                safeLog(callId.getCallId()), safeLog(fromTag), safeLog(toTag), cseq);

            sipCommandEventPublisher.publishSipCommandSentEvent(
                    SipCommandSentEventSource.builder()
                            .commandType("BROADCAST_BYE")
                            .deviceIdentification(deviceIdentification)
                            .channelIdentification(channelIdentification)
                            .callId(callId.getCallId())
                            .sipMethod("BYE")
                            .build());
        } catch (Exception e) {
            log.error("发送广播BYE失败: deviceIdentification={}, channelIdentification={}, errorType={}",
                    safeLog(deviceIdentification), safeLog(channelIdentification),
                    e.getClass().getName());
            throw BizException.wrap("发送广播BYE失败");
        }
    }

    /**
     * 构建广播通知 XML
     *
     * @param sn        序列号
     * @param sourceId  广播源编号（本平台 SIP 编号）
     * @param targetId  目标通道编号
     * @return 广播通知 XML 字符串
     */
    private String buildBroadcastNotifyXml(String sn, String sourceId, String targetId,
                                           GbProtocolAdapter adapter) {
        return """
                %s
                <Notify>
                <CmdType>Broadcast</CmdType>
                <SN>%s</SN>
                <SourceID>%s</SourceID>
                <TargetID>%s</TargetID>
                </Notify>""".formatted(adapter.xmlDeclaration(),
                adapter.escapeXmlText(sn), adapter.escapeXmlText(sourceId),
                adapter.escapeXmlText(targetId));
    }

    private static String requireCanonicalPositiveDecimal(String value) {
        if (value == null || !value.matches("[1-9][0-9]*")) {
            throw new IllegalArgumentException("Broadcast SN must be canonical positive decimal");
        }
        try {
            long parsed = Long.parseLong(value);
            if (parsed <= 0L || !Long.toString(parsed).equals(value)) {
                throw new IllegalArgumentException(
                        "Broadcast SN must be canonical positive decimal");
            }
            return value;
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException(
                    "Broadcast SN must be canonical positive decimal", invalid);
        }
    }

    private static String requireSafeXmlIdentifier(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (Character.isWhitespace(character) || Character.isISOControl(character)) {
                throw new IllegalArgumentException(fieldName + " contains unsafe characters");
            }
        }
        return value;
    }

    private static String safeLog(String value) {
        return SensitiveLogSanitizer.sanitize(value);
    }

    public enum BroadcastNotifyOutcome {
        DEFINITELY_NOT_SENT,
        SENT,
        UNKNOWN
    }

    public record BroadcastNotifyResult(BroadcastNotifyOutcome outcome, String callId) {

        private static BroadcastNotifyResult definitelyNotSent() {
            return new BroadcastNotifyResult(
                    BroadcastNotifyOutcome.DEFINITELY_NOT_SENT, null);
        }

        private static BroadcastNotifyResult sent(String callId) {
            return new BroadcastNotifyResult(BroadcastNotifyOutcome.SENT, callId);
        }

        private static BroadcastNotifyResult unknown(String callId) {
            return new BroadcastNotifyResult(BroadcastNotifyOutcome.UNKNOWN, callId);
        }
    }
}
