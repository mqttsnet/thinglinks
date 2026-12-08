package com.mqttsnet.thinglinks.video.gb28181.event.listener;

import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.cache.VideoDeviceCacheVO;
import com.mqttsnet.thinglinks.video.dto.device.event.DeviceInfoOnlineEvent;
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
 * 设备上线事件监听者
 * <p>
 * 1. 缓存设备信息到 Redis
 * 2. 异步发送 DeviceInfo + Catalog 查询，实现零配置自动接入
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2025/5/22
 */
@Slf4j
@Component
public class DeviceInfoOnlineEventListener {

    @Autowired
    private VideoCacheDataHelper videoCacheDataHelper;

    @Autowired
    private VideoDeviceService videoDeviceService;

    @Autowired
    private DeviceAutoQueryService deviceAutoQueryService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void handleOnlineEvent(DeviceInfoOnlineEvent event) {
        if (Objects.isNull(event.getSource())) {
            return;
        }
        VideoDeviceResultVO deviceResultVO = event.getSource();
        log.info("[设备上线事件监听] 设备ID：{}", deviceResultVO.getDeviceIdentification());

        String deviceIdentification = deviceResultVO.getDeviceIdentification();
        VideoDeviceResultVO latestDevice = deviceResultVO;
        // 1. 获取最新的 DB 数据并缓存到 Redis。AFTER_COMMIT 的缓存副作用必须 best-effort。
        try {
            VideoDeviceResultVO queriedDevice = videoDeviceService.getByDeviceIdentification(deviceIdentification);
            if (queriedDevice == null) {
                evictCacheQuietly(deviceIdentification);
            } else {
                latestDevice = queriedDevice;
                VideoDeviceCacheVO cacheVO = BeanPlusUtil.toBeanIgnoreError(queriedDevice, VideoDeviceCacheVO.class);
                cacheVO.setSipTransactionInfo(event.getSipTransactionInfo());
                videoCacheDataHelper.setDeviceInfo(cacheVO);
            }
        } catch (Exception e) {
            log.warn("[设备上线事件监听] 缓存刷新失败，回退为清缓存: deviceIdentification={}",
                    deviceIdentification, e);
            evictCacheQuietly(deviceIdentification);
        }

        // 2. 异步查询设备信息和通道目录
        // autoQueryDevice 内部用 ContextUtil.getLocalMap/setLocalMap 传递上下文
        try {
            deviceAutoQueryService.autoQueryDevice(latestDevice, TenantSipConfigHolder.get());
        } catch (Exception e) {
            log.warn("[设备上线事件监听] 自动查询启动失败，忽略异常: deviceIdentification={}",
                    deviceIdentification, e);
        }
    }

    private void evictCacheQuietly(String deviceIdentification) {
        try {
            videoCacheDataHelper.removeDeviceInfo(deviceIdentification);
        } catch (Exception e) {
            log.warn("[设备上线事件监听] 清理缓存失败，忽略异常: deviceIdentification={}",
                    deviceIdentification, e);
        }
    }
}
