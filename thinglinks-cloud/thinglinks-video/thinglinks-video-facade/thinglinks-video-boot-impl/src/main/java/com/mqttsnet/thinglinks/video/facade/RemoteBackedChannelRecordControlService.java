package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.service.record.ChannelRecordControlService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;

import java.util.Objects;

/**
 * 不含 SIP 协议层的进程（任务执行方）用的录像控制实现：转成对 video-server 的内网调用。
 * <p>
 * 只认远程 facade，<b>刻意不回退到本地 facade</b>：本地 facade 自己就是从
 * {@link ChannelRecordControlService} 里挑实现的，在执行方里挑到的又是本类，会绕成死循环。
 * <p>
 * {@code @Order(100)} 排在协议层实现（Order 0）之后：video-server 同时装了两者时取协议层的，
 * 不会兜个圈子用 HTTP 打回自己。
 *
 * @author mqttsnet
 */
@Slf4j
@Service
@Order(100)
public class RemoteBackedChannelRecordControlService implements ChannelRecordControlService {

    public static final String REMOTE_FACADE_BEAN = "videoRecordDeviceControlOpenInnerRemoteFacade";

    private final ObjectProvider<VideoRecordDeviceControlOpenInnerFacade> remoteFacadeProvider;

    public RemoteBackedChannelRecordControlService(
            @Qualifier(REMOTE_FACADE_BEAN)
            ObjectProvider<VideoRecordDeviceControlOpenInnerFacade> remoteFacadeProvider) {
        this.remoteFacadeProvider = Objects.requireNonNull(remoteFacadeProvider, "remoteFacadeProvider");
    }

    @Override
    public boolean setDeviceRecording(String deviceIdentification,
                                      String channelIdentification,
                                      boolean start) {
        VideoRecordDeviceControlOpenInnerFacade remote = remoteFacadeProvider.getIfAvailable();
        if (remote == null) {
            log.debug("本进程既无协议层也无远程控制通道，跳过设备端录像下发: device={}", deviceIdentification);
            return false;
        }
        R<Boolean> result = remote.setDeviceRecording(deviceIdentification, channelIdentification, start);
        return result != null && result.getIsSuccess() && Boolean.TRUE.equals(result.getData());
    }
}
