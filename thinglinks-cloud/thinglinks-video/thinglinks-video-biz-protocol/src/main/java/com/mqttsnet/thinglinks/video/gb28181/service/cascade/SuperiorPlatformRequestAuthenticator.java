package com.mqttsnet.thinglinks.video.gb28181.service.cascade;

import cn.hutool.core.util.StrUtil;
import com.google.common.net.InetAddresses;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformRegisterService;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformService;
import gov.nist.javax.sip.message.SIPRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import javax.sip.address.SipURI;
import java.util.Objects;

/**
 * 校验一条入站 SIP 请求确实来自某个已注册的上级平台。
 *
 * <p>这是所有「上级发过来的请求」的共同前置。抽成一处的理由是它属于授权判定：
 * 同样的四个条件散成多份副本，任何一份漏掉一条就是一个授权绕过，
 * 而这种偏差不会有任何测试或日志提示。</p>
 *
 * <p>四个条件缺一不可：
 * 平台记录存在且启用、路由到的平台身份与库里一致、
 * Request-URI 的 user 等于平台自己的 {@code deviceGbId}（防止拿别人的编号发请求）、
 * 报文的源 IP 是该平台注册时的对端 IP（防止仅凭编号伪装）。</p>
 */
@Component
@RequiredArgsConstructor
public class SuperiorPlatformRequestAuthenticator {

    private final VideoPlatformService platforms;
    private final PlatformRegisterService registrations;

    /**
     * 要求请求来自已注册的上级平台，并返回该平台。
     *
     * @param routed  SIP 路由阶段解析出的平台身份
     * @param request 入站请求
     * @return 库里那条平台记录
     * @throws AuthenticationException 任一条件不满足
     */
    public VideoPlatform requireRegistered(VideoPlatformInfo routed, SIPRequest request) {
        if (routed == null || routed.getId() == null || StrUtil.isBlank(routed.getServerGBId())) {
            throw new AuthenticationException("superior platform identity is missing");
        }
        String peerIp = peerIp(request);
        VideoPlatform platform = platforms.getByServerGbId(routed.getServerGBId());
        if (platform == null || !Objects.equals(platform.getId(), routed.getId())
                || !Boolean.TRUE.equals(platform.getEnable())
                || !(request.getRequestURI() instanceof SipURI uri)
                || !Objects.equals(platform.getDeviceGbId(), uri.getUser())
                || !registrations.isRegisteredPeer(platform.getId(), peerIp)) {
            throw new AuthenticationException("superior platform is disabled or unregistered");
        }
        return platform;
    }

    /**
     * 取报文的真实源地址。
     *
     * <p>用的是承载层的对端地址而不是报文里自称的 Via / Contact——后者可以随便写。</p>
     *
     * @param request 入站请求
     * @return 规范化后的源 IP
     * @throws AuthenticationException 取不到对端地址
     */
    public String peerIp(SIPRequest request) {
        if (request == null || request.getPeerPacketSourceAddress() == null) {
            throw new AuthenticationException("SIP peer is unavailable");
        }
        return InetAddresses.forString(
                request.getPeerPacketSourceAddress().getHostAddress()).getHostAddress();
    }

    /** 上级平台身份校验未通过。 */
    public static final class AuthenticationException extends RuntimeException {
        public AuthenticationException(String message) {
            super(message);
        }
    }
}
