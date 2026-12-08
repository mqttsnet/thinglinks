package com.mqttsnet.thinglinks.video.service.stream;

import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;

import java.util.Optional;

/**
 * 通道实时流的存在性保障。
 * <p>
 * 录像计划需要"窗口内即使无人观看也要有流可录"，而拉起 GB28181 实时流要发 SIP INVITE，
 * 属于协议层能力。这里在 biz 侧留一个窄接口：video-server 由协议层实现真正的点播，
 * 执行方（不含协议层）则由 boot-impl 的适配器转成对 video-server 的内网调用。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-04
 */
public interface ChannelStreamLifecycleService {

    /**
     * 确保通道的实时流处于在推状态；已在推时复用，不会重复 INVITE。
     *
     * @param deviceIdentification  设备国标编号
     * @param channelIdentification 通道国标编号
     * @return 流信息；拉不起来时返回空
     */
    Optional<StreamInfo> ensureLiveStream(String deviceIdentification, String channelIdentification);
}
