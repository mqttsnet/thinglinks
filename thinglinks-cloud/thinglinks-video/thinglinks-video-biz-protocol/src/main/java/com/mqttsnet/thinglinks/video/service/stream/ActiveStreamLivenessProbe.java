package com.mqttsnet.thinglinks.video.service.stream;

import cn.hutool.core.date.DatePattern;
import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.thinglinks.common.cache.video.stream.LivenessFailureCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.constants.VideoChannelConstant;
import com.mqttsnet.thinglinks.video.dto.device.config.OnvifDeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.event.DeviceLivenessChangedEventSource;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.enumeration.device.LivenessProbeResult;
import com.mqttsnet.thinglinks.video.manager.stream.LivenessProbeNodeIdentity;
import com.mqttsnet.thinglinks.video.manager.stream.LivenessProbeNodeManager;
import com.mqttsnet.thinglinks.video.onvif.OnvifSoapClient;
import com.mqttsnet.thinglinks.video.service.device.ActiveStreamLivenessProbeService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.utils.clock.VideoStatusEventClock;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Description:
 * 主动拉流设备的存活探测。
 *
 * <p>探测范围<b>从 {@code isActiveStream} 自动推导</b>，不写死协议清单：
 * 被心跳扫描豁免的就是需要自带存活来源的，两处判据必须同源，否则加协议时必然漏一处。
 *
 * <p>每种协议的"怎么探一次"各不相同，其余全都一样，所以循环只有一份：
 * <ul>
 *   <li>ONVIF —— {@code GetSystemDateAndTime}（规范规定免认证）</li>
 *   <li>RTSP —— {@code DESCRIBE}（确认这路流还在，不建会话）</li>
 *   <li>其他 —— 一律 {@code SKIPPED}。新协议进了豁免名单却还没有探测手段时，
 *       它会被跳过而不是判离线，否则尚无探测手段的协议设备会被批量误判为离线</li>
 * </ul>
 *
 * <p><b>连续失败到阈值才判离线</b>：单次失败可能只是一个丢包，立刻翻转会让状态频繁跳动。
 * <p><b>只在状态翻转时写库</b>：稳态下不产生任何数据库写入，只有网络往返。每轮都写的话，
 * {@code updateDeviceLiveness} 会连带刷缓存、联动通道，还会把 {@code updated_time} 搅乱。
 *
 * <p><b>连续失败计数放 Redis，按租户+设备分槽</b>。计数若放在跨租户共享的进程内结构里，
 * 逐租户探测时后探的租户会抹掉先探租户的计数，阈值永远到不了，而且重启即清零。
 * 每个租户每台设备各占一个 field，互不干扰，跨重启保留。
 *
 * <p>计数的生命周期完全交给 TTL：探通即删，长期没人再碰就自动过期，
 * 不需要、也不应引入全局清理动作（如 {@code clear()} / {@code retainAll()}）：那会跨租户抹掉计数。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-12
 */
@Slf4j
@Service
public class ActiveStreamLivenessProbe implements ActiveStreamLivenessProbeService {

    /** 广播事件里的来源标记，便于下游区分是谁翻的状态。 */
    private static final String LIVENESS_EVENT_SOURCE = "LIVENESS_PROBE";

    /** 与心跳扫描的豁免判据同源，避免两处清单各走各的。 */
    private static final List<AccessProtocolEnum> ACTIVE_STREAM_PROTOCOLS =
            Arrays.stream(AccessProtocolEnum.values())
                    .filter(protocol -> AccessProtocolEnum.isActiveStream(protocol.getValue()))
                    .toList();

    private final VideoDeviceService videoDeviceService;

    private final OnvifSoapClient onvifSoapClient;

    private final RtspProbeClient rtspProbeClient;

    private final RtspSourceUrlBuilder rtspSourceUrlBuilder;

    private final CachePlusOps cachePlusOps;

    private final LivenessProbeNodeManager livenessProbeNodeManager;

    private final LivenessProbeNodeIdentity livenessProbeNodeIdentity;

    /** 连续探测失败多少轮才判离线。 */
    private final int failureThreshold;

    /**
     * 计数的存活时长。
     *
     * <p>取「探测间隔 ×（阈值 + 1）」：必须大于攒满阈值所需的时间，否则计数会在够数之前先过期，
     * 那就退化成本次修复之前的状态——永远差一轮。多留一轮的余量是给探测耗时本身的。
     */
    private final Duration failureTtl;

    public ActiveStreamLivenessProbe(VideoDeviceService videoDeviceService,
                                     OnvifSoapClient onvifSoapClient,
                                     RtspProbeClient rtspProbeClient,
                                     RtspSourceUrlBuilder rtspSourceUrlBuilder,
                                     CachePlusOps cachePlusOps,
                                     LivenessProbeNodeManager livenessProbeNodeManager,
                                     LivenessProbeNodeIdentity livenessProbeNodeIdentity,
                                     @Value("${video.liveness-probe.failure-threshold:3}") int failureThreshold,
                                     @Value("${video.liveness-probe.interval-ms:300000}") long intervalMs) {
        this.videoDeviceService = videoDeviceService;
        this.onvifSoapClient = onvifSoapClient;
        this.rtspProbeClient = rtspProbeClient;
        this.rtspSourceUrlBuilder = rtspSourceUrlBuilder;
        this.cachePlusOps = cachePlusOps;
        this.livenessProbeNodeManager = livenessProbeNodeManager;
        this.livenessProbeNodeIdentity = livenessProbeNodeIdentity;
        // 阈值配成 0 或负数等于「一次失败就判离线」，那正是本类要避免的抖动，回落到 1
        this.failureThreshold = Math.max(1, failureThreshold);
        // 间隔配成非正数时按默认 5 分钟算 TTL，避免算出 0 —— Duration.ZERO 会被当成「立刻删除」
        long effectiveInterval = intervalMs > 0 ? intervalMs : 300_000L;
        this.failureTtl = Duration.ofMillis(effectiveInterval * (this.failureThreshold + 1L));
    }

    @Override
    public LivenessProbeSummary probeCurrentTenant() {
        List<VideoDeviceResultVO> devices = new ArrayList<>();
        for (AccessProtocolEnum protocol : ACTIVE_STREAM_PROTOCOLS) {
            List<VideoDeviceResultVO> found = videoDeviceService.listByAccessProtocol(protocol.getValue());
            if (found != null) {
                devices.addAll(found);
            }
        }
        if (devices.isEmpty()) {
            // 本租户没有主动拉流设备，直接收工。
            // 这里绝不能顺手清计数：计数是所有租户共用一个存储，清掉的是别人的账。
            return LivenessProbeSummary.empty();
        }

        int probed = 0;
        int alive = 0;
        int unreachable = 0;
        int markedOnline = 0;
        int markedOffline = 0;

        // 分片在本轮开始时算一次：中途副本增减不影响本轮判断，
        // 每轮重算即可跟上集群变化，不需要监听节点事件。
        Shard shard = currentShard();

        for (VideoDeviceResultVO device : devices) {
            String deviceIdentification = device == null ? null : device.getDeviceIdentification();
            if (StrUtil.isBlank(deviceIdentification)) {
                continue;
            }
            if (!shard.owns(deviceIdentification)) {
                continue;
            }
            try {
                LivenessProbeResult result = probeDevice(device);
                if (result == null) {
                    // 探测手段返回 null 属于实现走样。当成「探不了」，绝不顺势判离线
                    result = LivenessProbeResult.SKIPPED;
                }
                switch (result) {
                    case ALIVE -> {
                        probed++;
                        alive++;
                        if (recordAlive(device, deviceIdentification)) {
                            markedOnline++;
                        }
                    }
                    case UNREACHABLE -> {
                        probed++;
                        unreachable++;
                        if (recordUnreachable(device, deviceIdentification)) {
                            markedOffline++;
                        }
                    }
                    // 探不了：不计数、不累计失败、不动状态
                    case SKIPPED -> { }
                }
            } catch (RuntimeException deviceFailure) {
                // 单台异常不影响其余，也不累计失败：这是平台侧的问题，不是设备不在了
                log.warn("[存活探测] 设备处理异常: deviceIdentification={}, errorType={}",
                        deviceIdentification, deviceFailure.getClass().getSimpleName());
            }
        }

        LivenessProbeSummary summary = new LivenessProbeSummary(
                probed, alive, unreachable, markedOnline, markedOffline);
        if (summary.hasTransition()) {
            log.info("[存活探测] 探测={}, 有回应={}, 不可达={}, 置在线={}, 置离线={}",
                    probed, alive, unreachable, markedOnline, markedOffline);
        }
        return summary;
    }

    /**
     * 按协议派发到具体的探测手段。
     *
     * <p>认不出的协议一律 {@code SKIPPED}——它可能是刚被加进豁免名单、还没配探测手段的新协议。
     * 这里判成离线的话，这类协议的设备会被批量误判为离线。
     */
    private LivenessProbeResult probeDevice(VideoDeviceResultVO device) {
        AccessProtocolEnum protocol = AccessProtocolEnum.fromValue(device.getAccessProtocol())
                .orElse(null);
        if (protocol == null) {
            return LivenessProbeResult.SKIPPED;
        }
        return switch (protocol) {
            case ONVIF -> onvifSoapClient.probe(onvifDeviceServiceUrl(device));
            case RTSP -> rtspProbeClient.probe(rtspSourceUrlBuilder.build(device));
            default -> LivenessProbeResult.SKIPPED;
        };
    }

    /**
     * 设备有回应：清零失败计数，仅在它当前不是在线时才写库。
     *
     * @return 是否真的把状态翻成了在线
     */
    private boolean recordAlive(VideoDeviceResultVO device, String deviceIdentification) {
        cachePlusOps.hDel(failureFieldKey(deviceIdentification));
        if (Boolean.TRUE.equals(device.getOnlineStatus())) {
            return false;
        }
        long eventHlc = VideoStatusEventClock.next();
        boolean flipped = videoDeviceService.updateDeviceLiveness(deviceIdentification,
                LocalDateTime.now().format(DatePattern.NORM_DATETIME_FORMATTER),
                Boolean.TRUE, eventHlc);
        if (flipped) {
            log.info("[存活探测] 探测到设备恢复，置为在线: deviceIdentification={}, 协议={}",
                    deviceIdentification, device.getAccessProtocol());
            publishLivenessChanged(device, deviceIdentification, Boolean.TRUE, eventHlc);
        }
        return flipped;
    }

    /**
     * 设备不可达：累计失败，够阈值且当前不是离线时才写库。
     *
     * <p>累加与续期分两步：{@code hIncrBy} 不会自动给 Hash 续期，只累加不续期的话，
     * 整把 Hash 会在第一次写入后固定时间过期，把还在累计中的设备一起带走。
     *
     * @return 是否真的把状态翻成了离线
     */
    private boolean recordUnreachable(VideoDeviceResultVO device, String deviceIdentification) {
        long failures = incrementFailure(deviceIdentification);
        if (failures < failureThreshold) {
            // 用 info 而不是 debug：这是「为什么还没判离线」唯一的解释，
            // 压到 debug 的话，生产上「探测在跑但没翻转」与「探测根本没跑」在日志上无从区分。
            log.info("[存活探测] 设备暂不可达，未到阈值: deviceIdentification={}, 连续失败={}/{}",
                    deviceIdentification, failures, failureThreshold);
            return false;
        }
        if (Boolean.FALSE.equals(device.getOnlineStatus())) {
            return false;
        }
        long eventHlc = VideoStatusEventClock.next();
        boolean flipped = videoDeviceService.updateDeviceLiveness(deviceIdentification,
                null, Boolean.FALSE, eventHlc);
        if (flipped) {
            log.info("[存活探测] 连续 {} 轮探测不可达，置为离线: deviceIdentification={}, 协议={}",
                    failures, deviceIdentification, device.getAccessProtocol());
            publishLivenessChanged(device, deviceIdentification, Boolean.FALSE, eventHlc);
        }
        return flipped;
    }

    /**
     * 把状态翻转广播到 Redis，让其它副本的下游（WS 推送、告警）也能感知。
     *
     * <p>只在真正翻转后调用：稳态不发，订阅方不用自己去重。
     *
     * <p>发布失败只记日志、不影响返回值——状态已经落库，库才是权威；
     * 这里抛出去会让一次成功的探测被当成失败重试，反而把已经正确的状态搅乱。
     *
     * @param device               设备
     * @param deviceIdentification 设备编号
     * @param online               翻转后的状态
     * @param eventHlc             与落库同一个因果时钟，订阅方据此丢弃迟到的旧消息
     */
    private void publishLivenessChanged(VideoDeviceResultVO device, String deviceIdentification,
                                        Boolean online, long eventHlc) {
        try {
            DeviceLivenessChangedEventSource source = DeviceLivenessChangedEventSource.builder()
                    .tenantId(ContextUtil.getTenantId())
                    .deviceIdentification(deviceIdentification)
                    .accessProtocol(device.getAccessProtocol())
                    .online(online)
                    .eventHlc(eventHlc)
                    .source(LIVENESS_EVENT_SOURCE)
                    .build();
            cachePlusOps.publish(VideoChannelConstant.DEVICE_LIVENESS_CHANGED, JSON.toJSONString(source));
        } catch (Exception publishFailure) {
            log.warn("[存活探测] 状态变更广播失败（库已更新）: deviceIdentification={}, online={}, errorType={}",
                    deviceIdentification, online, publishFailure.getClass().getSimpleName());
        }
    }

    /**
     * 累加一次失败并给整把 Hash 续期。
     *
     * @param deviceIdentification 设备标识
     * @return 累加后的连续失败次数
     */
    private long incrementFailure(String deviceIdentification) {
        Long failures = cachePlusOps.hIncrBy(failureFieldKey(deviceIdentification), 1L);
        cachePlusOps.expire(failureHashKey());
        return failures == null ? 1L : failures;
    }

    private CacheHashKey failureFieldKey(String deviceIdentification) {
        return LivenessFailureCacheKeyBuilder.builder(
                ContextUtil.getTenantId(), deviceIdentification, failureTtl);
    }

    private CacheHashKey failureHashKey() {
        return LivenessFailureCacheKeyBuilder.builder(ContextUtil.getTenantId(), failureTtl);
    }

    /**
     * 算出本副本在集群里的分片位置。
     *
     * <p>节点列表已按标识排序，所有副本对「谁是第几个」看到的是同一份顺序，
     * 这是同一台设备只被一个副本认领的前提。
     *
     * <p>取不到节点表、或表里找不到自己时退化为「只有我一个副本」：
     * <b>宁可重复探测，不可整片漏探</b>。重复只是多几次网络往返，
     * 漏探会让那批设备的在线状态永远不翻转。
     */
    private Shard currentShard() {
        String selfNodeId = livenessProbeNodeIdentity.nodeId();
        List<String> nodeIds = livenessProbeNodeManager.listAliveNodeIds();
        if (nodeIds.isEmpty()) {
            return Shard.single();
        }
        int index = nodeIds.indexOf(selfNodeId);
        if (index < 0) {
            // 本副本刚启动还没注册进去，或注册写失败。这一轮先全量探，下一轮自然归位。
            log.debug("[存活探测] 节点表中暂无本副本，本轮按单节点处理: nodeId={}, 集群节点数={}",
                    selfNodeId, nodeIds.size());
            return Shard.single();
        }
        return new Shard(index, nodeIds.size());
    }

    /**
     * 分片归属判定。
     *
     * @param index 本副本序号
     * @param total 集群副本总数
     */
    private record Shard(int index, int total) {

        /** 只有一个副本：所有设备都归自己 */
        static Shard single() {
            return new Shard(0, 1);
        }

        /**
         * 这台设备是否归本副本探测。
         *
         * <p>用 {@code floorMod} 而不是 {@code %}：hashCode 可能为负，
         * 取模结果为负时永远匹配不上任何分片序号，那批设备就被整体漏掉了。
         */
        boolean owns(String deviceIdentification) {
            if (total <= 1) {
                return true;
            }
            return Math.floorMod(deviceIdentification.hashCode(), total) == index;
        }
    }

    /**
     * 取 ONVIF 设备的 Device 服务地址。
     * <p>直接从设备档案里的协议配置读，不走 {@code OnvifEndpointResolver}：
     * 后者会按设备标识再查一次库，放在这个逐台循环里就是一次 N+1。
     */
    private String onvifDeviceServiceUrl(VideoDeviceResultVO device) {
        return Optional.ofNullable(device.getProtocolConfig())
                .map(VideoDeviceProtocolConfig::getOnvif)
                .map(OnvifDeviceConfig::getDeviceServiceUrl)
                .filter(StrUtil::isNotBlank)
                .orElse(null);
    }
}
