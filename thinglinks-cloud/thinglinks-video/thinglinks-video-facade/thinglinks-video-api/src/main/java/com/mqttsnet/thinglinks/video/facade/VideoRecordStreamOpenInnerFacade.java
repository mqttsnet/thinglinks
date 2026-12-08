package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;

/**
 * 录像取流门面：本地实现直接调协议层，远程实现走内网 HTTP 打到 video-server。
 *
 * @author mqttsnet
 */
public interface VideoRecordStreamOpenInnerFacade {

    R<StreamInfo> ensureLiveStream(String deviceIdentification, String channelIdentification);
}
