package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.service.stream.ChannelStreamLifecycleService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.Objects;

/**
 * 本地实现：同进程内有协议层时直接拉流。
 * <p>
 * 用 {@link ObjectProvider} 取协议层实现——任务执行方不含协议层，缺 bean 时不能让容器起不来。
 *
 * @author mqttsnet
 */
@Service("videoRecordStreamOpenInnerLocalFacade")
@Slf4j
public class LocalVideoRecordStreamOpenInnerFacadeImpl implements VideoRecordStreamOpenInnerFacade {

    private static final String ENSURE_FAILED_MESSAGE = "拉起录像所需的实时流失败";

    private final ObjectProvider<ChannelStreamLifecycleService> lifecycleProvider;

    public LocalVideoRecordStreamOpenInnerFacadeImpl(
            ObjectProvider<ChannelStreamLifecycleService> lifecycleProvider) {
        this.lifecycleProvider = Objects.requireNonNull(lifecycleProvider, "lifecycleProvider");
    }

    @Override
    public R<StreamInfo> ensureLiveStream(String deviceIdentification, String channelIdentification) {
        try {
            ChannelStreamLifecycleService lifecycle = lifecycleProvider.orderedStream()
                    .findFirst().orElse(null);
            if (lifecycle == null) {
                return R.fail(ENSURE_FAILED_MESSAGE);
            }
            return lifecycle.ensureLiveStream(deviceIdentification, channelIdentification)
                    .map(R::success)
                    .orElseGet(() -> R.fail(ENSURE_FAILED_MESSAGE));
        } catch (Exception e) {
            log.warn("本地拉起录像实时流失败: device={}, channel={}, error={}",
                    SensitiveLogSanitizer.sanitize(deviceIdentification),
                    SensitiveLogSanitizer.sanitize(channelIdentification),
                    SensitiveLogSanitizer.sanitize(e.getMessage()));
            return R.fail(ENSURE_FAILED_MESSAGE);
        }
    }
}
