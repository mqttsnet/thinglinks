package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl;

import com.mqttsnet.thinglinks.video.enumeration.gb28181.SipCommandTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.transmit.observer.SIPProcessorObserver;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.ISIPRequestProcessor;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.SIPRequestProcessorParent;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.OutboundRtpSessionService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkRtpStartDispatcher;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkSenderProbe;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkAckRequestValidator;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpResourceLeaseCoordinator;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.stack.MessageChannel;
import gov.nist.javax.sip.stack.SIPTransaction;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.sip.RequestEvent;
import java.net.InetAddress;

/**
 * SIP ACK 请求处理器。
 * 处理 INVITE 成功后的 ACK 确认，标志 SIP 会话正式建立。
 *
 * GB/T 28181-2016 Section 9.6: ACK 确认后媒体流开始传输。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Component
public class AckRequestProcessor extends SIPRequestProcessorParent implements InitializingBean, ISIPRequestProcessor {

    public final String method = SipCommandTypeEnum.ACK.getValue();

    @Autowired
    private SIPProcessorObserver sipProcessorObserver;

    @Autowired
    private OutboundRtpSessionService outboundRtpSessionService;

    @Autowired
    private AudioBroadcastManager audioBroadcastManager;

    @Autowired
    private TalkAckRequestValidator talkAckRequestValidator;

    @Autowired
    private AudioTalkRtpStartDispatcher audioTalkRtpStartDispatcher;

    @Autowired
    private OutboundRtpResourceLeaseCoordinator outboundRtpResourceLeaseCoordinator;

    @Override
    public void afterPropertiesSet() {
        sipProcessorObserver.addRequestProcessor(method, this);
    }

    @Override
    public void process(RequestEvent evt) {
        if (evt == null || !(evt.getRequest() instanceof SIPRequest request)) return;
        String callId = safeCallId(request);
        try {
            handlerTenantId(request);
        } catch (RuntimeException tenantFailure) {
            log.warn("[国标级联] ACK租户路由失败: callId={}, error={}", callId,
                    SensitiveLogSanitizer.sanitize(tenantFailure.getMessage()));
            return;
        }
        if (callId == null) return;
        final AudioBroadcastManager.OwnerSessionLookup owner;
        try {
            owner = audioBroadcastManager == null
                    ? new AudioBroadcastManager.OwnerSessionLookup(
                    AudioBroadcastManager.OwnerSessionLookupStatus.ABSENT, null)
                    : audioBroadcastManager.lookupSessionByInviteCallId(callId);
        } catch (RuntimeException unavailable) {
            log.warn("[设备对讲] ACK owner lookup unavailable; errorType={}",
                    unavailable.getClass().getName());
            return;
        }
        if (owner == null || owner.status()
                == AudioBroadcastManager.OwnerSessionLookupStatus.UNAVAILABLE) {
            return;
        }
        if (owner.status() == AudioBroadcastManager.OwnerSessionLookupStatus.FOUND) {
            processAudioAck(request, owner.session());
            return;
        }
        OutboundRtpSessionService.AckOutcome outcome = outboundRtpSessionService.handleAck(request);
        log.info("[收到ACK] callId={}, outboundOutcome={}", callId, outcome);
    }

    private void processAudioAck(SIPRequest request,
                                 com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession session) {
        try {
            AudioBroadcastManager.AckBinding binding = talkAckRequestValidator.validate(
                    request, trustedPacketPeer(request), session);
            if (outboundRtpResourceLeaseCoordinator == null
                    || outboundRtpResourceLeaseCoordinator.verifyAttached(
                    AudioTalkSenderProbe.frozenSender(session))
                    != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
                return;
            }
            AudioBroadcastManager.BarrierResult barrier;
            if (session.isBroadcastPushAfterAck()) {
                barrier = audioBroadcastManager.markTalkAckReady(session.getSessionId(), binding);
            } else if (!session.isDeviceReady()) {
                barrier = audioBroadcastManager.markDeviceReadyForDialog(
                        session.getSessionId(), session.getInviteCallId(), false);
            } else {
                return;
            }
            if (barrier != null && barrier.shouldStartRtp() && barrier.session() != null) {
                audioTalkRtpStartDispatcher.submit(barrier.session().getSessionId(),
                        barrier.session().getStartAttemptId());
            }
        } catch (RuntimeException rejected) {
            log.warn("[设备对讲] ACK rejected; errorType={}", rejected.getClass().getName());
        }
    }

    private static TalkAckRequestValidator.TransportPeer trustedPacketPeer(SIPRequest request) {
        Object requestChannel = request == null ? null : request.getMessageChannel();
        MessageChannel channel = requestChannel instanceof MessageChannel messageChannel
                ? messageChannel : null;
        if (channel == null && request != null
                && request.getTransaction() instanceof SIPTransaction transaction) {
            channel = transaction.getMessageChannel();
        }
        if (channel == null) return null;
        InetAddress address = channel.getPeerPacketSourceAddress();
        return new TalkAckRequestValidator.TransportPeer(
                address == null ? null : address.getHostAddress(),
                channel.getPeerPacketSourcePort(), channel.getTransport());
    }

    private static String safeCallId(SIPRequest request) {
        String callId = request == null || request.getCallIdHeader() == null
                ? null : request.getCallIdHeader().getCallId();
        if (callId == null || callId.isBlank() || callId.length() > 256) return null;
        for (int index = 0; index < callId.length(); index++) {
            char value = callId.charAt(index);
            if (value < 0x21 || value > 0x7e) return null;
        }
        return callId;
    }
}
