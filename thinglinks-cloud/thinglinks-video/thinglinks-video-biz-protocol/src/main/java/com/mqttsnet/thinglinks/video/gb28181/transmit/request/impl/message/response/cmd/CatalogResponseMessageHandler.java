package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response.cmd;

import cn.hutool.core.date.DateUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.CmdTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.SIPRequestProcessorParent;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.CatalogChannelParser;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.IMessageHandler;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response.ResponseMessageHandler;
import com.mqttsnet.thinglinks.video.manager.device.CatalogSyncManager;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.utils.gb28181.XmlUtil;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.enumeration.device.DeviceRoleEnum;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import lombok.extern.slf4j.Slf4j;
import org.dom4j.Element;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.sip.InvalidArgumentException;
import javax.sip.RequestEvent;
import javax.sip.SipException;
import javax.sip.message.Response;
import java.text.ParseException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 目录查询应答消息处理器。
 *
 * <p>只接受 {@code Response/Catalog} 全量应答。语法与批次内容在进入
 * {@link CatalogSyncManager} 前完成严格校验；Manager 在设备 guard 内负责轮次接受、
 * DB-before-Hash 持久化及唯一收尾。</p>
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Component
public class CatalogResponseMessageHandler extends SIPRequestProcessorParent implements InitializingBean, IMessageHandler {

    private static final String ROOT_RESPONSE = "Response";
    private final String cmdType = CmdTypeEnum.CATALOG.getValue();

    @Autowired
    private ResponseMessageHandler responseMessageHandler;

    @Autowired
    private VideoChannelService videoChannelService;

    @Autowired
    private VideoDeviceService videoDeviceService;

    @Autowired
    private CatalogSyncManager catalogSyncManager;

    @Override
    public void afterPropertiesSet() {
        responseMessageHandler.addHandler(cmdType, this);
    }

    @Override
    public void handForDevice(RequestEvent evt, VideoDeviceResultVO deviceInfo, Element element) {
        log.info("接收到Catalog应答消息");
        if (deviceInfo == null) {
            return;
        }
        acknowledge(evt);

        String deviceIdentification = deviceInfo.getDeviceIdentification();
        String rootName = element == null ? null : element.getName();
        String receivedCmdType = element == null ? null : XmlUtil.getText(element, "CmdType");
        if (StrUtil.isBlank(deviceIdentification)
                || !ROOT_RESPONSE.equals(rootName)
                || !cmdType.equals(receivedCmdType)) {
            log.warn("[Catalog全量] 拒绝错误根节点或CmdType: device={}, root={}, cmdType={}",
                    deviceIdentification, rootName, receivedCmdType);
            return;
        }

        String sn = canonicalPositiveLong(XmlUtil.getText(element, "SN"));
        Integer sumNum = canonicalNonNegativeInt(XmlUtil.getText(element, "SumNum"));
        if (sn == null || sumNum == null) {
            log.warn("[Catalog全量] 拒绝非法SN/SumNum: device={}, sn={}, sumNum={}",
                    deviceIdentification, XmlUtil.getText(element, "SN"), XmlUtil.getText(element, "SumNum"));
            return;
        }

        if (exceedsAutoRegisterChannelLimit(deviceInfo, sumNum)) {
            return;
        }

        Element deviceList = element.element("DeviceList");
        if (sumNum == 0 && deviceList != null && deviceList.elementIterator("Item").hasNext()) {
            log.warn("[Catalog全量] 零通道快照包含目录项，拒绝矛盾响应: device={}, sn={}",
                    deviceIdentification, sn);
            return;
        }

        Batch batch = sumNum == 0 ? Batch.empty() : parsePositiveBatch(deviceIdentification, element);
        if (sumNum > 0 && batch.channels().isEmpty()) {
            log.warn("[Catalog全量] 正数快照缺少有效通道，不冻结轮次: device={}, sn={}, sumNum={}",
                    deviceIdentification, sn, sumNum);
            return;
        }

        try {
            CatalogSyncManager.ResponseDecision<CatalogSyncManager.FinalizationDecision<Void>> decision =
                    catalogSyncManager.withAcceptedResponse(deviceIdentification, sn, sumNum, accepted -> {
                        if (accepted.sumNum() > 0) {
                            accepted.persistBatch(batch.fields(), () -> {
                                int synced = videoChannelService.syncChannels(
                                        deviceIdentification, batch.channels());
                                log.info("[Catalog全量] DB批次完成: device={}, sn={}, count={}",
                                        deviceIdentification, accepted.sn(), synced);
                            });
                        }
                        return accepted.finalizeIfReady(alive -> {
                            videoDeviceService.finalizeCatalogSync(
                                    deviceIdentification, alive, accepted.sumNum(), DateUtil.now());
                            return null;
                        });
                    });
            logResponseDecision(deviceIdentification, sn, decision);
        } catch (Exception failure) {
            log.error("[Catalog全量] 处理失败: device={}, sn={}, sumNum={}",
                    deviceIdentification, sn, sumNum, failure);
        }
    }

    private void acknowledge(RequestEvent evt) {
        try {
            responseAck((SIPRequest) evt.getRequest(), Response.OK);
        } catch (SipException | InvalidArgumentException | ParseException failure) {
            log.error("[命令发送失败] 目录查询应答回复200OK: {}", failure.getMessage());
        }
    }

    /**
     * 自动建档的设备报了平台量级的通道数就挂起同步。
     * <p>
     * 未登记的编号拿租户共享口令能注册成一台"设备"，身份判定挡不住它——REGISTER 报文里没有
     * 任何字段能证明对端是什么。但目录骗不了人：一台真摄像机不会报几百个通道，一个伪装成设备的
     * 下级平台一定会。超限就停在这里，让管理员确认要不要把它登记成下级平台（登记后角色是
     * PLATFORM，本闸门不再对它生效）。
     * <p>只挂起同步，不动设备在线状态：设备本身可能是好的，误判的代价应该是"目录没同步"，
     * 而不是"设备掉线"。
     */
    private boolean exceedsAutoRegisterChannelLimit(VideoDeviceResultVO deviceInfo, int sumNum) {
        if (DeviceRoleEnum.isPlatform(deviceInfo.getDeviceRole())) {
            return false;
        }
        TenantSipConfig sipConfig = TenantSipConfigHolder.get();
        if (sipConfig == null) {
            return false;
        }
        int limit = sipConfig.effectiveAutoRegisterChannelLimit();
        if (sumNum <= limit) {
            return false;
        }
        log.warn("[Catalog全量] 通道数超出自动建档上限，挂起同步: device={}, sumNum={}, limit={}。"
                        + "若这确实是一个下级平台，请在下级平台管理里登记该编号并设置独立口令；"
                        + "若是大路数 NVR，请调高该 SIP 配置的通道数上限。",
                deviceInfo.getDeviceIdentification(), sumNum, limit);
        return true;
    }

    private Batch parsePositiveBatch(String deviceIdentification, Element root) {
        Element deviceList = root.element("DeviceList");
        if (deviceList == null) {
            return Batch.empty();
        }
        Map<String, VideoChannel> channelsById = new LinkedHashMap<>();
        Iterator<Element> items = deviceList.elementIterator("Item");
        while (items.hasNext()) {
            Element item = items.next();
            String channelIdentification = XmlUtil.getText(item, "DeviceID");
            if (StrUtil.isBlank(channelIdentification)) {
                log.warn("[Catalog全量] 跳过空DeviceID目录项: device={}", deviceIdentification);
                continue;
            }
            try {
                channelsById.put(channelIdentification,
                        CatalogChannelParser.parseItem(deviceIdentification, item));
            } catch (Exception parseFailure) {
                log.warn("[Catalog全量] 跳过非法目录项: device={}, channel={}",
                        deviceIdentification, channelIdentification, parseFailure);
            }
        }
        if (channelsById.isEmpty()) {
            return Batch.empty();
        }
        Map<String, String> fields = new LinkedHashMap<>();
        channelsById.keySet().forEach(channel -> fields.put(channel, channel));
        return new Batch(List.copyOf(channelsById.values()), fields);
    }

    private void logResponseDecision(
            String deviceIdentification,
            String sn,
            CatalogSyncManager.ResponseDecision<CatalogSyncManager.FinalizationDecision<Void>> decision) {
        if (decision == null) {
            log.warn("[Catalog全量] Manager返回空决策: device={}, sn={}", deviceIdentification, sn);
            return;
        }
        switch (decision.status()) {
            case ACCEPTED -> {
                log.info("[Catalog全量] 响应已接受: device={}, sn={}, freeze={}",
                        deviceIdentification, sn, decision.freeze());
                logFinalizationDecision(deviceIdentification, sn, decision.value());
            }
            case INVALID -> log.warn("[Catalog全量] Manager拒绝非法响应: device={}, sn={}",
                    deviceIdentification, sn);
            case STALE -> log.warn("[Catalog全量] 忽略过期轮次: device={}, sn={}",
                    deviceIdentification, sn);
            case CONFLICT -> log.warn("[Catalog全量] SumNum冲突: device={}, sn={}",
                    deviceIdentification, sn);
            case COMPLETED -> log.info("[Catalog全量] 忽略已完成轮次的迟到包: device={}, sn={}",
                    deviceIdentification, sn);
            case FINALIZATION_FAILED -> log.error("[Catalog全量] 轮次此前收尾失败，等待新一轮恢复: device={}, sn={}",
                    deviceIdentification, sn);
        }
    }

    private void logFinalizationDecision(
            String deviceIdentification,
            String sn,
            CatalogSyncManager.FinalizationDecision<Void> decision) {
        if (decision == null) {
            log.warn("[Catalog全量] 接受响应但无收尾决策: device={}, sn={}", deviceIdentification, sn);
            return;
        }
        switch (decision.status()) {
            case NOT_READY -> log.info("[Catalog全量] 批次尚未齐全: device={}, sn={}", deviceIdentification, sn);
            case COMPLETED_NOW -> log.info("[Catalog全量] 本轮收尾完成: device={}, sn={}, cleanup={}",
                    deviceIdentification, sn, decision.cleanupSucceeded());
            case ALREADY_COMPLETED -> log.info("[Catalog全量] 本轮已由其他候选收尾: device={}, sn={}",
                    deviceIdentification, sn);
            case FINALIZATION_FAILED -> log.error("[Catalog全量] 本轮收尾标记处于失败状态: device={}, sn={}",
                    deviceIdentification, sn);
            case STALE -> log.warn("[Catalog全量] 收尾前轮次已失效: device={}, sn={}",
                    deviceIdentification, sn);
        }
    }

    private static String canonicalPositiveLong(String raw) {
        if (raw == null || !raw.matches("[1-9][0-9]*")) {
            return null;
        }
        try {
            long parsed = Long.parseLong(raw);
            return parsed > 0 && Long.toString(parsed).equals(raw) ? raw : null;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static Integer canonicalNonNegativeInt(String raw) {
        if (raw == null || !("0".equals(raw) || raw.matches("[1-9][0-9]*"))) {
            return null;
        }
        try {
            int parsed = Integer.parseInt(raw);
            return Integer.toString(parsed).equals(raw) ? parsed : null;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    @Override
    public void handForPlatform(RequestEvent evt, VideoPlatformInfo parentPlatform, Element rootElement) {
        // 上级平台目录查询由级联入口处理，设备目录响应不在此处重复转发。
    }

    private record Batch(List<VideoChannel> channels, Map<String, String> fields) {
        private static Batch empty() {
            return new Batch(List.of(), Map.of());
        }
    }
}
