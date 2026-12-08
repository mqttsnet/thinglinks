package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.service.record.ChannelRecordControlService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.Objects;

/**
 * 本地实现：同进程内有协议层时直接下发录像命令。
 * <p>
 * 用 {@link ObjectProvider} 取协议层实现——任务执行方不含协议层，缺 bean 时不能让容器起不来。
 *
 * @author mqttsnet
 */
@Service("videoRecordDeviceControlOpenInnerLocalFacade")
@Slf4j
public class LocalVideoRecordDeviceControlOpenInnerFacadeImpl
        implements VideoRecordDeviceControlOpenInnerFacade {

    private static final String CONTROL_FAILED_MESSAGE = "下发设备端录像命令失败";

    private final ObjectProvider<ChannelRecordControlService> recordControlProvider;

    public LocalVideoRecordDeviceControlOpenInnerFacadeImpl(
            ObjectProvider<ChannelRecordControlService> recordControlProvider) {
        this.recordControlProvider = Objects.requireNonNull(recordControlProvider, "recordControlProvider");
    }

    @Override
    public R<Boolean> setDeviceRecording(String deviceIdentification,
                                         String channelIdentification,
                                         Boolean start) {
        try {
            ChannelRecordControlService recordControl = recordControlProvider.orderedStream()
                    .findFirst().orElse(null);
            if (recordControl == null) {
                return R.fail(CONTROL_FAILED_MESSAGE);
            }
            boolean issued = recordControl.setDeviceRecording(
                    deviceIdentification, channelIdentification, Boolean.TRUE.equals(start));
            return issued ? R.success(true) : R.fail(CONTROL_FAILED_MESSAGE);
        } catch (Exception e) {
            log.warn("本地下发设备端录像命令失败: device={}, channel={}, start={}, error={}",
                    SensitiveLogSanitizer.sanitize(deviceIdentification),
                    SensitiveLogSanitizer.sanitize(channelIdentification),
                    start,
                    SensitiveLogSanitizer.sanitize(e.getMessage()));
            return R.fail(CONTROL_FAILED_MESSAGE);
        }
    }
}
