package com.mqttsnet.thinglinks.video.service.device.impl;

import com.baomidou.dynamic.datasource.annotation.DS;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mqttsnet.basic.base.service.impl.SuperServiceImpl;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.entity.device.VideoDeviceMobilePosition;
import com.mqttsnet.thinglinks.video.manager.device.VideoDeviceMobilePositionManager;
import com.mqttsnet.thinglinks.video.service.device.DeviceSubscriptionLifecycleService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceMobilePositionService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceMobilePositionResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * Description:
 * 设备移动位置业务实现。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@DS(DsConstant.BASE_TENANT)
@Slf4j
@RequiredArgsConstructor
@Service
public class VideoDeviceMobilePositionServiceImpl extends SuperServiceImpl<VideoDeviceMobilePositionManager, Long, VideoDeviceMobilePosition> implements VideoDeviceMobilePositionService {

    private final DeviceSubscriptionLifecycleService deviceSubscriptionLifecycleService;

    @Override
    public VideoDeviceMobilePosition savePosition(VideoDeviceMobilePosition position) {
        superManager.save(position);
        log.debug("保存设备位置: deviceIdentification={}, lng={}, lat={}",
                position.getDeviceIdentification(), position.getLongitude(), position.getLatitude());
        return position;
    }

    @Override
    public VideoDeviceMobilePositionResultVO getLatestPosition(String deviceIdentification) {
        VideoDeviceMobilePosition position = superManager.getLatestPosition(deviceIdentification);
        if (position == null) {
            return null;
        }
        return BeanPlusUtil.toBeanIgnoreError(position, VideoDeviceMobilePositionResultVO.class);
    }

    @Override
    public void subscribe(String deviceIdentification, int interval) {
        if (interval <= 0) {
            throw BizException.wrap("移动位置上报间隔必须为正数");
        }
        boolean established = deviceSubscriptionLifecycleService.subscribeIfAbsent(
                deviceIdentification, DeviceSubscribeEventType.MOBILE_POSITION, interval);
        log.info("发起移动位置订阅: deviceIdentification={}, interval={}s", deviceIdentification, interval);
        if (!established) {
            log.debug("移动位置订阅已存在或正在建立，保持幂等: deviceIdentification={}", deviceIdentification);
        }
    }

    @Override
    public void unsubscribe(String deviceIdentification) {
        deviceSubscriptionLifecycleService.unsubscribeIfPresent(
                deviceIdentification, DeviceSubscribeEventType.MOBILE_POSITION);
        log.info("取消移动位置订阅: deviceIdentification={}", deviceIdentification);
    }

    @Override
    public IPage<VideoDeviceMobilePositionResultVO> pageHistory(Page<VideoDeviceMobilePosition> page,
                                                                 String deviceIdentification,
                                                                 LocalDateTime startTime,
                                                                 LocalDateTime endTime) {
        IPage<VideoDeviceMobilePosition> positionPage = superManager.pageHistory(page, deviceIdentification, startTime, endTime);
        return BeanPlusUtil.toBeanPage(positionPage, VideoDeviceMobilePositionResultVO.class);
    }
}
