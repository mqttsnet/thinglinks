package com.mqttsnet.thinglinks.video.media.zlm.event.listener;

import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.event.MediaServerChangeEvent;
import com.mqttsnet.thinglinks.video.enumeration.media.VideoMediaServerTypeEnum;
import com.mqttsnet.thinglinks.video.media.zlm.ZLMMediaServerStatusManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Description:
 * 监听媒体服务器变更事件，处理ZLM服务器的变更。
 *
 * @author Sun ShiHuan
 * @version 1.0.0
 * @since 2025/5/13
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MediaServerChangeEventListener {

    private final String mediaServerType = VideoMediaServerTypeEnum.ZLM.getValue();

    private final ZLMMediaServerStatusManager zlmMediaServerStatusManager;


    @EventListener
    public void onApplicationEvent(MediaServerChangeEvent event) {
        if (event.getMediaServerItemList() == null || event.getMediaServerItemList().isEmpty()) {
            return;
        }
        for (VideoMediaServerResultDTO mediaServerItem : event.getMediaServerItemList()) {
            if (!mediaServerType.equals(mediaServerItem.getType())) {
                continue;
            }
            // 节点配置改动后重新下发：Hook 地址、端口、密钥都在这份配置里，
            // 不推给 ZLM 的话它会继续按旧配置回调，而页面上显示的已经是新值了。
            // 不重启 ZLM——这些配置项都是热生效的。
            try {
                log.info("[ZLM-配置重新下发] 节点信息已变更: ID={}",
                        mediaServerItem.getMediaIdentification());
                zlmMediaServerStatusManager.setZLMConfig(mediaServerItem, false);
            } catch (RuntimeException dispatchFailure) {
                // 下发失败不能影响已经保存成功的编辑；心跳里的漂移检测会再兜一次。
                log.warn("[ZLM-配置重新下发] 失败: ID={}, error={}",
                        mediaServerItem.getMediaIdentification(), dispatchFailure.getMessage());
            }
        }
    }

}
