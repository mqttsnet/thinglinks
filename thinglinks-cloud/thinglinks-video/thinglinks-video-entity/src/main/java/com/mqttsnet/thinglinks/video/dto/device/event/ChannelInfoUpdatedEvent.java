package com.mqttsnet.thinglinks.video.dto.device.event;

import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import lombok.Getter;

/**
 * 通道普通信息更新事件。
 *
 * <p>名称、地址、配置等变化但在线状态没有真实迁移时使用。监听方只刷新缓存，
 * 不把它解释成上线或离线信号。</p>
 */
@Getter
public class ChannelInfoUpdatedEvent extends ChannelInfoBaseEventAbstract<VideoChannelResultVO> {

    public ChannelInfoUpdatedEvent(VideoChannelResultVO source) {
        super(source);
    }
}
