package com.mqttsnet.thinglinks.video.media.server.event.listener;

import com.mqttsnet.thinglinks.video.dto.media.event.MediaServerOfflineEvent;
import com.mqttsnet.thinglinks.video.dto.media.event.MediaServerOnlineEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;


/**
 * 媒体节点上下线通知的订阅入口。
 *
 * <p>这里<b>不写库</b>：{@code online_status} 由发事件的那一方（hook / 心跳任务 / 启动探测）
 * 用条件更新直接落，事件只在真正翻转时发出，属于事后通知。
 * 不在这里再调 {@code serverOnline/serverOffline} 兜底：那必然是一条 0 行的空写，
 * 只会让"谁拥有这一列"变得含糊。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
public class MediaServerStatusEventListener {

    @EventListener
    public void onApplicationEvent(MediaServerOnlineEvent event) {
        log.info("[媒体节点] 上线 ID：{}", event.getMediaServer().getMediaIdentification());
    }

    @EventListener
    public void onApplicationEvent(MediaServerOfflineEvent event) {
        log.info("[媒体节点] 离线 ID：{}", event.getMediaServer().getMediaIdentification());
    }
}
