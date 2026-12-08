package com.mqttsnet.thinglinks.video.api;

import com.mqttsnet.basic.base.R;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

/**
 * 设备端录像控制内网接口：供不含 SIP 协议层的进程（如任务执行方）回调 video-server 下发录像命令。
 *
 * @author mqttsnet
 */
@HttpExchange("/inner/videoRecordDeviceControlOpen")
public interface VideoRecordDeviceControlOpenInnerApi {

    @PostExchange("/setRecording")
    R<Boolean> setDeviceRecording(
            @RequestParam(name = "deviceIdentification") String deviceIdentification,
            @RequestParam(name = "channelIdentification") String channelIdentification,
            @RequestParam(name = "start") Boolean start);
}
