package com.mqttsnet.thinglinks.video.service.device;

import com.mqttsnet.basic.base.service.SuperService;
import com.mqttsnet.thinglinks.video.entity.device.VideoSipConfig;
import com.mqttsnet.thinglinks.video.vo.save.device.VideoSipConfigSaveVO;
import com.mqttsnet.thinglinks.video.vo.update.device.VideoSipConfigUpdateVO;

import java.util.List;

/**
 * Description:
 * 租户 SIP 配置业务接口。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-04-10
 */
public interface VideoSipConfigService extends SuperService<Long, VideoSipConfig> {

    List<VideoSipConfig> listEnabled();


    /**
     * 刷新当前租户的 SIP 配置到 Redis
     */
    void refreshTenantCache(Long tenantId);

    /**
     * 设为默认配置（自动取消旧默认）
     */
    void setDefault(Long id);

    /**
     * 校验 sipId 全局唯一（查 Redis Hash）
     */
    boolean isSipIdExists(String sipId);

    /**
     * 获取当前租户的默认 SIP 配置的 sipId（出站消息用）
     */
    String getDefaultSipId();

    /** 持有 sipId 锁之后的租户库写入，id 由编排器生成。 */
    VideoSipConfig createClaimed(Long configId, VideoSipConfigSaveVO saveVO);

    /** 校验目标行的旧 sipId 与预期一致后再更新，防止并发换号写串。 */
    VideoSipConfig updateClaimed(VideoSipConfigUpdateVO updateVO, String expectedOldSipId);

    /** 校验目标行的 sipId 与预期一致后再软删。 */
    boolean deleteClaimed(Long configId, String expectedSipId);
}
