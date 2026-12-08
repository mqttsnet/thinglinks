package com.mqttsnet.thinglinks.video.service.device.impl;

import cn.hutool.core.date.DateUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.cache.VideoDeviceCacheVO;
import com.mqttsnet.thinglinks.video.device.common.DeviceKeepaliveResult;
import com.mqttsnet.thinglinks.video.dto.device.event.DeviceInfoOfflineEvent;
import com.mqttsnet.thinglinks.video.constants.VideoDeviceDefaults;
import com.mqttsnet.thinglinks.video.service.device.DeviceKeepaliveTimeoutService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.vo.update.device.VideoDeviceUpdateVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.mqttsnet.thinglinks.video.utils.clock.VideoStatusEventClock;

/**
 * 设备心跳超时检测服务实现。
 * <p>
 * 以 DB（video_device.online_status=true）为权威候选集，对每台在线设备优先
 * 从 Redis 读取热心跳时间，缓存缺失时回退到 DB 字段。检测到超时后：
 * 1. 更新 DB 在线状态
 * 2. 更新 Redis 缓存
 * 3. 发布离线事件（触发 WebSocket 推送等）
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-04-12
 */
@Slf4j
@Service
@RequiredArgsConstructor
@DS(DsConstant.BASE_TENANT)
public class DeviceKeepaliveTimeoutServiceImpl implements DeviceKeepaliveTimeoutService {

    private final VideoCacheDataHelper videoCacheDataHelper;
    private final com.mqttsnet.thinglinks.video.service.device.VideoDeviceService videoDeviceService;
    private final ApplicationEventPublisher eventPublisher;

    /** 与建档时写入的默认值同源，避免"页面写着一个值、实际按另一个值判超时"。 */
    private static final int DEFAULT_KEEPALIVE_INTERVAL = VideoDeviceDefaults.KEEPALIVE_INTERVAL_SECONDS;
    private static final int DEFAULT_KEEPALIVE_TIMEOUT_COUNT = VideoDeviceDefaults.KEEPALIVE_TIMEOUT_COUNT;

    @Override
    /**
     * 扫描本租户的在线设备，把心跳已经超时的置为离线。
     *
     * <p>是否超时只看数据库里的 {@code last_keepalive_time}：心跳由 video-server 显式写库，
     * 缓存只是它的投影，可能是另一份陈旧条目，用缓存判定会把心跳正常的设备误判离线。
     *
     * <p>心跳时间解析不出来时保持在线并告警，不按超时处理——那是数据或格式问题，
     * 不是"设备不在了"的证据。判成超时的话，格式一变就会把全量设备刷成离线，
     * 代价远大于漏判一台。
     *
     * <p>置离线经 {@code updateDeviceLiveness} 的 HLC CAS 写入，与心跳公平竞争：
     * 判定期间若有心跳落库，本次写入会被拒绝，此时连带跳过缓存刷新与离线事件，
     * 避免出现"库里在线、前端却显示离线"。
     *
     * @param tenantId 租户编号，必须为正数
     * @return 本轮的扫描与处理计数
     */
    public DeviceKeepaliveResult checkTimeoutForTenant(Long tenantId) {
        requirePositive(tenantId, "tenantId");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        try {
            ContextUtil.remove();
            MDC.clear();
            ContextUtil.setTenantId(tenantId);
            MDC.put(ContextConstants.TENANT_ID_HEADER, String.valueOf(tenantId));
            List<VideoDeviceResultVO> onlineDevices = Optional
                    .ofNullable(videoDeviceService.listOnlineDevices())
                    .orElseGet(List::of);
            int processed = 0;
            int timedOut = 0;
            int succeeded = 0;
            int failed = 0;
            long now = System.currentTimeMillis();
            for (VideoDeviceResultVO dbDevice : onlineDevices) {
                processed++;
                try {
                    // 主动拉流设备（RTSP / ONVIF）不注册也不发心跳，两个时间字段恒为空，
                    // 落到超时判定里就是「一律视为超时」——导入时置的在线状态会在下一轮被抹掉且永不恢复。
                    // 它们的在线状态另有来源，不归心跳管：ActiveStreamLivenessProbe 周期探测
                    // （ONVIF 用 GetSystemDateAndTime、RTSP 用 OPTIONS，都免认证，连续失败到
                    // 阈值才置离线）；代理流真正到达流媒体节点时由 RtspProxyLivenessListener
                    // 置在线；拉流代理注册失败时由 RtspPlayService 当场置离线。
                    // 注意这里的跳过是承重的：这两类设备的 last_keepalive_time 与 register_time
                    // 恒为空，而 isKeepaliveTimeout 在两者都空时返回「已超时」。去掉跳过等于
                    // 下一轮把它们全刷成离线，且再也没有心跳能把它们改回来。
                    if (AccessProtocolEnum.isActiveStream(dbDevice.getAccessProtocol())) {
                        continue;
                    }
                    VideoDeviceCacheVO cache = videoCacheDataHelper.getDeviceInfo(
                            dbDevice.getDeviceIdentification());
                    VideoDeviceCacheVO probe = cache != null ? cache : toCacheVO(dbDevice);
                    // 是否超时只看 DB：lastKeepaliveTime 由心跳显式写库，缓存只是投影，
                    // 拿到的可能是另一份陈旧条目；用它判定会把心跳正常的设备误判离线。
                    if (!isKeepaliveTimeout(toCacheVO(dbDevice), now)) {
                        continue;
                    }
                    timedOut++;
                    if (handleTimeout(probe)) {
                        succeeded++;
                    } else {
                        failed++;
                    }
                } catch (RuntimeException deviceFailure) {
                    failed++;
                    log.warn("[心跳监控] 设备处理异常: tenantId={}, device={}, errorType={}",
                            tenantId,
                            dbDevice == null ? null : dbDevice.getDeviceIdentification(),
                            deviceFailure.getClass().getSimpleName());
                }
            }
            log.info("[心跳监控] 租户={}, processed={}, timedOut={}, succeeded={}, failed={}",
                    tenantId, processed, timedOut, succeeded, failed);
            return new DeviceKeepaliveResult(processed, timedOut, succeeded, failed);
        } finally {
            ContextUtil.remove();
            if (!originalContext.isEmpty()) {
                ContextUtil.setLocalMap(new HashMap<>(originalContext));
            }
            if (originalMdc == null) {
                MDC.clear();
            } else {
                MDC.setContextMap(new HashMap<>(originalMdc));
            }
        }
    }

    private VideoDeviceCacheVO toCacheVO(VideoDeviceResultVO dbDevice) {
        return BeanPlusUtil.toBeanIgnoreError(dbDevice, VideoDeviceCacheVO.class);
    }

    private boolean isKeepaliveTimeout(VideoDeviceCacheVO device, long now) {
        String lastKeepalive = device.getLastKeepaliveTime();
        if (StrUtil.isBlank(lastKeepalive)) {
            lastKeepalive = device.getRegisterTime();
        }
        if (StrUtil.isBlank(lastKeepalive)) {
            log.warn("[心跳监控] 设备: {} 无 lastKeepaliveTime/registerTime，视为超时",
                    device.getDeviceIdentification());
            return true;
        }

        try {
            Date lastTime = DateUtil.parse(lastKeepalive);
            int interval = device.getKeepaliveInterval() != null
                    ? device.getKeepaliveInterval() : DEFAULT_KEEPALIVE_INTERVAL;
            int maxTimeout = device.getKeepaliveTimeoutCount() != null
                    ? device.getKeepaliveTimeoutCount() : DEFAULT_KEEPALIVE_TIMEOUT_COUNT;
            long timeoutMillis = (long) interval * maxTimeout * 1000;

            return (now - lastTime.getTime()) > timeoutMillis;
        } catch (Exception parseFailure) {
            // 解析不出时间是数据/格式问题，不是"设备不在了"的证据。判成超时会让格式一变
            // 就把全量设备刷成离线，比漏判一台的代价大得多，所以这里保持在线并告警。
            log.warn("[心跳监控] 解析心跳时间失败，保持在线等待下一轮: 设备={}, 时间={}",
                    device.getDeviceIdentification(), lastKeepalive);
            return false;
        }
    }

    /**
     * 置离线。超时判定在本方法之前已经完成,这里只负责把「离线」当成一次状态事件写出去。
     *
     * <p>写入与心跳的先后由 HLC 仲裁:谁的事件时钟更大谁生效。所以本方法不需要再带
     * 心跳时间、原状态之类的条件——那些条件是在用「写库顺序」模拟因果,而因果已经由 HLC 表达。
     */
    private boolean handleTimeout(VideoDeviceCacheVO device) {
        String deviceId = device.getDeviceIdentification();

        try {
            if (!videoDeviceService.updateDeviceLiveness(
                    deviceId, null, false, VideoStatusEventClock.next())) {
                // 期间来了更新的状态事件。缓存与离线事件必须一起跳过,
                // 否则会出现"库里在线、缓存和前端显示离线"。
                log.info("[心跳超时] 设备: {} 期间已收到更新的状态事件，维持原状", deviceId);
                return false;
            }
            log.warn("[心跳超时] 设备: {} 心跳超时，已标记离线", deviceId);

            device.setOnlineStatus(false);
            videoCacheDataHelper.setDeviceInfo(device);

            // 3. 发布离线事件（触发 WebSocket 推送前端）
            VideoDeviceResultVO resultVO = new VideoDeviceResultVO();
            resultVO.setDeviceIdentification(deviceId);
            resultVO.setOnlineStatus(false);
            eventPublisher.publishEvent(new DeviceInfoOfflineEvent(resultVO));
            return true;
        } catch (Exception e) {
            log.error("[心跳超时] 设备离线处理失败: device={}, errorType={}",
                    deviceId, e.getClass().getSimpleName());
            return false;
        }
    }

    private static void requirePositive(Long value, String name) {
        if (value == null || value <= 0L) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
