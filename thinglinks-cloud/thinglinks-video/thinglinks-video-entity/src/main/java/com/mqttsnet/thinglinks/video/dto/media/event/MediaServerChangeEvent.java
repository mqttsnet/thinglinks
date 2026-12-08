package com.mqttsnet.thinglinks.video.dto.media.event;

import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import lombok.Getter;
import lombok.Setter;
import org.springframework.context.ApplicationEvent;

import java.util.List;

/**
 * 流媒体服务变更事件
 *
 * @author mqttsnet
 */
@Getter
@Setter
public class MediaServerChangeEvent extends ApplicationEvent {

    private List<VideoMediaServerResultDTO> mediaServerItemList;

    public MediaServerChangeEvent(Object source) {
        super(source);
    }
}
