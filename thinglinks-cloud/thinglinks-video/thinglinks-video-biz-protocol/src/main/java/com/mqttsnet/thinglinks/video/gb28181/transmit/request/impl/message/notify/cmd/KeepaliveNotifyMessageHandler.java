package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.notify.cmd;

import cn.hutool.core.date.DateUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.cache.VideoDeviceCacheVO;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.CmdTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.event.listener.DeviceAutoQueryService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.SIPRequestProcessorParent;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.IMessageHandler;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.notify.NotifyMessageHandler;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.utils.clock.VideoStatusEventClock;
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

import static com.mqttsnet.thinglinks.video.utils.gb28181.XmlUtil.getText;

/**
 * 设备保活通知处理器。
 * 处理设备发送的 Keepalive 心跳消息，更新设备在线状态和最近心跳时间。
 * 同时同步更新 Redis 缓存，保证缓存与 DB 一致。
 *
 * GB/T 28181-2016 Section 9.4: 设备通过周期性发送 Keepalive 消息维持注册状态。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Component
public class KeepaliveNotifyMessageHandler extends SIPRequestProcessorParent implements InitializingBean, IMessageHandler {

    private final String cmdType = CmdTypeEnum.KEEPALIVE.getValue();

    @Autowired
    private NotifyMessageHandler notifyMessageHandler;

    @Autowired
    private VideoDeviceService videoDeviceService;

    @Autowired
    private VideoCacheDataHelper videoCacheDataHelper;

    @Autowired
    private DeviceAutoQueryService deviceAutoQueryService;

    /** 目录补偿的最小重试间隔：设备始终不应答时，不要每个心跳周期都重发查询。 */
    private static final long CATALOG_BACKFILL_MIN_INTERVAL_MILLIS = 5 * 60 * 1000L;

    @Override
    public void afterPropertiesSet() throws Exception {
        notifyMessageHandler.addHandler(cmdType, this);
    }

    @Override
    public void handForDevice(RequestEvent evt, VideoDeviceResultVO deviceInfo, Element element) {
        if (deviceInfo == null) {
            log.warn("[Keepalive] 设备信息为空，忽略心跳");
            return;
        }

        // 回复 200 OK
        try {
            responseAck((SIPRequest) evt.getRequest(), Response.OK);
        } catch (SipException | InvalidArgumentException | ParseException e) {
            log.error("[Keepalive回复失败] 设备: {}, 错误: {}", deviceInfo.getDeviceIdentification(), e.getMessage());
        }

        // 解析状态 —— GB/T 28181-2016 §9.4 定义 OK/ERROR，非标设备偶尔见 OFF
        String status = getText(element, "Status");
        String deviceIdentification = deviceInfo.getDeviceIdentification();
        // OFF 直接视为离线；其他值（包括 ERROR）视为在线但有内部故障
        boolean isOnline = !"OFF".equalsIgnoreCase(status);
        boolean isOk = "OK".equalsIgnoreCase(status);
        String now = DateUtil.now();

        if (isOk) {
            log.info("[Keepalive] 设备: {}, Status=OK, 落库在线状态={}", deviceIdentification, isOnline);
        } else {
            // Status != OK 会在日志里显著标注，方便运维排查（常见 ERROR 带 DeviceErrorStatusList）
            log.warn("[Keepalive] 设备: {}, Status={} (非OK心跳)", deviceIdentification, status);
        }

        // 1. 更新 DB。心跳是设备"确实还活着"的真实事件，带因果时钟做 CAS 单调写：
        //    只有严格新于库内记录的事件才能改写状态，迟到的旧事件会被丢弃，
        //    超时探活那类推断也盖不掉它。
        videoDeviceService.updateDeviceLiveness(
                deviceIdentification, now, isOnline, VideoStatusEventClock.next());

        // 2. 同步更新 Redis 缓存
        try {
            VideoDeviceCacheVO cacheVO = videoCacheDataHelper.getDeviceInfo(deviceIdentification);
            if (cacheVO != null) {
                cacheVO.setLastKeepaliveTime(now);
                cacheVO.setOnlineStatus(isOnline);
                videoCacheDataHelper.setDeviceInfo(cacheVO);
            }
        } catch (Exception e) {
            log.warn("[Keepalive] 设备: {}, Redis缓存更新失败: {}", deviceIdentification, e.getMessage());
        }

        // 3. 把心跳 Status / 错误详情落到 protocol_config（按需合并，不影响其他字段）
        try {
            patchKeepaliveToProtocolConfig(deviceIdentification, status, isOk, element, now);
        } catch (Exception e) {
            log.warn("[Keepalive] 设备: {}, 心跳详情回写 protocol_config 失败: {}", deviceIdentification, e.getMessage());
        }

        // 4. 目录补偿。心跳是唯一能兜住这个场景的入口：平台重启后，仍在注册有效期内的老设备
        //    不会再发 REGISTER，只发心跳；若此前从未成功同步过目录，不在这里补一次，就要等到
        //    下一个注册周期（可能长达一小时）通道表才会有数据。
        try {
            backfillCatalogIfNeverSynced(deviceInfo, now);
        } catch (Exception e) {
            log.warn("[Keepalive] 设备: {}, 目录补偿失败: {}", deviceIdentification, e.getMessage());
        }
    }

    /**
     * 设备从未成功同步过目录时，借这次心跳补发一次 DeviceInfo/Catalog 查询。
     *
     * <p>以 {@code catalogSyncTime}（应答时间）判断是否同步过，以
     * {@code catalogSyncAttemptTime}（发起时间）限流；两者都写在 protocol_config 里，
     * 集群内各实例看到的是同一份状态。
     */
    private void backfillCatalogIfNeverSynced(VideoDeviceResultVO deviceInfo, String now) {
        VideoDeviceProtocolConfig config = deviceInfo.getProtocolConfig();
        if (config != null && StrUtil.isNotBlank(config.getCatalogSyncTime())) {
            return;
        }
        String lastAttempt = config == null ? null : config.getCatalogSyncAttemptTime();
        if (StrUtil.isNotBlank(lastAttempt)
                && System.currentTimeMillis() - DateUtil.parse(lastAttempt).getTime()
                < CATALOG_BACKFILL_MIN_INTERVAL_MILLIS) {
            return;
        }
        TenantSipConfig tenantConfig = TenantSipConfigHolder.get();
        if (tenantConfig == null) {
            return;
        }
        log.info("[Keepalive] 设备: {} 尚未同步过目录，借这次心跳补发一次查询",
                deviceInfo.getDeviceIdentification());
        // 先记发起时间再发查询：查询失败也要限流，否则每个心跳都会重试。
        videoDeviceService.patchProtocolConfig(deviceInfo.getDeviceIdentification(),
                VideoDeviceProtocolConfig.builder().catalogSyncAttemptTime(now).build());
        deviceAutoQueryService.autoQueryDevice(deviceInfo, tenantConfig);
    }

    /**
     * 写心跳元数据到 {@code protocol_config}：
     * <ul>
     *   <li>{@code lastKeepaliveStatus} - 每次都更新，正常/异常都记</li>
     *   <li>{@code lastKeepaliveErrorDetail} / {@code lastKeepaliveErrorTime} - 仅 Status != OK 时更新</li>
     * </ul>
     * 正常心跳不记 Info 细节，避免高频写 DB + 数据冗余。
     */
    private void patchKeepaliveToProtocolConfig(String deviceIdentification, String status,
                                                boolean isOk, Element root, String now) {
        VideoDeviceProtocolConfig.VideoDeviceProtocolConfigBuilder patch = VideoDeviceProtocolConfig.builder()
                .lastKeepaliveStatus(status);
        if (!isOk) {
            String infoJson = serializeInfoElement(root.element("Info"));
            patch.lastKeepaliveErrorDetail(infoJson).lastKeepaliveErrorTime(now);
        }
        videoDeviceService.patchProtocolConfig(deviceIdentification, patch.build());
    }

    /**
     * 把 {@code <Info>} 子节点序列化成紧凑 JSON 字符串。
     * <p>直接用 Hutool 的 {@link JSONUtil#xmlToJson}，自动处理嵌套、同名子元素合并为数组，
     * 不手写递归。典型内容：{@code <DeviceErrorStatusList><DeviceErrorStatus>...:123</DeviceErrorStatus>}。
     * 解析失败或节点空时返回 null。
     */
    private String serializeInfoElement(Element info) {
        if (info == null) {
            return null;
        }
        try {
            var json = JSONUtil.xmlToJson(info.asXML());
            return json == null || json.isEmpty() ? null : json.toString();
        } catch (Exception e) {
            log.warn("[Keepalive] Info 节点序列化失败，忽略: {}", e.getMessage());
            return null;
        }
    }

    @Override
    public void handForPlatform(RequestEvent evt, VideoPlatformInfo parentPlatform, Element element) {
        log.info("[Keepalive-Platform] 收到平台级联保活消息");
    }
}
