package com.mqttsnet.thinglinks.video.manager.device.impl;

import com.mqttsnet.basic.base.manager.impl.SuperManagerImpl;
import com.mqttsnet.basic.database.mybatis.conditions.query.QueryWrap;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannelPreset;
import com.mqttsnet.thinglinks.video.manager.device.VideoChannelPresetManager;
import com.mqttsnet.thinglinks.video.mapper.device.VideoChannelPresetMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Description:
 * 通道预置位 Manager 实现。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-08
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class VideoChannelPresetManagerImpl
        extends SuperManagerImpl<VideoChannelPresetMapper, VideoChannelPreset>
        implements VideoChannelPresetManager {

    /**
     * 数字编号在前按数值排（1、2、10 而不是 1、10、2），非数字 token 排在后面按字典序。
     * 排序放在内存里做：一个通道的预置位上限是 255 条，不值得为它写 SQL 表达式排序。
     */
    private static final Comparator<VideoChannelPreset> DISPLAY_ORDER =
            Comparator.comparing((VideoChannelPreset preset) -> preset.getPresetId() == null)
                    .thenComparing(VideoChannelPreset::getPresetId,
                            Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(VideoChannelPreset::getPresetToken,
                            Comparator.nullsLast(Comparator.naturalOrder()));

    @Override
    public List<VideoChannelPreset> listByChannel(String deviceIdentification,
                                                  String channelIdentification) {
        QueryWrap<VideoChannelPreset> queryWrap = new QueryWrap<>();
        queryWrap.lambda()
                .eq(VideoChannelPreset::getDeviceIdentification, deviceIdentification)
                .eq(VideoChannelPreset::getChannelIdentification, channelIdentification);
        return list(queryWrap).stream().sorted(DISPLAY_ORDER).toList();
    }

    @Override
    public Optional<VideoChannelPreset> getByToken(String deviceIdentification,
                                                   String channelIdentification,
                                                   String presetToken) {
        QueryWrap<VideoChannelPreset> queryWrap = new QueryWrap<>();
        queryWrap.lambda()
                .eq(VideoChannelPreset::getDeviceIdentification, deviceIdentification)
                .eq(VideoChannelPreset::getChannelIdentification, channelIdentification)
                .eq(VideoChannelPreset::getPresetToken, presetToken);
        return Optional.ofNullable(getOne(queryWrap, false));
    }
}
