package com.mqttsnet.thinglinks.video.onvif;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.service.stream.RtspPlayService;
import com.mqttsnet.thinglinks.video.vo.result.record.DeviceRecordResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * <p>
 * ONVIF 设备侧录像回放（Profile G）。
 * <p>路径是：先检索出覆盖所选时间的那段录像，再用它的令牌取回放地址，
 * 最后把这个地址交给流媒体节点拉流。时间选择落在回放地址与 RTSP 会话上，
 * 不需要往 {@code addStreamProxy} 里塞 Range 头。
 * </p>
 *
 * @author mqttsnet
 * @date 2026-09-08
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OnvifPlaybackService {

    private final OnvifSoapClient onvifSoapClient;
    private final OnvifEndpointResolver endpointResolver;
    private final OnvifRecordingSearchService recordingSearchService;
    private final RtspPlayService rtspPlayService;

    /**
     * 该设备能否从设备侧起播。
     * <p>与 {@link OnvifRecordingSearchService#isSupported} 是两件事：
     * 检索靠 Search 服务，起播靠 Replay 服务，设备可以只报其中一个。
     *
     * @param deviceIdentification 设备标识
     * @return 支持返回 true
     */
    public boolean isSupported(String deviceIdentification) {
        try {
            String replayXaddr = endpointResolver.resolve(deviceIdentification).replayServiceUrl();
            return replayXaddr != null && !replayXaddr.isBlank();
        } catch (Exception e) {
            log.debug("[ONVIF] 判定设备侧回放能力失败，按不支持处理: device={}, error={}",
                    deviceIdentification, e.getMessage());
            return false;
        }
    }

    /**
     * 起播设备上某个时间段的录像。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param startTime             回放起始时间
     * @param endTime               回放结束时间
     * @return 流信息
     */
    public StreamInfo startPlayback(String deviceIdentification, String channelIdentification,
                                    LocalDateTime startTime, LocalDateTime endTime) {
        OnvifEndpointResolver.OnvifEndpoint endpoint = endpointResolver.resolve(deviceIdentification);
        String replayXaddr = endpoint.requireReplayServiceUrl(deviceIdentification);

        String recordingToken = resolveRecordingToken(
                deviceIdentification, channelIdentification, startTime, endTime);
        String replayUri = onvifSoapClient.getReplayUri(
                replayXaddr, endpoint.username(), endpoint.password(), recordingToken);
        log.info("[ONVIF 回放] 取到回放地址: device={}, recordingToken={}, uri={}",
                deviceIdentification, recordingToken, replayUri);

        return rtspPlayService.proxyUrl(deviceIdentification, channelIdentification, replayUri,
                InviteSessionTypeEnum.PLAYBACK.getValue());
    }

    /**
     * 停止设备侧回放。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     */
    public void stopPlayback(String deviceIdentification, String channelIdentification) {
        rtspPlayService.stop(deviceIdentification, channelIdentification,
                InviteSessionTypeEnum.PLAYBACK.getValue());
        log.info("[ONVIF 回放] 已停止: device={}, channel={}", deviceIdentification, channelIdentification);
    }

    /**
     * 找出覆盖所选时间段的录像令牌。
     * <p>命中多段时取第一段——检索结果按开始时间升序，第一段就是最早覆盖到 startTime 的那段。
     * 一段录像放完后要接着放下一段属于连播，那是另一回事，这里不做。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param startTime             起始时间
     * @param endTime               结束时间
     * @return 录像令牌
     */
    private String resolveRecordingToken(String deviceIdentification, String channelIdentification,
                                         LocalDateTime startTime, LocalDateTime endTime) {
        List<DeviceRecordResultVO> records = recordingSearchService.listRecords(
                deviceIdentification, channelIdentification, startTime, endTime);
        if (records.isEmpty()) {
            throw BizException.wrap("所选时间段设备上没有录像: " + deviceIdentification);
        }
        return records.stream()
                .filter(r -> r.getRecordIdentification() != null && !r.getRecordIdentification().isBlank())
                .findFirst()
                .map(DeviceRecordResultVO::getRecordIdentification)
                // 检索到了录像却没有令牌，说明设备返回的条目不完整，取不到回放地址
                .orElseThrow(() -> BizException.wrap("设备返回的录像条目缺少令牌，无法回放: "
                        + deviceIdentification));
    }
}
