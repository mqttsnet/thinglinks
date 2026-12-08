package com.mqttsnet.thinglinks.video.event.publisher;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.thinglinks.video.event.VideoDeviceDeletedEvent;
import com.mqttsnet.thinglinks.video.event.source.VideoDeviceDeletedEventSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Description:
 * 视频设备生命周期事件发布器。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-16
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VideoDeviceEventPublisher {

    private final ApplicationEventPublisher eventPublisher;

    /**
     * 发布设备删除事件。
     *
     * <p>由删除入口在设备与通道都删成功之后调用，触发下游清理残留引用。
     *
     * @param source 设备删除事件源
     */
    public void publishVideoDeviceDeletedEvent(VideoDeviceDeletedEventSource source) {
        log.info("发布视频设备删除事件: {}", JSON.toJSONString(source));
        eventPublisher.publishEvent(new VideoDeviceDeletedEvent(source));
    }
}
