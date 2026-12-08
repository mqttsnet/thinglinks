package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Description:
 * 取流地址等待器。
 * JT/T 1078 的下发是异步的：命令发出后，流要等网关把码流转推到流媒体，
 * 再由流就绪事件回填缓存。这里给上层一个同步语义，与国标 INVITE 等待 200 OK 的调用方式一致。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-04
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StreamReadyAwaiter {

    /**
     * 轮询间隔（毫秒）。
     */
    private static final long POLL_INTERVAL_MILLIS = 200L;

    private final StreamInfoManager streamInfoManager;

    /**
     * 在超时时间内等待取流地址就绪。
     *
     * @param protocolTag           协议标签，仅用于日志与异常文案
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param sessionType           会话类型，取值见 InviteSessionTypeEnum
     * @param timeoutMillis         超时时间（毫秒）
     * @return 取流信息
     */
    public StreamInfo await(String protocolTag, String deviceIdentification, String channelIdentification,
                            String sessionType, long timeoutMillis) {
        long deadline = System.nanoTime() + timeoutMillis * 1_000_000L;
        while (true) {
            Optional<StreamInfo> hit =
                    streamInfoManager.get(deviceIdentification, channelIdentification, sessionType);
            if (hit.isPresent()) {
                return hit.get();
            }
            if (System.nanoTime() >= deadline) {
                break;
            }
            try {
                Thread.sleep(POLL_INTERVAL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw BizException.wrap("{} 等待取流地址被中断: deviceIdentification={}, channelIdentification={}",
                        protocolTag, deviceIdentification, channelIdentification);
            }
        }
        log.warn("[{}] 等待取流地址超时: deviceIdentification={}, channelIdentification={}, sessionType={}, timeoutMillis={}",
                protocolTag, deviceIdentification, channelIdentification, sessionType, timeoutMillis);
        throw BizException.wrap("{} 等待取流地址超时（{} 毫秒），设备未推流或网关未上报流就绪: "
                        + "deviceIdentification={}, channelIdentification={}",
                protocolTag, timeoutMillis, deviceIdentification, channelIdentification);
    }
}
