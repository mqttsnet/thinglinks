package com.mqttsnet.thinglinks.video.jt1078.event.listener;

import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.service.stream.StreamInfoService;
import com.mqttsnet.thinglinks.video.jt1078.event.Jt1078StreamReadyEvent;
import com.mqttsnet.thinglinks.video.jt1078.event.source.Jt1078StreamReadyEventSource;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * Description:
 * JT/T 1078 流就绪事件监听器。
 * 网关把终端音视频转推到流媒体后发布该事件，这里负责把取流地址落进流信息缓存，
 * 使 {@code getStreamInfo} 与等待取流地址的预览/回放调用能拿到结果。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-04
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Jt1078StreamReadyEventListener {

    private final StreamInfoService streamInfoService;

    private final VideoMediaServerService videoMediaServerService;

    /**
     * 处理流就绪事件，构建并缓存多协议取流地址。
     *
     * @param event 流就绪事件
     */
    @EventListener
    public void onStreamReady(Jt1078StreamReadyEvent event) {
        Jt1078StreamReadyEventSource source = event.getEventSource();
        if (source == null || !StringUtils.hasText(source.getSimNumber())
                || source.getChannelNo() == null) {
            log.warn("[JT1078] 流就绪事件缺少终端或通道标识，已忽略: source={}", source);
            return;
        }
        if (!StringUtils.hasText(source.getApp()) || !StringUtils.hasText(source.getStream())) {
            log.warn("[JT1078] 流就绪事件缺少 app/stream，无法生成取流地址: simNumber={}, channelNo={}",
                    source.getSimNumber(), source.getChannelNo());
            return;
        }
        VideoMediaServerResultDTO mediaServer = resolveMediaServer(source.getMediaIdentification());
        if (mediaServer == null) {
            log.warn("[JT1078] 未找到可用流媒体节点，取流地址无法生成: mediaIdentification={}, simNumber={}",
                    source.getMediaIdentification(), source.getSimNumber());
            return;
        }
        StreamInfo streamInfo = streamInfoService.buildAndCacheStreamInfo(
                mediaServer,
                source.getSimNumber(),
                String.valueOf(source.getChannelNo()),
                source.getSessionType(),
                source.getApp(),
                source.getStream(),
                null);
        log.info("[JT1078] 流就绪已缓存: simNumber={}, channelNo={}, sessionType={}, app={}, stream={}, host={}",
                source.getSimNumber(), source.getChannelNo(), source.getSessionType(),
                source.getApp(), source.getStream(), streamInfo.getHost());
    }

    /**
     * 解析承载该路流的流媒体节点，节点标识缺失时回落到任一可用节点。
     *
     * @param mediaIdentification 流媒体节点标识
     * @return 流媒体节点信息，无可用节点时返回 null
     */
    private VideoMediaServerResultDTO resolveMediaServer(String mediaIdentification) {
        if (StringUtils.hasText(mediaIdentification)) {
            VideoMediaServerResultDTO dto =
                    videoMediaServerService.getVideoMediaServerResultDTO(mediaIdentification);
            if (dto != null) {
                return dto;
            }
            log.warn("[JT1078] 流媒体节点不存在，回落到默认节点: mediaIdentification={}", mediaIdentification);
        }
        List<VideoMediaServerResultDTO> list = videoMediaServerService.getVideoMediaServerResultDTOList(null);
        return (list == null || list.isEmpty()) ? null : list.get(0);
    }
}
