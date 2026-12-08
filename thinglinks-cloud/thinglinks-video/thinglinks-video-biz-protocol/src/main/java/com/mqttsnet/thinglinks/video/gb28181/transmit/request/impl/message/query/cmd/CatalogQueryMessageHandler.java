package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.query.cmd;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatformChannel;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.CmdTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformRegisterService;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapterFactory;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.SIPRequestProcessorParent;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.IMessageHandler;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.query.QueryMessageHandler;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformChannelService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import lombok.extern.slf4j.Slf4j;
import org.dom4j.Element;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import javax.sip.InvalidArgumentException;
import javax.sip.RequestEvent;
import javax.sip.SipException;
import javax.sip.header.CallIdHeader;
import javax.sip.message.Request;
import javax.sip.message.Response;
import java.text.ParseException;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;

/**
 *
 * @author mqttsnet
 */
@Slf4j
@Component
public class CatalogQueryMessageHandler extends SIPRequestProcessorParent implements InitializingBean, IMessageHandler {

    private static final int MAX_CATALOG_ITEMS_PER_PACKET = 8;

    private final String cmdType = CmdTypeEnum.CATALOG.getValue();

    @Autowired
    private QueryMessageHandler queryMessageHandler;

    @Autowired
    private VideoPlatformChannelService videoPlatformChannelService;

    @Autowired
    private VideoChannelService videoChannelService;

    @Autowired
    private PlatformRegisterService platformRegisterService;

    @Autowired
    private GbProtocolAdapterFactory gbProtocolAdapterFactory;

    @Autowired
    private TenantSipConfigProvider tenantSipConfigProvider;

    @Autowired
    private SipMessageBuilder sipMessageBuilder;

    @Autowired
    private SIPSender sipSender;

    @Autowired
    private ContextAwareExecutor contextAwareExecutor;

    @Autowired
    @Qualifier("videoDefaultExecutor")
    private ThreadPoolExecutor videoDefaultExecutor;


    @Override
    public void afterPropertiesSet() throws Exception {
        queryMessageHandler.addHandler(cmdType, this);
    }

    @Override
    public void handForDevice(RequestEvent evt, VideoDeviceResultVO deviceInfoResultDTO, Element element) {
        try {
            // 回复200 OK
            responseAck((SIPRequest) evt.getRequest(), Response.FORBIDDEN);
        } catch (SipException | InvalidArgumentException | ParseException ignored) {
        }
    }

    @Override
    public void handForPlatform(RequestEvent evt, VideoPlatformInfo platform, Element rootElement) {
        SIPRequest request = (SIPRequest) evt.getRequest();
        String peerIp = peerIp(request);
        if (platform == null || platform.getId() == null
                || !platformRegisterService.isRegisteredPeer(platform.getId(), peerIp)) {
            acknowledge(request, Response.FORBIDDEN, "superior platform is not registered");
            return;
        }

        String sn = text(rootElement, "SN");
        String targetDeviceId = text(rootElement, "DeviceID");
        if (!isCanonicalPositiveNumber(sn)
                || StrUtil.isBlank(platform.getDeviceGBId())
                || !platform.getDeviceGBId().equals(targetDeviceId)) {
            acknowledge(request, Response.BAD_REQUEST, "invalid Catalog query");
            return;
        }

        GbProtocolAdapter adapter;
        TenantSipConfig tenantConfig;
        try {
            adapter = gbProtocolAdapterFactory.getAdapterByValue(platform.getGbVersion());
            // Resolve while handlerTenantId's exact TenantSipConfigHolder is still installed. The
            // context executor does not propagate that custom ThreadLocal, so the worker must receive
            // this request-scoped snapshot instead of re-querying the tenant's default SIP config.
            tenantConfig = cascadeTenantConfig(platform, tenantSipConfigProvider.resolve());
            validateEndpoint(platform, tenantConfig);
        } catch (RuntimeException unavailable) {
            log.warn("[国标级联] Catalog 应答前置配置不可用: platformId={}, error={}",
                    platform.getId(), SensitiveLogSanitizer.sanitize(unavailable.getMessage()));
            acknowledge(request, Response.SERVICE_UNAVAILABLE, "Catalog response configuration unavailable");
            return;
        }

        try {
            responseAck((SIPRequest) evt.getRequest(), Response.OK);
        } catch (SipException | InvalidArgumentException | ParseException e) {
            log.warn("[国标级联] Catalog SIP 200 回复失败: platformId={}, error={}",
                    platform.getId(), e.getMessage());
            return;
        }
        try {
            CompletableFuture<Void> task = contextAwareExecutor.executeWithContext(() -> {
                sendCatalogResponses(platform, sn, peerIp, adapter, tenantConfig);
                return null;
            }, videoDefaultExecutor);
            task.exceptionally(failure -> {
                log.warn("[国标级联] Catalog 异步应答失败: platformId={}, error={}",
                        platform.getId(), rootMessage(failure));
                return null;
            });
        } catch (RuntimeException rejected) {
            log.warn("[国标级联] Catalog 异步任务提交失败: platformId={}, error={}",
                    platform.getId(), rejected.getMessage());
        }
    }

    private void sendCatalogResponses(VideoPlatformInfo platform,
                                      String sn,
                                      String peerIp,
                                      GbProtocolAdapter adapter,
                                      TenantSipConfig tenantConfig) {
        // Registration may expire between SIP 200 and execution on the worker pool.
        if (!platformRegisterService.isRegisteredPeer(platform.getId(), peerIp)) {
            log.warn("[国标级联] Catalog 应答取消，平台注册态已失效: platformId={}", platform.getId());
            return;
        }

        List<GbProtocolAdapter.CatalogItem> items = loadAssignedCatalogItems(platform);
        int total = items.size();
        if (total == 0) {
            sendPacket(platform, sn, total, List.of(), peerIp, adapter, tenantConfig);
            return;
        }

        int packetSize = packetSize(platform.getCatalogGroup());
        for (int offset = 0; offset < total; offset += packetSize) {
            int end = Math.min(offset + packetSize, total);
            if (!sendPacket(platform, sn, total, items.subList(offset, end),
                    peerIp, adapter, tenantConfig)) {
                return;
            }
        }
    }

    private List<GbProtocolAdapter.CatalogItem> loadAssignedCatalogItems(VideoPlatformInfo platform) {
        List<VideoPlatformChannel> relations = videoPlatformChannelService.listByPlatformId(platform.getId());
        if (relations == null || relations.isEmpty()) {
            return List.of();
        }

        List<VideoPlatformChannel> eligibleRelations = relations.stream()
                .filter(Objects::nonNull)
                .filter(relation -> Objects.equals(platform.getId(), relation.getPlatformId()))
                .filter(relation -> !isDeleted(relation.getDeleted()))
                .filter(relation -> relation.getDeviceChannelId() != null)
                .toList();
        if (eligibleRelations.isEmpty()) {
            return List.of();
        }

        Set<Long> channelIds = new LinkedHashSet<>();
        eligibleRelations.forEach(relation -> channelIds.add(relation.getDeviceChannelId()));
        List<VideoChannel> channels = videoChannelService.listByIds(new ArrayList<>(channelIds));
        Map<Long, VideoChannel> channelById = new LinkedHashMap<>();
        if (channels != null) {
            channels.stream()
                    .filter(Objects::nonNull)
                    .filter(channel -> channel.getId() != null)
                    .filter(channel -> !isDeleted(channel.getDeleted()))
                    .forEach(channel -> channelById.putIfAbsent(channel.getId(), channel));
        }

        Map<String, GbProtocolAdapter.CatalogItem> byExposedId = new LinkedHashMap<>();
        for (VideoPlatformChannel relation : eligibleRelations) {
            VideoChannel channel = channelById.get(relation.getDeviceChannelId());
            if (channel == null || !matchesRelationSnapshot(relation, channel)) {
                continue;
            }
            String exposedId = StrUtil.blankToDefault(
                    StrUtil.trim(relation.getCustomGbId()), channel.getChannelIdentification());
            if (StrUtil.isBlank(exposedId)) {
                continue;
            }
            String exposedName = StrUtil.blankToDefault(
                    StrUtil.trim(relation.getCustomName()), channel.getChannelName());
            exposedName = StrUtil.blankToDefault(exposedName, exposedId);
            byExposedId.putIfAbsent(exposedId, new GbProtocolAdapter.CatalogItem(
                    exposedId,
                    exposedName,
                    channel.getManufacturer(),
                    channel.getModel(),
                    channel.getRegionCode(),
                    channel.getFullAddress(),
                    platform.getDeviceGBId(),
                    0,
                    1,
                    channel.getSecrecy(),
                    Boolean.TRUE.equals(channel.getOnlineStatus()) ? "ON" : "OFF",
                    channel.getLongitude(),
                    channel.getLatitude()));
        }
        return List.copyOf(byExposedId.values());
    }

    private boolean sendPacket(VideoPlatformInfo platform,
                               String sn,
                               int total,
                               List<GbProtocolAdapter.CatalogItem> packet,
                               String peerIp,
                               GbProtocolAdapter adapter,
                               TenantSipConfig tenantConfig) {
        // Narrow the registration TOCTOU window after the DB batch query and before every packet.
        if (!platformRegisterService.isRegisteredPeer(platform.getId(), peerIp)) {
            log.warn("[国标级联] Catalog 分包发送取消，平台注册态已失效: platformId={}", platform.getId());
            return false;
        }
        validateEndpoint(platform, tenantConfig);
        String xml = adapter.buildCatalogResponseXml(sn, platform.getDeviceGBId(), total, packet);
        String transport = StrUtil.blankToDefault(platform.getTransport(), "UDP");
        String localHost = tenantConfig.getEffectiveHost();
        CallIdHeader callId = sipSender.getNewCallIdHeader(localHost, transport);
        if (callId == null) {
            throw new IllegalStateException("Catalog response Call-ID is unavailable");
        }
        try {
            Request message = sipMessageBuilder.buildMessageRequest(
                    platform.getServerGBId(), platform.getServerIp(), platform.getServerPort(),
                    transport, xml, callId, tenantConfig, adapter.getEncoding());
            sipSender.transmitRequest(localHost, message);
            log.info("[国标级联] Catalog 应答发送: platformId={}, total={}, packetSize={}, callId={}",
                    platform.getId(), total, packet.size(), callId.getCallId());
            return true;
        } catch (Exception e) {
            throw new IllegalStateException("Catalog response send failed", e);
        }
    }

    private TenantSipConfig cascadeTenantConfig(VideoPlatformInfo platform, TenantSipConfig base) {
        if (base == null) {
            throw new IllegalStateException("Tenant SIP configuration is unavailable");
        }
        String localHost = StrUtil.blankToDefault(platform.getSipIp(), base.getEffectiveHost());
        Integer localPort = validPort(platform.getSipPort()) ? platform.getSipPort() : base.getPort();
        return TenantSipConfig.builder()
                .sipId(StrUtil.blankToDefault(platform.getDeviceGBId(), base.getSipId()))
                .domain(StrUtil.blankToDefault(platform.getServerGBDomain(), base.getDomain()))
                .password(base.getPassword())
                .registerInterval(base.getRegisterInterval())
                .host(localHost)
                .port(localPort)
                .build();
    }

    private void validateEndpoint(VideoPlatformInfo platform, TenantSipConfig tenantConfig) {
        if (StrUtil.isBlank(platform.getServerGBId())
                || StrUtil.isBlank(platform.getServerIp())
                || !validPort(platform.getServerPort())
                || StrUtil.isBlank(platform.getDeviceGBId())
                || StrUtil.isBlank(tenantConfig.getEffectiveHost())
                || !validPort(tenantConfig.getPort())) {
            throw new IllegalStateException("Catalog response endpoint is incomplete");
        }
    }

    private boolean matchesRelationSnapshot(VideoPlatformChannel relation, VideoChannel channel) {
        return (StrUtil.isBlank(relation.getDeviceIdentification())
                || Objects.equals(relation.getDeviceIdentification(), channel.getDeviceIdentification()))
                && (StrUtil.isBlank(relation.getChannelIdentification())
                || Objects.equals(relation.getChannelIdentification(), channel.getChannelIdentification()));
    }

    private int packetSize(int configured) {
        return configured <= 0
                ? MAX_CATALOG_ITEMS_PER_PACKET
                : Math.min(configured, MAX_CATALOG_ITEMS_PER_PACKET);
    }

    private boolean isDeleted(Integer deleted) {
        return deleted != null && deleted != 0;
    }

    private boolean validPort(Integer port) {
        return port != null && port > 0 && port <= 65535;
    }

    private String peerIp(SIPRequest request) {
        InetAddress peer = request == null ? null : request.getPeerPacketSourceAddress();
        return peer == null ? null : peer.getHostAddress();
    }

    private String text(Element root, String name) {
        if (root == null || !"Query".equals(root.getName())) {
            return null;
        }
        Element child = root.element(name);
        return child == null ? null : StrUtil.trim(child.getText());
    }

    private boolean isCanonicalPositiveNumber(String value) {
        if (StrUtil.isBlank(value) || value.length() > 19
                || value.charAt(0) < '1' || value.charAt(0) > '9') {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            char digit = value.charAt(index);
            if (digit < '0' || digit > '9') {
                return false;
            }
        }
        // Catalog rounds use Redis INCR and therefore a positive signed-64-bit SN. Exact parsing
        // rejects values above Long.MAX_VALUE before SIP 200/async work.
        try {
            Long.parseLong(value);
            return true;
        } catch (NumberFormatException overflow) {
            return false;
        }
    }

    private void acknowledge(SIPRequest request, int status, String reason) {
        try {
            responseAck(request, status, reason);
        } catch (SipException | InvalidArgumentException | ParseException e) {
            log.warn("[国标级联] Catalog 拒绝应答发送失败: status={}, error={}", status, e.getMessage());
        }
    }

    private String rootMessage(Throwable failure) {
        Throwable current = failure;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage();
    }
}
