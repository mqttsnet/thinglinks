package com.mqttsnet.thinglinks.video.service.stream;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.protocol.DeviceProtocolResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * 通道截图。
 *
 * <p>只对<b>正在推的流</b>截图，不做按需拉流——那会把一次截图变成一次完整点播，
 * 代价（占 SSRC、占端口、可能触发设备侧会话）和副作用都不透明，
 * 而调用方以为自己只是取了张图。流不在推时直接报错，让调用方自己决定要不要先点播。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SnapshotService {

    /** 等待关键帧的秒数。截图必须落在关键帧上，太短会在低帧率通道上频繁失败。 */
    private static final int SNAPSHOT_TIMEOUT_SEC = 5;

    private final DeviceProtocolResolver deviceProtocolResolver;
    private final MediaNodeServiceFactory mediaNodeServiceFactory;

    /**
     * 取指定通道当前画面的截图。
     *
     * @param deviceIdentification  设备国标编号
     * @param channelIdentification 通道国标编号
     * @return JPEG 字节
     */
    public byte[] snapshot(String deviceIdentification, String channelIdentification) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");

        StreamInfo streamInfo = deviceProtocolResolver.resolve(deviceIdentification)
                .getStreamInfo(deviceIdentification, channelIdentification)
                .orElseThrow(() -> BizException.wrap(
                        "该通道当前没有在推的流，请先点播后再截图: " + channelIdentification));

        if (streamInfo.getMediaServer() == null) {
            throw BizException.wrap("流信息里没有媒体节点，无法截图: " + channelIdentification);
        }
        VideoMediaServer mediaServer = VideoMediaServerConverter.toEntity(streamInfo.getMediaServer());

        Optional<byte[]> image;
        try {
            image = mediaNodeServiceFactory.getService(mediaServer)
                    .getSnapshotImage(mediaServer, streamInfo.getApp(), streamInfo.getStream(),
                            SNAPSHOT_TIMEOUT_SEC);
        } catch (UnsupportedOperationException unsupported) {
            // ABL 节点没有内联截图形态。这不是故障，是能力差异，要让调用方看得懂。
            throw BizException.wrap("当前媒体节点不支持截图: " + unsupported.getMessage());
        }

        return image.orElseThrow(() -> BizException.wrap(
                "截图失败，媒体节点未返回图片: " + channelIdentification));
    }
}
