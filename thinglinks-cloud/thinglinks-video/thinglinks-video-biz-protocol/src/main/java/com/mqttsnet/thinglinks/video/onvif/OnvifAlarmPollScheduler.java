package com.mqttsnet.thinglinks.video.onvif;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.onvif.OnvifEventSubscriptionManager.Subscription;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * Description:
 * ONVIF 告警轮询。
 * <p>ONVIF 是拉取点模型，设备不会主动推事件，必须由平台周期性 {@code PullMessages}。
 * 订阅是节点内的运行期状态（订阅地址由设备临时分配、只在本进程留存），
 * 所以这里用进程内定时任务，而不是像媒体节点心跳那样走 XXL-Job。
 * <p>某台设备拉取失败不影响其他设备：设备重启、网络抖动、订阅到期都会让单台失败，
 * 整轮中断会让其余设备的告警一起丢。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OnvifAlarmPollScheduler {

    private final OnvifEventSubscriptionManager subscriptionManager;

    private final OnvifAlarmService onvifAlarmService;

    /**
     * 轮询全部已订阅设备。
     */
    @Scheduled(fixedRate = 5000, initialDelay = 30000)
    public void poll() {
        Map<String, Subscription> snapshot = subscriptionManager.snapshot();
        if (snapshot.isEmpty()) {
            return;
        }
        snapshot.forEach(this::pollOneDevice);
    }

    /**
     * 拉取单台设备，失败只记日志不外抛。
     *
     * @param deviceIdentification 设备标识
     * @param subscription         订阅信息
     */
    private void pollOneDevice(String deviceIdentification, Subscription subscription) {
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        try {
            ContextUtil.remove();
            MDC.clear();
            if (subscription.tenantId() != null) {
                ContextUtil.setTenantId(subscription.tenantId());
            }
            onvifAlarmService.pullOnce(deviceIdentification);
        } catch (RuntimeException e) {
            log.warn("[ONVIF] 告警拉取失败，跳过该设备: deviceIdentification={}, error={}",
                    deviceIdentification, e.getMessage());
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
}
