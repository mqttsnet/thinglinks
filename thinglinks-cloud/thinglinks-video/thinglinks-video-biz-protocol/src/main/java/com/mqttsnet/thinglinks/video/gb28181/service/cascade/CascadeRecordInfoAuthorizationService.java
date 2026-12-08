package com.mqttsnet.thinglinks.video.gb28181.service.cascade;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.gb28181.cascade.CascadeRecordQuery;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformRegisterService;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformService;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Objects;

/** Revalidates every persisted RecordInfo authorization fence before a downstream/upstream send. */
@Service
public class CascadeRecordInfoAuthorizationService {

    private final VideoPlatformService platforms;
    private final PlatformRegisterService registrations;
    private final SuperiorChannelAuthorizationService channels;

    public CascadeRecordInfoAuthorizationService(
            VideoPlatformService platforms,
            PlatformRegisterService registrations,
            SuperiorChannelAuthorizationService channels) {
        this.platforms = Objects.requireNonNull(platforms, "platforms");
        this.registrations = Objects.requireNonNull(registrations, "registrations");
        this.channels = Objects.requireNonNull(channels, "channels");
    }

    public CurrentAuthorization requireCurrent(CascadeRecordQuery mapping) {
        if (mapping == null || mapping.getUpstreamPlatformId() == null) {
            throw new AuthorizationException("RecordInfo mapping identity is incomplete");
        }
        VideoPlatform platform = platforms.getByServerGbId(mapping.getUpstreamPlatformGbId());
        if (platform == null || !Objects.equals(platform.getId(), mapping.getUpstreamPlatformId())
                || !Boolean.TRUE.equals(platform.getEnable())
                || platform.getDeleted() != null && platform.getDeleted() != 0) {
            throw new AuthorizationException("superior platform is unavailable");
        }
        if (!registrations.isRegisteredPeer(platform.getId(), mapping.getInitialRegisteredPeerIp())) {
            throw new AuthorizationException("superior registration peer changed or expired");
        }
        requireSame(mapping.getUpstreamPlatformGbId(), platform.getServerGbId(), "server GB ID");
        requireSame(mapping.getUpstreamServerIp(), platform.getServerIp(), "server endpoint");
        if (mapping.getUpstreamServerPort() != value(platform.getServerPort())) {
            throw new AuthorizationException("server port changed");
        }
        requireSame(normalizeTransport(mapping.getUpstreamTransport()),
                normalizeTransport(platform.getTransport()), "server transport");
        requireSame(normalizeVersion(mapping.getUpstreamGbVersion()),
                normalizeVersion(platform.getGbVersion()), "GB version");
        requireSame(mapping.getLocalSipId(), platform.getDeviceGbId(), "local platform identity");
        if (StrUtil.isNotBlank(platform.getSipIp())) {
            requireSame(mapping.getLocalSipHost(), platform.getSipIp(), "local SIP host");
        }
        if (validPort(platform.getSipPort())
                && mapping.getLocalSipPort() != platform.getSipPort()) {
            throw new AuthorizationException("local SIP port changed");
        }
        if (StrUtil.isNotBlank(platform.getServerGbDomain())) {
            requireSame(mapping.getLocalSipDomain(), platform.getServerGbDomain(),
                    "cascade SIP domain");
        }
        SuperiorChannelAuthorizationService.AuthorizedChannel authorized;
        try {
            authorized = channels.requireUnique(platform, mapping.getExposedChannelId());
        } catch (SuperiorChannelAuthorizationService.AuthorizationException denied) {
            throw new AuthorizationException("channel assignment is no longer unique");
        }
        if (!Objects.equals(mapping.getDownstreamDeviceId(), authorized.deviceIdentification())
                || !Objects.equals(mapping.getDownstreamChannelId(),
                authorized.channelIdentification())
                || !Objects.equals(mapping.getRelationId(), authorized.relationId())
                || !Objects.equals(mapping.getRelationDeviceChannelId(),
                authorized.relationDeviceChannelId())) {
            throw new AuthorizationException("channel assignment snapshot changed");
        }
        return new CurrentAuthorization(platform, authorized);
    }

    private void requireSame(String expected, String actual, String field) {
        if (!Objects.equals(StrUtil.trim(expected), StrUtil.trim(actual))) {
            throw new AuthorizationException(field + " changed");
        }
    }

    private String normalizeTransport(String transport) {
        return StrUtil.blankToDefault(transport, "UDP").trim().toUpperCase(Locale.ROOT);
    }

    private String normalizeVersion(String version) {
        return StrUtil.blankToDefault(version, "2016").trim();
    }

    private int value(Integer value) {
        return value == null ? 0 : value;
    }

    private boolean validPort(Integer port) {
        return port != null && port > 0 && port <= 65535;
    }

    public record CurrentAuthorization(
            VideoPlatform platform,
            SuperiorChannelAuthorizationService.AuthorizedChannel channel) {
    }

    public static final class AuthorizationException extends RuntimeException {
        public AuthorizationException(String message) {
            super(message);
        }
    }
}
