package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.service.stream.ChannelStreamLifecycleService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.Optional;

/**
 * 不含 SIP 协议层的进程（任务执行方）用的取流实现：转成对 video-server 的内网调用。
 * <p>
 * 只认远程 facade，<b>刻意不回退到本地 facade</b>：本地 facade 自己就是从
 * {@link ChannelStreamLifecycleService} 里挑实现的，在执行方里挑到的又是本类，会绕成死循环。
 * <p>
 * {@code @Order(100)} 排在协议层实现（Order 0）之后：video-server 同时装了两者时取协议层的，
 * 不会兜个圈子用 HTTP 打回自己。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-04
 */
@Slf4j
@Service
@Order(100)
public class RemoteBackedChannelStreamLifecycleService implements ChannelStreamLifecycleService {

    public static final String REMOTE_FACADE_BEAN = "videoRecordStreamOpenInnerRemoteFacade";

    private final ObjectProvider<VideoRecordStreamOpenInnerFacade> remoteFacadeProvider;

    public RemoteBackedChannelStreamLifecycleService(
            @Qualifier(REMOTE_FACADE_BEAN)
            ObjectProvider<VideoRecordStreamOpenInnerFacade> remoteFacadeProvider) {
        this.remoteFacadeProvider = Objects.requireNonNull(remoteFacadeProvider, "remoteFacadeProvider");
    }

    @Override
    public Optional<StreamInfo> ensureLiveStream(String deviceIdentification,
                                                 String channelIdentification) {
        VideoRecordStreamOpenInnerFacade remote = remoteFacadeProvider.getIfAvailable();
        if (remote == null) {
            log.debug("本进程既无协议层也无远程取流通道，跳过拉流: device={}", deviceIdentification);
            return Optional.empty();
        }
        R<StreamInfo> result = remote.ensureLiveStream(deviceIdentification, channelIdentification);
        if (result == null || !result.getIsSuccess() || result.getData() == null) {
            return Optional.empty();
        }
        return Optional.of(result.getData());
    }
}
