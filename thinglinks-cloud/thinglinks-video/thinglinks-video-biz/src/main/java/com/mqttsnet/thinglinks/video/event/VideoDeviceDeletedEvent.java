package com.mqttsnet.thinglinks.video.event;

import com.mqttsnet.thinglinks.video.event.source.VideoDeviceDeletedEventSource;
import lombok.Getter;
import org.springframework.context.ApplicationEvent;

/**
 * Description:
 * 视频设备删除事件。
 *
 * <p>设备与其通道删除成功后发布，用于触发下游清理对该设备的残留引用——
 * 否则会出现"设备已经删了，设备分组树里那棵子树还在"的孤儿数据。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-16
 */
@Getter
public class VideoDeviceDeletedEvent extends ApplicationEvent {

    private final VideoDeviceDeletedEventSource eventSource;

    public VideoDeviceDeletedEvent(VideoDeviceDeletedEventSource source) {
        super(source);
        this.eventSource = source;
    }
}
