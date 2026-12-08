package com.mqttsnet.thinglinks.video.gb28181.platform;

import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.utils.gb28181.SipUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.sip.header.CallIdHeader;
import javax.sip.header.WWWAuthenticateHeader;
import javax.sip.message.Request;
import java.util.concurrent.CompletableFuture;

/**
 * Description:
 * 平台级联 SIP 指令发送器。
 * <p>
 * 作为 UAC 向上级平台发送 REGISTER/MESSAGE 等指令。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-04-08
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PlatformCascadeCommander {

    private final SipConfig sipConfig;
    private final TenantSipConfigProvider tenantSipConfigProvider;
    private final SipMessageBuilder sipMessageBuilder;
    private final SIPSender sipSender;

    /**
     * 向上级平台发送 REGISTER（首次注册，无认证）
     *
     * @param platform 上级平台配置
     * @param callId   CallIdHeader
     * @return callId 字符串（用于跟踪响应）
     */
    public String register(VideoPlatform platform, CallIdHeader callId) {
        CompletableFuture<SipSubscribe.EventResult<?>> future = registerAsync(
                platform, callId, SipUtils.getNewFromTag(), 1L);
        return future.isCompletedExceptionally() ? null : callId.getCallId();
    }

    /**
     * Sends an initial REGISTER and exposes the exact transaction future so the
     * lifecycle service can close success, final failure and timeout states.
     */
    public CompletableFuture<SipSubscribe.EventResult<?>> registerAsync(VideoPlatform platform,
                                                                         CallIdHeader callId,
                                                                         String fromTag,
                                                                         long cseq) {
        try {
            TenantSipConfig tenantConfig = tenantSipConfigProvider.resolve();
            String localIp = resolveLocalIp(platform, tenantConfig);
            int localPort = resolveLocalPort(platform);
            int expires = resolveRegisterExpires(platform);

            Request request = sipMessageBuilder.buildRegisterRequest(
                    platform.getServerGbId(), platform.getServerIp(), platform.getServerPort(),
                    platform.getDeviceGbId(), StrUtil.blankToDefault(platform.getServerGbDomain(), tenantConfig.getDomain()),
                    localIp, localPort,
                    StrUtil.blankToDefault(platform.getTransport(), "UDP"),
                    expires, callId, fromTag, cseq);

            CompletableFuture<SipSubscribe.EventResult<?>> future =
                    sipSender.transmitRequestAsync(localIp, request, null);
            log.info("[平台级联] REGISTER 发送: serverGbId={}, serverIp={}:{}, expires={}, cseq={}",
                    platform.getServerGbId(), platform.getServerIp(), platform.getServerPort(), expires, cseq);

            return future;
        } catch (Exception e) {
            log.error("[平台级联] REGISTER 发送失败: serverGbId={}, errorType={}",
                    platform == null ? null : platform.getServerGbId(),
                    e.getClass().getSimpleName());
            return failedFuture(e);
        }
    }

    /**
     * Sends the challenged REGISTER while preserving Call-ID/From-tag and using
     * the caller-reserved incremented CSeq.
     */
    public CompletableFuture<SipSubscribe.EventResult<?>> registerWithAuthAsync(VideoPlatform platform,
                                                                                 CallIdHeader callId,
                                                                                 String fromTag,
                                                                                 long cseq,
                                                                                 WWWAuthenticateHeader wwwAuth) {
        return registerWithAuthAsync(platform, callId, fromTag, cseq, wwwAuth,
                resolveRegisterExpires(platform));
    }

    /**
     * Sends the challenged REGISTER with the exact lifetime reserved by the initial transaction.
     * Current DB credentials/target are used, but a later configuration change must not alter the
     * dialog's requested Expires value or its eventual no-header fallback.
     */
    public CompletableFuture<SipSubscribe.EventResult<?>> registerWithAuthAsync(VideoPlatform platform,
                                                                                 CallIdHeader callId,
                                                                                 String fromTag,
                                                                                 long cseq,
                                                                                 WWWAuthenticateHeader wwwAuth,
                                                                                 int requestedExpires) {
        try {
            if (requestedExpires <= 0) {
                throw new IllegalArgumentException("requestedExpires must be positive");
            }
            TenantSipConfig tenantConfig = tenantSipConfigProvider.resolve();
            String localIp = resolveLocalIp(platform, tenantConfig);
            int localPort = resolveLocalPort(platform);

            Request request = sipMessageBuilder.buildRegisterRequest(
                    platform.getServerGbId(), platform.getServerIp(), platform.getServerPort(),
                    platform.getDeviceGbId(), StrUtil.blankToDefault(platform.getServerGbDomain(), tenantConfig.getDomain()),
                    localIp, localPort,
                    StrUtil.blankToDefault(platform.getTransport(), "UDP"),
                    requestedExpires, callId, fromTag, cseq);

            String username = StrUtil.blankToDefault(platform.getUsername(), platform.getDeviceGbId());
            String password = StrUtil.blankToDefault(platform.getPassword(), tenantConfig.getPassword());

            sipMessageBuilder.addAuthorizationHeader(request, username, password, wwwAuth);

            CompletableFuture<SipSubscribe.EventResult<?>> future =
                    sipSender.transmitRequestAsync(localIp, request, null);
            log.info("[平台级联] REGISTER(Auth) 发送: serverGbId={}, cseq={}",
                    platform.getServerGbId(), cseq);

            return future;
        } catch (Exception e) {
            log.error("[平台级联] REGISTER(Auth) 发送失败: serverGbId={}, errorType={}",
                    platform == null ? null : platform.getServerGbId(),
                    e.getClass().getSimpleName());
            return failedFuture(e);
        }
    }

    /**
     * 向上级平台发送注销请求（Expires=0）
     */
    public void unregister(VideoPlatform platform, CallIdHeader callId) {
        try {
            TenantSipConfig tenantConfig = tenantSipConfigProvider.resolve();
            String localIp = resolveLocalIp(platform, tenantConfig);
            int localPort = resolveLocalPort(platform);

            Request request = sipMessageBuilder.buildRegisterRequest(
                    platform.getServerGbId(), platform.getServerIp(), platform.getServerPort(),
                    platform.getDeviceGbId(), StrUtil.blankToDefault(platform.getServerGbDomain(), tenantConfig.getDomain()),
                    localIp, localPort,
                    StrUtil.blankToDefault(platform.getTransport(), "UDP"),
                    0, callId);

            sipSender.transmitRequest(localIp, request);
            log.info("[平台级联] UNREGISTER 发送: serverGbId={}", platform.getServerGbId());
        } catch (Exception e) {
            log.error("[平台级联] UNREGISTER 发送失败: serverGbId={}, errorType={}",
                    platform == null ? null : platform.getServerGbId(),
                    e.getClass().getSimpleName());
        }
    }

    /**
     * 发送 Keepalive MESSAGE（心跳保活）
     */
    public boolean keepalive(VideoPlatform platform) {
        try {
            TenantSipConfig tenantConfig = tenantSipConfigProvider.resolve();
            String localIp = resolveLocalIp(platform, tenantConfig);
            int localPort = resolveLocalPort(platform);
            CallIdHeader callId = sipSender.getNewCallIdHeader(localIp,
                    StrUtil.blankToDefault(platform.getTransport(), "UDP"));

            String keepaliveXml = buildKeepaliveXml(platform.getDeviceGbId());
            Request request = sipMessageBuilder.buildMessageRequest(
                    platform.getServerGbId(), platform.getServerIp(), platform.getServerPort(),
                    StrUtil.blankToDefault(platform.getTransport(), "UDP"),
                    keepaliveXml, callId, tenantConfig);

            sipSender.transmitRequest(localIp, request);
            log.debug("[平台级联] Keepalive 发送: serverGbId={}", platform.getServerGbId());
            return true;
        } catch (Exception e) {
            log.warn("[平台级联] Keepalive 发送失败: platformId={}, errorType={}",
                    platform == null ? null : platform.getId(), e.getClass().getSimpleName());
            return false;
        }
    }

    /** Best-effort same-dialog BYE after ACK was accepted but outbound media start failed. */
    public boolean byeAcceptedInvite(VideoPlatform platform, SendRtpInfo session) {
        try {
            if (session == null || StrUtil.hasBlank(session.getLocalSipHost(),
                    session.getLocalSipDomain(), session.getLocalSipTransport())
                    || session.getLocalSipPort() <= 0 || session.getLocalSipPort() > 65535) {
                throw new IllegalArgumentException("accepted INVITE local SIP snapshot is incomplete");
            }
            String localIp = session.getLocalSipHost();
            TenantSipConfig local = TenantSipConfig.builder()
                    .sipId(session.getLocalPlatformDeviceGbId())
                    .domain(session.getLocalSipDomain())
                    .host(localIp)
                    .port(session.getLocalSipPort())
                    .build();
            Request bye = sipMessageBuilder.buildCascadeByeRequest(platform, session, local);
            sipSender.transmitRequest(localIp, bye);
            log.info("[平台级联] accepted INVITE失败后发送同Dialog BYE: platformId={}, callId={}",
                    platform.getId(), session.getCallId());
            return true;
        } catch (Exception failure) {
            log.warn("[平台级联] accepted INVITE失败后BYE发送失败: platformId={}, callId={}, error={}",
                    platform == null ? null : platform.getId(),
                    session == null ? null : session.getCallId(),
                    failure.getClass().getSimpleName());
            return false;
        }
    }

    private String resolveLocalIp(VideoPlatform platform, TenantSipConfig tenantConfig) {
        return StrUtil.isNotBlank(platform.getSipIp()) ? platform.getSipIp() : tenantConfig.getEffectiveHost();
    }

    private int resolveLocalPort(VideoPlatform platform) {
        return ObjectUtil.isNotNull(platform.getSipPort()) ? platform.getSipPort() : sipConfig.getPort();
    }

    int resolveRegisterExpires(VideoPlatform platform) {
        return ObjectUtil.defaultIfNull(platform.getRegisterExpires(), sipConfig.getRegisterTimeInterval());
    }

    private String buildKeepaliveXml(String deviceGbId) {
        return "<?xml version=\"1.0\" encoding=\"GB2312\"?>\r\n" +
                "<Notify>\r\n" +
                "<CmdType>Keepalive</CmdType>\r\n" +
                "<SN>1</SN>\r\n" +
                "<DeviceID>" + deviceGbId + "</DeviceID>\r\n" +
                "<Status>OK</Status>\r\n" +
                "</Notify>\r\n";
    }

    private CompletableFuture<SipSubscribe.EventResult<?>> failedFuture(Throwable throwable) {
        CompletableFuture<SipSubscribe.EventResult<?>> future = new CompletableFuture<>();
        future.completeExceptionally(throwable);
        return future;
    }
}
