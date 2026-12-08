package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.query.cmd;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.cascade.CascadeRecordQuery;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.CmdTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.cmd.QueryCommander;
import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformRegisterService;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.CascadeRecordInfoAuthorizationService;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorChannelAuthorizationService;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorPlatformRequestAuthenticator;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.SIPRequestProcessorParent;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.IMessageHandler;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.query.QueryMessageHandler;
import com.mqttsnet.thinglinks.video.manager.record.CascadeRecordQueryManager;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import lombok.extern.slf4j.Slf4j;
import org.dom4j.Element;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

import javax.sip.InvalidArgumentException;
import javax.sip.RequestEvent;
import javax.sip.SipException;
import javax.sip.message.Response;
import java.text.ParseException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Handles a superior RecordInfo query and durably maps it to one bottom-device SN. */
@Slf4j
@Component
public class RecordInfoQueryMessageHandler extends SIPRequestProcessorParent
        implements InitializingBean, IMessageHandler {

    private static final String CMD_TYPE = CmdTypeEnum.RECORD_INFO.getValue();
    private static final DateTimeFormatter WIRE_TIME = new DateTimeFormatterBuilder()
            .appendPattern("uuuu-MM-dd'T'HH:mm:ss").toFormatter(Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);
    private static final Set<String> TYPES = Set.of("all", "time", "alarm", "manual");

    private final QueryMessageHandler queryHandlers;
    private final SuperiorPlatformRequestAuthenticator superiorRequests;
    private final SuperiorChannelAuthorizationService channelAuthorization;
    private final CascadeRecordInfoAuthorizationService mappingAuthorization;
    private final VideoDeviceService devices;
    private final CascadeRecordQueryManager queries;
    private final QueryCommander commander;
    private final TenantSipConfigProvider tenantConfigs;
    private final GbProtocolVersionResolver protocolVersions;

    public RecordInfoQueryMessageHandler(
            QueryMessageHandler queryHandlers,
            SuperiorPlatformRequestAuthenticator superiorRequests,
            SuperiorChannelAuthorizationService channelAuthorization,
            CascadeRecordInfoAuthorizationService mappingAuthorization,
            VideoDeviceService devices,
            CascadeRecordQueryManager queries,
            QueryCommander commander,
            TenantSipConfigProvider tenantConfigs,
            GbProtocolVersionResolver protocolVersions) {
        this.queryHandlers = Objects.requireNonNull(queryHandlers, "queryHandlers");
        this.superiorRequests = Objects.requireNonNull(superiorRequests, "superiorRequests");
        this.channelAuthorization = Objects.requireNonNull(channelAuthorization, "channelAuthorization");
        this.mappingAuthorization = Objects.requireNonNull(mappingAuthorization, "mappingAuthorization");
        this.devices = Objects.requireNonNull(devices, "devices");
        this.queries = Objects.requireNonNull(queries, "queries");
        this.commander = Objects.requireNonNull(commander, "commander");
        this.tenantConfigs = Objects.requireNonNull(tenantConfigs, "tenantConfigs");
        this.protocolVersions = Objects.requireNonNull(protocolVersions, "protocolVersions");
    }

    @Override
    public void afterPropertiesSet() {
        queryHandlers.addHandler(CMD_TYPE, this);
    }

    @Override
    public void handForDevice(RequestEvent evt, VideoDeviceResultVO device, Element element) {
        acknowledge((SIPRequest) evt.getRequest(), Response.FORBIDDEN,
                "device-origin RecordInfo query is unsupported");
    }

    @Override
    public void handForPlatform(RequestEvent evt, VideoPlatformInfo routedPlatform,
                                Element root) {
        SIPRequest request = (SIPRequest) evt.getRequest();
        QueryFields fields;
        try {
            fields = parse(root);
        } catch (IllegalArgumentException invalid) {
            acknowledge(request, Response.BAD_REQUEST, "invalid RecordInfo query");
            return;
        }

        CascadeRecordQuery mapping = null;
        try {
            String peerIp = peerIp(request);
            VideoPlatform platform = requireInitialPlatform(routedPlatform, peerIp, request);
            SuperiorChannelAuthorizationService.AuthorizedChannel channel =
                    channelAuthorization.requireUnique(platform, fields.exposedChannelId());
            if (channel.relationId() == null || channel.relationId() <= 0L
                    || channel.relationDeviceChannelId() == null
                    || channel.relationDeviceChannelId() <= 0L) {
                throw new SuperiorChannelAuthorizationService.AuthorizationException(
                        "channel relation identity is incomplete");
            }
            VideoDeviceResultVO device = requireBottomDevice(channel.deviceIdentification());
            TenantSipConfig local = localSnapshot(platform, tenantConfigs.resolve());
            mapping = queries.create(mappingCandidate(platform, channel, fields, peerIp, local));

            // Second authorization point is after durable mapping creation and immediately before
            // the downstream MESSAGE. Revocation here is definitely pre-send and compensates.
            mappingAuthorization.requireCurrent(mapping);
            device = requireBottomDevice(channel.deviceIdentification());
            GbProtocolAdapter adapter = protocolVersions.resolveAdapter(device);
            QueryCommander.RecordInfoQueryTransmitResult sent = commander.recordInfoQueryExplicit(
                    mapping.getDownstreamDeviceId(), mapping.getDownstreamChannelId(),
                    device.getHost(), validPort(device.getPort()) ? device.getPort() : 5060,
                    StrUtil.blankToDefault(device.getTransport(), "UDP"), adapter, local,
                    mapping.getDownstreamSn(), fields.start(), fields.end(),
                    fields.secrecy(), fields.type());
            if (sent.outcome()
                    == QueryCommander.RecordInfoQueryTransmitOutcome.DEFINITELY_NOT_SENT) {
                queries.remove(mapping);
                acknowledge(request, Response.SERVICE_UNAVAILABLE,
                        "bottom RecordInfo query unavailable");
                return;
            }
            if (sent.outcome() == QueryCommander.RecordInfoQueryTransmitOutcome.UNKNOWN) {
                // The device may still answer, so keep the mapping; however only a confirmed
                // transmit admission may complete the superior transaction with 200.
                acknowledge(request, Response.SERVICE_UNAVAILABLE,
                        "bottom RecordInfo query outcome unknown");
                return;
            }
            acknowledge(request, Response.OK, null);
        } catch (SuperiorChannelAuthorizationService.AuthorizationException
                 | SuperiorPlatformRequestAuthenticator.AuthenticationException
                 | CascadeRecordInfoAuthorizationService.AuthorizationException denied) {
            compensate(mapping);
            acknowledge(request, Response.FORBIDDEN, "RecordInfo channel authorization denied");
        } catch (RuntimeException unavailable) {
            compensate(mapping);
            log.warn("RecordInfo级联查询不可用: platformId={}, error={}",
                    routedPlatform == null ? null : routedPlatform.getId(),
                    SensitiveLogSanitizer.sanitize(unavailable.getMessage()));
            acknowledge(request, Response.SERVICE_UNAVAILABLE,
                    "RecordInfo query service unavailable");
        }
    }

    private VideoPlatform requireInitialPlatform(VideoPlatformInfo routed, String peerIp,
                                                 SIPRequest request) {
        // 判定逻辑集中在 SuperiorPlatformRequestAuthenticator：它是所有「上级发来的请求」
        // 的共同前置，散成多份副本时任何一份漏一条就是授权绕过。peerIp 由它自己取，
        // 这里的入参保留只是为了不动调用处的取值顺序。
        return superiorRequests.requireRegistered(routed, request);
    }

    private VideoDeviceResultVO requireBottomDevice(String deviceId) {
        VideoDeviceResultVO device = devices.getByDeviceIdentification(deviceId);
        if (device == null || !Boolean.TRUE.equals(device.getOnlineStatus())
                || StrUtil.isBlank(device.getHost())) {
            throw new IllegalStateException("assigned bottom device is unavailable");
        }
        return device;
    }

    private CascadeRecordQuery mappingCandidate(
            VideoPlatform platform,
            SuperiorChannelAuthorizationService.AuthorizedChannel channel,
            QueryFields fields, String peerIp, TenantSipConfig local) {
        String version = normalizeVersion(platform.getGbVersion());
        String transport = normalizeTransport(platform.getTransport());
        if (StrUtil.hasBlank(platform.getServerGbId(), platform.getServerIp(),
                platform.getDeviceGbId(), local.getSipId(), local.getEffectiveHost(),
                local.getDomain()) || !validPort(platform.getServerPort())
                || !validPort(local.getPort())) {
            throw new IllegalStateException("RecordInfo platform endpoint is incomplete");
        }
        return CascadeRecordQuery.builder()
                .tenantId(ContextUtil.getTenantId())
                .createdOrgId(ContextUtil.getCurrentCompanyId())
                .upstreamPlatformId(platform.getId())
                .upstreamPlatformGbId(platform.getServerGbId())
                .initialRegisteredPeerIp(peerIp)
                .upstreamSn(fields.upstreamSn())
                .exposedChannelId(fields.exposedChannelId())
                .downstreamDeviceId(channel.deviceIdentification())
                .downstreamChannelId(channel.channelIdentification())
                .relationId(channel.relationId())
                .relationDeviceChannelId(channel.relationDeviceChannelId())
                .localSipId(local.getSipId()).localSipHost(local.getEffectiveHost())
                .localSipPort(local.getPort()).localSipDomain(local.getDomain())
                .localSipTransport(transport)
                .upstreamGbVersion(version)
                .upstreamServerIp(platform.getServerIp())
                .upstreamServerPort(platform.getServerPort())
                .upstreamTransport(transport).build();
    }

    private TenantSipConfig localSnapshot(VideoPlatform platform, TenantSipConfig base) {
        if (base == null) throw new IllegalStateException("tenant SIP configuration is unavailable");
        String host = StrUtil.blankToDefault(platform.getSipIp(), base.getEffectiveHost());
        Integer port = validPort(platform.getSipPort()) ? platform.getSipPort() : base.getPort();
        return TenantSipConfig.builder()
                .sipId(StrUtil.blankToDefault(platform.getDeviceGbId(), base.getSipId()))
                .domain(StrUtil.blankToDefault(platform.getServerGbDomain(), base.getDomain()))
                .password(base.getPassword())
                .registerInterval(base.getRegisterInterval()).host(host).port(port).build();
    }

    private QueryFields parse(Element root) {
        if (root == null || !"Query".equals(root.getName())) {
            throw new IllegalArgumentException("RecordInfo root is not Query");
        }
        if (!CMD_TYPE.equals(exactText(root, "CmdType"))) {
            throw new IllegalArgumentException("invalid CmdType");
        }
        String sn = canonicalPositiveLong(exactText(root, "SN"), "SN");
        String exposed = required(exactText(root, "DeviceID"), "DeviceID");
        LocalDateTime start = parseTime(exactText(root, "StartTime"));
        LocalDateTime end = parseTime(exactText(root, "EndTime"));
        if (!start.isBefore(end)) throw new IllegalArgumentException("invalid time range");
        String secrecyText = exactText(root, "Secrecy");
        if (!"0".equals(secrecyText) && !"1".equals(secrecyText)) {
            throw new IllegalArgumentException("invalid Secrecy");
        }
        int secrecy = secrecyText.charAt(0) - '0';
        String type = required(exactText(root, "Type"), "Type");
        if (!TYPES.contains(type)) throw new IllegalArgumentException("invalid Type");
        return new QueryFields(sn, exposed, WIRE_TIME.format(start), WIRE_TIME.format(end),
                secrecy, type);
    }

    private String exactText(Element root, String name) {
        List<Element> matches = root.elements(name);
        if (matches.size() != 1) {
            throw new IllegalArgumentException(name + " must occur exactly once");
        }
        return matches.getFirst().getText();
    }

    private LocalDateTime parseTime(String value) {
        try {
            return LocalDateTime.parse(required(value, "time"), WIRE_TIME);
        } catch (DateTimeParseException invalid) {
            throw new IllegalArgumentException("invalid RecordInfo time", invalid);
        }
    }

    private String canonicalPositiveLong(String value, String name) {
        String text = required(value, name);
        if (text.length() > 19 || text.charAt(0) < '1' || text.charAt(0) > '9') {
            throw new IllegalArgumentException("invalid " + name);
        }
        for (int index = 1; index < text.length(); index++) {
            if (text.charAt(index) < '0' || text.charAt(index) > '9') {
                throw new IllegalArgumentException("invalid " + name);
            }
        }
        try {
            Long.parseLong(text);
        } catch (NumberFormatException overflow) {
            throw new IllegalArgumentException("invalid " + name, overflow);
        }
        return text;
    }

    private String required(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is blank");
        return value;
    }

    private String normalizeVersion(String version) {
        String value = StrUtil.blankToDefault(version, "2016").trim();
        if (!Set.of("2016", "2022").contains(value)) {
            throw new IllegalStateException("unsupported superior GB version");
        }
        return value;
    }

    private String normalizeTransport(String transport) {
        String value = StrUtil.blankToDefault(transport, "UDP").trim().toUpperCase(Locale.ROOT);
        if (!Set.of("UDP", "TCP").contains(value)) {
            throw new IllegalStateException("unsupported superior transport");
        }
        return value;
    }

    private String peerIp(SIPRequest request) {
        return superiorRequests.peerIp(request);
    }

    private boolean validPort(Integer port) {
        return port != null && port > 0 && port <= 65535;
    }

    private void compensate(CascadeRecordQuery mapping) {
        if (mapping == null) return;
        try {
            queries.remove(mapping);
        } catch (RuntimeException cleanupFailure) {
            log.warn("RecordInfo未发送mapping补偿失败，等待TTL: queryId={}", mapping.getQueryId());
        }
    }

    private void acknowledge(SIPRequest request, int status, String reason) {
        try {
            if (reason == null) responseAck(request, status);
            else responseAck(request, status, reason);
        } catch (SipException | InvalidArgumentException | ParseException failure) {
            log.warn("RecordInfo SIP应答失败: status={}, error={}", status,
                    SensitiveLogSanitizer.sanitize(failure.getMessage()));
        }
    }

    private record QueryFields(String upstreamSn, String exposedChannelId,
                               String start, String end, int secrecy, String type) {
    }
}
