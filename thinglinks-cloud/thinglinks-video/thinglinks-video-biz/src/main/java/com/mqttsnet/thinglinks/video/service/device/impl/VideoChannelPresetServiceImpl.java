package com.mqttsnet.thinglinks.video.service.device.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.base.service.impl.SuperServiceImpl;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannelPreset;
import com.mqttsnet.thinglinks.video.enumeration.device.PresetSourceEnum;
import com.mqttsnet.thinglinks.video.manager.device.VideoChannelPresetManager;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelPresetService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelPresetResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Description:
 * 通道预置位登记簿实现。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-08
 */
@DS(DsConstant.BASE_TENANT)
@Slf4j
@RequiredArgsConstructor
@Service
public class VideoChannelPresetServiceImpl
        extends SuperServiceImpl<VideoChannelPresetManager, Long, VideoChannelPreset>
        implements VideoChannelPresetService {

    @Override
    public List<VideoChannelPresetResultVO> listByChannel(String deviceIdentification,
                                                          String channelIdentification) {
        return superManager.listByChannel(deviceIdentification, channelIdentification)
                .stream().map(VideoChannelPresetServiceImpl::toResultVO).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<VideoChannelPresetResultVO> replaceFromDevice(
            String deviceIdentification, String channelIdentification,
            List<VideoChannelPresetResultVO> devicePresets) {
        Map<String, VideoChannelPreset> existing = new LinkedHashMap<>();
        for (VideoChannelPreset row : superManager.listByChannel(deviceIdentification, channelIdentification)) {
            existing.put(row.getPresetToken(), row);
        }

        LocalDateTime syncTime = LocalDateTime.now();
        List<VideoChannelPreset> toInsert = new ArrayList<>();
        List<VideoChannelPreset> toUpdate = new ArrayList<>();
        for (VideoChannelPresetResultVO devicePreset : devicePresets) {
            String token = devicePreset.getPresetToken();
            if (StrUtil.isBlank(token)) {
                continue;
            }
            VideoChannelPreset row = existing.remove(token);
            if (row == null) {
                toInsert.add(new VideoChannelPreset()
                        .setDeviceIdentification(deviceIdentification)
                        .setChannelIdentification(channelIdentification)
                        .setPresetToken(token)
                        .setPresetId(devicePreset.getPresetId())
                        .setPresetName(devicePreset.getPresetName())
                        .setPresetSource(PresetSourceEnum.DEVICE.getValue())
                        .setSyncTime(syncTime));
                continue;
            }
            row.setPresetId(devicePreset.getPresetId());
            // 设备没给名字就保留原有的：国标的 PresetList 常常只回编号，
            // 直接覆盖会把用户在平台上起的名字清成空。
            if (StrUtil.isNotBlank(devicePreset.getPresetName())) {
                row.setPresetName(devicePreset.getPresetName());
            }
            row.setPresetSource(PresetSourceEnum.DEVICE.getValue());
            row.setSyncTime(syncTime);
            toUpdate.add(row);
        }

        if (!toInsert.isEmpty()) {
            superManager.saveBatch(toInsert);
        }
        if (!toUpdate.isEmpty()) {
            superManager.updateBatchById(toUpdate);
        }
        if (!existing.isEmpty()) {
            // 设备上已经没有的位必须清掉：留在页面上点一次失败一次，比看不见更糟
            superManager.removeByIds(existing.values().stream().map(VideoChannelPreset::getId).toList());
            log.info("[预置位] 同步后清除设备上已不存在的记录: device={}, channel={}, 数量={}",
                    deviceIdentification, channelIdentification, existing.size());
        }
        return listByChannel(deviceIdentification, channelIdentification);
    }

    @Override
    public void upsertFromPlatform(String deviceIdentification, String channelIdentification,
                                   String presetToken, String presetName) {
        Optional<VideoChannelPreset> existing =
                superManager.getByToken(deviceIdentification, channelIdentification, presetToken);
        if (existing.isPresent()) {
            VideoChannelPreset row = existing.get();
            if (StrUtil.isBlank(presetName)) {
                return;
            }
            // 来源刻意不回退成"平台设置"：设备上确实有这一位是更强的事实，改个名字不该把它抹掉
            row.setPresetName(presetName);
            superManager.updateById(row);
            return;
        }
        superManager.save(new VideoChannelPreset()
                .setDeviceIdentification(deviceIdentification)
                .setChannelIdentification(channelIdentification)
                .setPresetToken(presetToken)
                .setPresetId(parsePresetId(presetToken))
                .setPresetName(presetName)
                .setPresetSource(PresetSourceEnum.PLATFORM.getValue()));
    }

    @Override
    public boolean rename(String deviceIdentification, String channelIdentification,
                          String presetToken, String presetName) {
        Optional<VideoChannelPreset> existing =
                superManager.getByToken(deviceIdentification, channelIdentification, presetToken);
        if (existing.isEmpty()) {
            return false;
        }
        VideoChannelPreset row = existing.get();
        row.setPresetName(presetName);
        return superManager.updateById(row);
    }

    @Override
    public void remove(String deviceIdentification, String channelIdentification, String presetToken) {
        superManager.getByToken(deviceIdentification, channelIdentification, presetToken)
                .ifPresent(row -> superManager.removeById(row.getId()));
    }

    /**
     * token 是纯数字时同时记成国标风格的编号，方便沿用编号习惯的界面直接显示。
     * <p>ONVIF 的 token 不保证是数字，解析不出来就留空，不做任何编造。
     *
     * @param presetToken 预置位原生标识
     * @return 解析出的编号，非数字时返回 {@code null}
     */
    public static Integer parsePresetId(String presetToken) {
        if (StrUtil.isBlank(presetToken)) {
            return null;
        }
        try {
            return Integer.valueOf(presetToken.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static VideoChannelPresetResultVO toResultVO(VideoChannelPreset row) {
        return VideoChannelPresetResultVO.builder()
                .id(row.getId())
                .deviceIdentification(row.getDeviceIdentification())
                .channelIdentification(row.getChannelIdentification())
                .presetToken(row.getPresetToken())
                .presetId(row.getPresetId())
                .presetName(row.getPresetName())
                .presetSource(row.getPresetSource())
                .syncTime(row.getSyncTime())
                .build();
    }
}
