package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;

/**
 * 设备端录像控制门面：本地实现直接调协议层，远程实现走内网 HTTP 打到 video-server。
 *
 * @author mqttsnet
 */
public interface VideoRecordDeviceControlOpenInnerFacade {

    R<Boolean> setDeviceRecording(String deviceIdentification, String channelIdentification, Boolean start);
}
