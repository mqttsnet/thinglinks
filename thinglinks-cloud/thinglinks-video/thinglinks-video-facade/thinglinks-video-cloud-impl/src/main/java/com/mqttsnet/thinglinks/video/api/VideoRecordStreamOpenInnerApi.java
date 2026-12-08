package com.mqttsnet.thinglinks.video.api;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

/**
 * 录像取流内网接口：供不含 SIP 协议层的进程（如任务执行方）回调 video-server 拉起实时流。
 *
 * @author mqttsnet
 */
@HttpExchange("/inner/videoRecordStreamOpen")
public interface VideoRecordStreamOpenInnerApi {

    @PostExchange("/ensure")
    R<StreamInfo> ensureLiveStream(
            @RequestParam(name = "deviceIdentification") String deviceIdentification,
            @RequestParam(name = "channelIdentification") String channelIdentification);
}
