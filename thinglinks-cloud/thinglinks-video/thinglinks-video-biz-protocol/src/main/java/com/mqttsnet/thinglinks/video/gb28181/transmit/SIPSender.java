package com.mqttsnet.thinglinks.video.gb28181.transmit;

import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.gb28181.SipLayer;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import gov.nist.javax.sip.DialogExt;
import gov.nist.javax.sip.SipProviderImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.ObjectUtils;

import javax.sip.ClientTransaction;
import javax.sip.Dialog;
import javax.sip.SipException;
import javax.sip.SipProvider;
import javax.sip.header.CSeqHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.header.ViaHeader;
import javax.sip.message.Message;
import javax.sip.message.Request;
import javax.sip.message.Response;
import java.util.concurrent.CompletableFuture;

/**
 * 发送 SIP 消息。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SIPSender {

    private final SipLayer sipLayer;
    private final SipSubscribe sipSubscribe;
    private final SipConfig sipConfig;

    /**
     * 发送 SIP 消息（不等待响应）。
     */
    public void transmitRequest(String ip, Message message) throws SipException {
        ViaHeader viaHeader = (ViaHeader) message.getHeader(ViaHeader.NAME);
        String transport = resolveTransport(viaHeader);
        doSend(ip, transport, message);
    }

    /**
     * 在已建立的 dialog 内发送请求（BYE、INFO 这类会话内方法）。
     *
     * <p>JAIN-SIP 开启了 AutomaticDialogSupport：dialog 存在时 BYE 必须经
     * {@link Dialog#sendRequest} 发出。自建 ClientTransaction 直接发 BYE 会被栈拒绝
     * （{@code Dialog is present and AutomaticDialogSupport is enabled}），表现为
     * 停止点播时 BYE 发不出去、设备一直推流。
     *
     * <p>由 dialog 创建的请求会带上 CallId、两端 tag 和下一个 CSeq。
     * 若此前用独立事务发送过 INFO，调用方还需将 CSeq 对齐到业务会话的下一个序号。
     */
    public void transmitInDialog(Dialog dialog, Request request) throws SipException {
        SipProvider provider = ((DialogExt) dialog).getSipProvider();
        if (log.isInfoEnabled()) {
            log.info("[SIP OUT-DIALOG] type={}, callId={}, dialogState={}",
                    request.getMethod(), dialog.getCallId().getCallId(), dialog.getState());
        }
        try {
            dialog.sendRequest(provider.getNewClientTransaction(request));
        } catch (SipException e) {
            // 同 doSend：只打异常类型，SIP 栈的 message 可能带原始报文与认证头
            log.warn("[SIP发送] dialog 内发送失败; type={}, errorType={}",
                    request.getMethod(), e.getClass().getName());
            throw new SipException("SIP dialog send failed", e);
        }
    }

    /**
     * 异步发送 SIP 消息，返回 CompletableFuture 等待响应。
     *
     * @param ip      目标 IP
     * @param message SIP 消息
     * @param timeout 超时毫秒数（null 使用默认）
     * @return CompletableFuture，收到响应时 complete
     */
    public CompletableFuture<SipSubscribe.EventResult<?>> transmitRequestAsync(String ip, Message message, Long timeout) throws SipException {
        ViaHeader viaHeader = (ViaHeader) message.getHeader(ViaHeader.NAME);
        String transport = resolveTransport(viaHeader);

        CallIdHeader callIdHeader = (CallIdHeader) message.getHeader(CallIdHeader.NAME);
        CSeqHeader cSeqHeader = (CSeqHeader) message.getHeader(CSeqHeader.NAME);
        String key = callIdHeader.getCallId() + cSeqHeader.getSeqNumber();

        long timeoutMs = timeout != null ? timeout : sipConfig.getTimeout();
        CompletableFuture<SipSubscribe.EventResult<?>> future = sipSubscribe.subscribe(key, timeoutMs);

        try {
            doSend(ip, transport, message);
        } catch (SipException e) {
            sipSubscribe.cancel(key);
            throw e;
        }
        return future;
    }

    private String resolveTransport(ViaHeader viaHeader) {
        if (viaHeader == null) {
            log.warn("[消息头缺失]： ViaHeader， 使用默认的UDP方式处理数据");
            return "UDP";
        }
        return viaHeader.getTransport();
    }

    private void doSend(String ip, String transport, Message message) throws SipException {
        boolean isTcp = "TCP".equals(transport);
        SipProviderImpl provider = isTcp ? sipLayer.getTcpSipProvider(ip) : sipLayer.getUdpSipProvider(ip);
        if (provider == null) {
            log.error("[发送信息失败] 未找到{}://{}的监听信息", transport.toLowerCase(), ip);
            throw new SipException("未找到" + transport.toLowerCase() + "://" + ip + "的SIP监听信息");
        }

        // 只记录事务元数据。完整 SIP 报文可能包含 Digest Authorization /
        // Proxy-Authorization（username、realm、nonce、cnonce、response、opaque），
        // 任何日志级别都不得输出原始报文或认证头。
        if (log.isInfoEnabled()) {
            CallIdHeader callId = (CallIdHeader) message.getHeader(CallIdHeader.NAME);
            CSeqHeader cseq = (CSeqHeader) message.getHeader(CSeqHeader.NAME);
            String messageType = message instanceof Request request ? request.getMethod() : "RESPONSE";
            log.info("[SIP OUT] target={}, transport={}, type={}, callId={}, cseq={}, primaryProvider={}",
                    ip, transport, messageType,
                    callId != null ? callId.getCallId() : "?",
                    cseq != null ? cseq.getSeqNumber() : "?",
                    provider.getListeningPoint(transport.toLowerCase()).getIPAddress());
        }

        // 只用这一个监听点发，不做跨网卡回退：Via 头在构造报文时就按目标地址写死了
        // （见 SipMessageBuilder），换别的网卡发出去，设备会把响应回到 Via 里的旧地址上。
        // 国标要求平台信令地址与设备侧配置、SDP 一致，因此主选不通就直接失败。
        try {
            if (message instanceof Request request) {
                // 关键：必须用 ClientTransaction 发送，JAIN-SIP 才会将响应
                // （100 Trying / 200 OK / 4xx 等）通过 SipListener.processResponse 派发。
                // 如果直接调 provider.sendRequest(Request)，是 stateless 发送，
                // 响应到达时没有匹配的 ClientTransaction，JAIN-SIP 会静默丢弃，
                // 表现就是"发 INVITE 后等不到响应"（历史 bug 根因）。
                // ACK 例外：RFC 3261 要求 2xx 响应的 ACK 由 UAC 应用层无事务直接发送。
                if (Request.ACK.equalsIgnoreCase(request.getMethod())) {
                    provider.sendRequest(request);
                } else {
                    ClientTransaction clientTransaction = provider.getNewClientTransaction(request);
                    clientTransaction.sendRequest();
                }
            } else if (message instanceof Response response) {
                provider.sendResponse(response);
            }
        } catch (SipException e) {
            // 只打异常类型，且不把 SIP 栈的 message 带到上层：它可能含原始报文与 Digest
            // 认证头。真因作为 cause 保留，调用方连栈打印即可看到。
            log.warn("[SIP发送] 通过 {} 发送失败; errorType={}",
                    provider.getListeningPoint(transport.toLowerCase()).getIPAddress(),
                    e.getClass().getName());
            throw new SipException("SIP provider send failed", e);
        }
    }

    public CallIdHeader getNewCallIdHeader(String ip, String transport) {
        if (ObjectUtils.isEmpty(transport)) {
            return sipLayer.getUdpSipProvider().getNewCallId();
        }
        SipProviderImpl sipProvider;
        if (ObjectUtils.isEmpty(ip)) {
            sipProvider = "TCP".equalsIgnoreCase(transport) ? sipLayer.getTcpSipProvider()
                    : sipLayer.getUdpSipProvider();
        } else {
            sipProvider = "TCP".equalsIgnoreCase(transport) ? sipLayer.getTcpSipProvider(ip)
                    : sipLayer.getUdpSipProvider(ip);
        }

        if (sipProvider == null) {
            sipProvider = sipLayer.getUdpSipProvider();
        }

        if (sipProvider != null) {
            return sipProvider.getNewCallId();
        } else {
            log.warn("[新建CallIdHeader失败]， ip={}, transport={}", ip, transport);
            return null;
        }
    }
}
