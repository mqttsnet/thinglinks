package com.mqttsnet.thinglinks.video.onvif;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.entity.device.VideoDeviceAlarm;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AlarmMethodEnum;
import com.mqttsnet.thinglinks.video.onvif.OnvifEndpointResolver.OnvifEndpoint;
import com.mqttsnet.thinglinks.video.onvif.OnvifSoapClient.OnvifEvent;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceAlarmService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.service.onvif.OnvifAlarmSubscriptionService;

/**
 * Description:
 * ONVIF 告警订阅与拉取。
 * <p>ONVIF 用拉取点模型：先 {@code CreatePullPointSubscription} 拿到一个临时端点，
 * 之后周期性地 {@code PullMessages}。设备只在有事件时才返回内容，没有事件就等到超时返回空。
 * <p>事件是主题 + 键值对的形式（如 {@code tns1:RuleEngine/CellMotionDetector/Motion} 带 {@code State=true}），
 * 与国标那套「报警级别/方式/类型」的编码体系对不上，所以只做保守映射：
 * 方式统一为设备报警，级别与类型不猜，原始主题和取值完整写进描述，便于人工判读。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OnvifAlarmService implements OnvifAlarmSubscriptionService {

    /**
     * 订阅初始有效期（秒）。设备会在到期后自动清理，轮询时重新订阅即可。
     */
    private static final int SUBSCRIPTION_TERMINATION_SECONDS = 300;

    /**
     * 单次拉取时设备侧等待新事件的时长（秒）。取小值避免占住轮询线程。
     */
    private static final int PULL_TIMEOUT_SECONDS = 1;

    /**
     * 单次拉取最多接收的事件条数。
     */
    private static final int PULL_MESSAGE_LIMIT = 32;

    /**
     * 事件里表示「告警结束」的取值，这类不记为告警。
     */
    private static final String STATE_FALSE = "false";

    private final OnvifEndpointResolver endpointResolver;

    private final OnvifSoapClient onvifSoapClient;

    private final OnvifEventSubscriptionManager subscriptionManager;

    private final VideoDeviceAlarmService videoDeviceAlarmService;

    private final VideoDeviceService videoDeviceService;

    /**
     * 订阅设备告警。重复订阅会替换掉旧的拉取点。
     *
     * @param deviceIdentification 设备标识
     */
    public void subscribe(String deviceIdentification) {
        OnvifEndpoint endpoint = endpointResolver.resolve(deviceIdentification);
        String subscriptionUrl = onvifSoapClient.createPullPointSubscription(
                endpoint.requireEventServiceUrl(deviceIdentification),
                endpoint.username(), endpoint.password(), SUBSCRIPTION_TERMINATION_SECONDS);
        subscriptionManager.put(deviceIdentification, subscriptionUrl, ContextUtil.getTenantId());
    }

    /**
     * 退订。没有订阅时静默返回。
     *
     * @param deviceIdentification 设备标识
     */
    public void unsubscribe(String deviceIdentification) {
        subscriptionManager.remove(deviceIdentification).ifPresent(subscription -> {
            try {
                OnvifEndpoint endpoint = endpointResolver.resolve(deviceIdentification);
                onvifSoapClient.unsubscribe(subscription.subscriptionUrl(),
                        endpoint.username(), endpoint.password());
            } catch (RuntimeException e) {
                // 退订失败不影响本地清理：订阅在设备侧也会到期自动消失
                log.warn("[ONVIF] 退订失败，本地登记已清除: deviceIdentification={}, error={}",
                        deviceIdentification, e.getMessage());
            }
        });
    }

    /**
     * 拉取一次事件并落库。
     *
     * @param deviceIdentification 设备标识
     * @return 本次落库的告警条数
     */
    public int pullOnce(String deviceIdentification) {
        OnvifEventSubscriptionManager.Subscription subscription =
                subscriptionManager.get(deviceIdentification).orElse(null);
        if (subscription == null) {
            return 0;
        }
        OnvifEndpoint endpoint = endpointResolver.resolve(deviceIdentification);
        List<OnvifEvent> events = onvifSoapClient.pullMessages(subscription.subscriptionUrl(),
                endpoint.username(), endpoint.password(), PULL_TIMEOUT_SECONDS, PULL_MESSAGE_LIMIT);
        int saved = 0;
        for (OnvifEvent event : events) {
            if (!isAlarmRaising(event)) {
                continue;
            }
            videoDeviceAlarmService.saveAlarm(toAlarm(deviceIdentification, event));
            saved++;
        }
        if (saved > 0) {
            log.info("[ONVIF] 告警已入库: deviceIdentification={}, 事件数={}, 落库数={}",
                    deviceIdentification, events.size(), saved);
        }
        return saved;
    }

    /**
     * 判断这条事件是不是「告警发生」。
     * <p>ONVIF 的状态型事件会同时上报开始和结束（{@code State=true/false}），
     * 把结束也记成告警会让告警列表翻倍。
     *
     * @param event 事件
     * @return 是否记为告警
     */
    private boolean isAlarmRaising(OnvifEvent event) {
        Map<String, String> items = event.items();
        if (items == null || items.isEmpty()) {
            // 没有状态位的事件（如设备主动上报的一次性事件）一律记录
            return true;
        }
        String state = items.get("State");
        return state == null || !STATE_FALSE.equalsIgnoreCase(state.trim());
    }

    /**
     * 把 ONVIF 事件映射成平台告警。
     *
     * @param deviceIdentification 设备标识
     * @param event                事件
     * @return 告警实体
     */
    private VideoDeviceAlarm toAlarm(String deviceIdentification, OnvifEvent event) {
        return VideoDeviceAlarm.builder()
                .deviceIdentification(deviceIdentification)
                // ONVIF 事件都由设备主动上报，方式取「设备报警」；级别与类型国标编码对不上，留空不猜
                .alarmMethod(AlarmMethodEnum.DEVICE.getValue())
                .alarmTime(parseUtcTime(event.utcTime()))
                .alarmDescription(describe(event))
                .handleStatus(0)
                .build();
    }

    /**
     * 事件描述：主题 + 全部键值对，原样保留供人工判读。
     *
     * @param event 事件
     * @return 描述文本
     */
    private String describe(OnvifEvent event) {
        StringBuilder sb = new StringBuilder();
        sb.append(StrUtil.blankToDefault(event.topic(), "(无主题)"));
        Map<String, String> items = event.items();
        if (items != null && !items.isEmpty()) {
            sb.append(' ');
            items.forEach((k, v) -> sb.append(k).append('=').append(v).append(' '));
        }
        return sb.toString().trim();
    }

    /**
     * 解析设备给出的 UTC 时间，取不到就用当前时间。
     *
     * @param utcTime ISO8601 时间串
     * @return 本地时间
     */
    private LocalDateTime parseUtcTime(String utcTime) {
        if (StrUtil.isBlank(utcTime)) {
            return LocalDateTime.now();
        }
        try {
            return LocalDateTime.ofInstant(Instant.parse(utcTime.trim()), ZoneId.systemDefault());
        } catch (DateTimeParseException e) {
            log.warn("[ONVIF] 事件时间无法解析，改用当前时间: utcTime={}", utcTime);
            return LocalDateTime.now();
        }
    }

    /**
     * 重建本租户下 ONVIF 设备的告警订阅。
     * <p>订阅端点是设备临时分配的、只存在于本进程内存里，所以进程重启后一定丢失。
     * 国标设备靠重新上线触发订阅，而 ONVIF 是拉流型设备不会「上线」，只能由这里定期重建。
     * <p>已有订阅的设备跳过，避免每轮都在设备上堆出新的拉取点。
     *
     * @return 本轮新建的订阅数
     */
    @Override
    public int reconcileSubscriptions() {
        List<VideoDeviceResultVO> devices = videoDeviceService.listByAccessProtocol(
                AccessProtocolEnum.ONVIF.getValue());
        int created = 0;
        for (VideoDeviceResultVO device : devices) {
            String deviceIdentification = device.getDeviceIdentification();
            if (subscriptionManager.get(deviceIdentification).isPresent()) {
                continue;
            }
            try {
                subscribe(deviceIdentification);
                created++;
            } catch (RuntimeException e) {
                // 单台失败不影响其余：设备离线、不支持 Events、网络不通都会让单台失败
                log.warn("[ONVIF] 告警订阅重建失败，跳过该设备: deviceIdentification={}, error={}",
                        deviceIdentification, e.getMessage());
            }
        }
        if (created > 0) {
            log.info("[ONVIF] 告警订阅重建完成: 设备数={}, 新建订阅={}", devices.size(), created);
        }
        return created;
    }
}
