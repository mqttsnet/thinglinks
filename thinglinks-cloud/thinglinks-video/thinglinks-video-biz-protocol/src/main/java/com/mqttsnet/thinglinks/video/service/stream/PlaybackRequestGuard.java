package com.mqttsnet.thinglinks.video.service.stream;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Set;

/**
 * 回放、下载和设备录像查询共享的只读请求准入。
 *
 * <p>准入只读取设备/通道，不分配媒体资源、不写缓存、不发送 SIP。调用方必须在任何
 * SSRC、RTP、会话或信令副作用之前调用。</p>
 */
@Component
@RequiredArgsConstructor
public class PlaybackRequestGuard {

    /**
     * GB28181 MANSRTSP Scale 当前对外承诺的精确倍速集合。
     *
     * <p>保留 {@code double} 线类型，避免把 0.25/0.5 静默取整后发给设备。</p>
     */
    private static final Set<Double> SUPPORTED_PLAYBACK_SPEEDS =
            Set.of(0.25D, 0.5D, 1D, 2D, 4D);

    private final VideoDeviceService videoDeviceService;
    private final VideoChannelService videoChannelService;

    /**
     * 校验时间区间后，返回属于当前请求且在线的国标设备快照。
     */
    public VideoDeviceResultVO requireGbStart(String deviceIdentification,
                                              String channelIdentification,
                                              LocalDateTime startTime,
                                              LocalDateTime endTime,
                                              String action) {
        requireTimeRange(deviceIdentification, channelIdentification, startTime, endTime);
        return requireOnlineOwnedGbChannel(deviceIdentification, channelIdentification, action);
    }

    /**
     * 返回精确匹配的在线设备，并验证通道存在、精确归属和在线状态。
     *
     * <p>公共多协议入口使用该方法；协议实现仍应在自身服务边界重复保护直接调用。</p>
     */
    public VideoDeviceResultVO requireOnlineOwnedChannel(String deviceIdentification,
                                                          String channelIdentification,
                                                          String action) {
        return requireOnlineOwnedChannel(
                deviceIdentification, channelIdentification, action, false);
    }

    /**
     * 返回精确匹配的在线 GB 设备，并额外验证设备/通道协议兼容。
     */
    public VideoDeviceResultVO requireOnlineOwnedGbChannel(String deviceIdentification,
                                                            String channelIdentification,
                                                            String action) {
        return requireOnlineOwnedChannel(
                deviceIdentification, channelIdentification, action, true);
    }

    private VideoDeviceResultVO requireOnlineOwnedChannel(String deviceIdentification,
                                                           String channelIdentification,
                                                           String action,
                                                           boolean requireGbProtocol) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        String actionName = StrUtil.isBlank(action) ? "执行操作" : action;

        VideoDeviceResultVO device = videoDeviceService
                .getByDeviceIdentification(deviceIdentification);
        if (device == null
                || !Objects.equals(deviceIdentification, device.getDeviceIdentification())) {
            throw BizException.wrap("设备不存在: " + deviceIdentification);
        }
        if (!Boolean.TRUE.equals(device.getOnlineStatus())) {
            throw BizException.wrap("设备离线，无法" + actionName + ": " + deviceIdentification);
        }

        VideoChannelResultVO channel = videoChannelService
                .getByChannelIdentification(channelIdentification);
        if (channel == null
                || !Objects.equals(channelIdentification, channel.getChannelIdentification())) {
            throw BizException.wrap("通道不存在: " + channelIdentification
                    + "（请先完成设备 Catalog 同步，或确认通道编号正确）");
        }
        if (!Objects.equals(deviceIdentification, channel.getDeviceIdentification())) {
            throw BizException.wrap("通道 " + channelIdentification
                    + " 不属于设备 " + deviceIdentification);
        }
        if (!Boolean.TRUE.equals(channel.getOnlineStatus())) {
            throw BizException.wrap("通道离线，无法" + actionName + ": " + channelIdentification);
        }

        if (requireGbProtocol) {
            requireGbProtocol(device.getAccessProtocol(), "设备", deviceIdentification);
            requireGbProtocol(channel.getAccessProtocol(), "通道", channelIdentification);
        }
        return device;
    }

    /**
     * 校验请求标识和严格递增的时间区间。空值仍由原有参数错误语义负责。
     */
    public static void requireTimeRange(String deviceIdentification,
                                        String channelIdentification,
                                        LocalDateTime startTime,
                                        LocalDateTime endTime) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        ArgumentAssert.notNull(startTime, "开始时间不能为空");
        ArgumentAssert.notNull(endTime, "结束时间不能为空");
        if (!startTime.isBefore(endTime)) {
            throw BizException.wrap("结束时间必须晚于开始时间");
        }
    }

    /**
     * 校验 GB28181 回放倍速，拒绝未承诺值和非有限数。
     */
    public static void requireSupportedPlaybackSpeed(double speed) {
        if (!Double.isFinite(speed) || !SUPPORTED_PLAYBACK_SPEEDS.contains(speed)) {
            throw BizException.wrap("不支持的回放倍速: " + speed
                    + "，仅支持 0.25、0.5、1、2、4");
        }
    }

    /**
     * 校验相对回放开始时间的秒数偏移。
     */
    public static void requireSeekOffset(long seekSeconds) {
        if (seekSeconds < 0L) {
            throw BizException.wrap("回放偏移秒数不能小于 0");
        }
    }

    private static void requireGbProtocol(String accessProtocol,
                                          String resourceType,
                                          String identification) {
        // 历史设备/通道未落接入协议时按现有工厂契约兼容为 GB28181。
        if (StrUtil.isNotBlank(accessProtocol)
                && !AccessProtocolEnum.GB28181.getValue().equalsIgnoreCase(accessProtocol.trim())) {
            throw BizException.wrap(resourceType + " " + identification
                    + " 的接入协议不支持国标录像操作: " + accessProtocol);
        }
    }
}
