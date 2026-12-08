package com.mqttsnet.thinglinks.video.gb28181.event.listener;

import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.cache.VideoDeviceCacheVO;
import com.mqttsnet.thinglinks.video.dto.device.event.DeviceInfoOfflineEvent;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.service.device.DeviceSubscriptionLifecycleService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Objects;

/**
 * Description:
 * 设备离线事件监听者
 *
 * @author Sun ShiHuan
 * @version 1.0.0
 * @since 2025/5/22
 */
@Slf4j
@Component
public class DeviceInfoOfflineEventListener {

    @Autowired
    private VideoCacheDataHelper videoCacheDataHelper;


    @Autowired
    private VideoDeviceService videoDeviceService;

    @Autowired
    private DeviceSubscriptionLifecycleService deviceSubscriptionLifecycleService;


    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void handleOfflineEvent(DeviceInfoOfflineEvent event) {
        if (Objects.isNull(event.getSource())) {
            return;
        }
        VideoDeviceResultVO deviceResultVO = event.getSource();
        String deviceIdentification = deviceResultVO.getDeviceIdentification();
        log.info("[设备离线事件监听] 设备ID：{}", deviceIdentification);

        // Dialog 退订与缓存刷新相互隔离；某一事件退订失败不能阻断其余事件或既有缓存副作用。
        unsubscribeAllQuietly(deviceIdentification);

        try {
            // 获取最新的 DB 数据并刷新 Redis。AFTER_COMMIT 的缓存副作用必须 best-effort。
            VideoDeviceResultVO latestDevice = videoDeviceService.getByDeviceIdentification(deviceIdentification);
            if (latestDevice == null) {
                evictCacheQuietly(deviceIdentification);
                return;
            }
            videoCacheDataHelper.setDeviceInfo(BeanPlusUtil.toBeanIgnoreError(latestDevice, VideoDeviceCacheVO.class));
        } catch (Exception e) {
            log.warn("[设备离线事件监听] 缓存刷新失败，回退为清缓存: deviceIdentification={}",
                    deviceIdentification, e);
            evictCacheQuietly(deviceIdentification);
        }
    }

    private void unsubscribeAllQuietly(String deviceIdentification) {
        // 保留无参 + ReflectionTestUtils 的历史 focused tests 兼容性；生产环境由 Spring 必须注入。
        if (deviceSubscriptionLifecycleService == null) {
            return;
        }
        for (DeviceSubscribeEventType eventType : DeviceSubscribeEventType.values()) {
            try {
                deviceSubscriptionLifecycleService.unsubscribeIfPresent(deviceIdentification, eventType);
            } catch (Exception e) {
                log.warn("[设备离线事件监听] 退订失败，继续处理其他事件: deviceIdentification={}, eventType={}, error={}",
                        deviceIdentification, eventType.getLogicalValue(), e.getMessage());
            }
        }
    }

    private void evictCacheQuietly(String deviceIdentification) {
        try {
            videoCacheDataHelper.removeDeviceInfo(deviceIdentification);
        } catch (Exception e) {
            log.warn("[设备离线事件监听] 清理缓存失败，忽略异常: deviceIdentification={}",
                    deviceIdentification, e);
        }
    }
}
