package com.mqttsnet.thinglinks.video.service.sip;

import com.mqttsnet.thinglinks.video.entity.device.VideoSipConfig;
import com.mqttsnet.thinglinks.video.vo.save.device.VideoSipConfigSaveVO;
import com.mqttsnet.thinglinks.video.vo.update.device.VideoSipConfigUpdateVO;

import java.util.List;

/** Cross-datasource saga boundary for SIP config writes and the central unique claim. */
public interface VideoSipConfigWriteOrchestrator {

    VideoSipConfig create(VideoSipConfigSaveVO saveVO);

    VideoSipConfig update(VideoSipConfigUpdateVO updateVO);

    boolean delete(List<Long> ids);
}
