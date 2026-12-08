package com.mqttsnet.thinglinks.video.service.device;

import com.mqttsnet.basic.base.service.SuperService;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannelPreset;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelPresetResultVO;

import java.util.List;

/**
 * 通道预置位登记簿。
 *
 * <p>纯平台侧存储，不认识任何协议：谁把设备上的预置位查回来的、用哪种命令调用的，
 * 都由协议层负责，这里只保存"这个通道上有哪些位、分别叫什么"。</p>
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-08
 */
public interface VideoChannelPresetService extends SuperService<Long, VideoChannelPreset> {

    /**
     * 列出通道已登记的预置位。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @return 预置位列表，无记录时返回空列表
     */
    List<VideoChannelPresetResultVO> listByChannel(String deviceIdentification,
                                                   String channelIdentification);

    /**
     * 用设备返回的列表全量覆盖登记簿。
     *
     * <p>覆盖语义是刻意的：设备上已经没有的位留在页面上，点一次失败一次，比看不见更糟。</p>
     * <p>名字的取舍：设备给了名字就以设备为准；<b>设备没给名字时保留平台原有的名字</b>——
     * 国标的 PresetList 经常只回编号，直接覆盖会把用户起的名字清空。</p>
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param devicePresets         设备返回的预置位
     * @return 覆盖后的预置位列表
     */
    List<VideoChannelPresetResultVO> replaceFromDevice(String deviceIdentification,
                                                       String channelIdentification,
                                                       List<VideoChannelPresetResultVO> devicePresets);

    /**
     * 登记一次平台侧的预置位设置。
     *
     * <p>已存在同 token 的记录时只更新名字，不把来源从"设备同步"改回"平台设置"：
     * 设备上确实存在这一位是更强的事实，不该被一次改名冲掉。</p>
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param presetToken           预置位原生标识
     * @param presetName            预置位名称，可为空
     */
    void upsertFromPlatform(String deviceIdentification, String channelIdentification,
                            String presetToken, String presetName);

    /**
     * 只改平台侧的名字，不下发任何命令。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param presetToken           预置位原生标识
     * @param presetName            新名称
     * @return 登记簿里有这条记录并改成功返回 true
     */
    boolean rename(String deviceIdentification, String channelIdentification,
                   String presetToken, String presetName);

    /**
     * 从登记簿移除一条预置位。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param presetToken           预置位原生标识
     */
    void remove(String deviceIdentification, String channelIdentification, String presetToken);
}
