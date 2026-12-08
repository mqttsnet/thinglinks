package com.mqttsnet.thinglinks.video.manager.device;

import com.mqttsnet.basic.base.manager.SuperManager;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannelPreset;

import java.util.List;
import java.util.Optional;

/**
 * 通道预置位 Manager 接口。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-08
 */
public interface VideoChannelPresetManager extends SuperManager<VideoChannelPreset> {

    /**
     * 列出某通道已登记的预置位，按 token 的数字序优先、其次字典序排列。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @return 预置位列表，无记录时返回空列表
     */
    List<VideoChannelPreset> listByChannel(String deviceIdentification, String channelIdentification);

    /**
     * 按原生标识取一条预置位。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param presetToken           预置位原生标识
     * @return 命中的记录
     */
    Optional<VideoChannelPreset> getByToken(String deviceIdentification,
                                            String channelIdentification,
                                            String presetToken);
}
