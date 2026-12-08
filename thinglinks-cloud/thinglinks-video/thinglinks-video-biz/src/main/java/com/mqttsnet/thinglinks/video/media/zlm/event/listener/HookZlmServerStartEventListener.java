package com.mqttsnet.thinglinks.video.media.zlm.event.listener;

import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.enumeration.media.VideoMediaServerTypeEnum;
import com.mqttsnet.thinglinks.video.media.zlm.event.HookZlmServerStartEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Description:
 * 监听ZLM服务器启动事件，处理ZLM服务器的启动。
 *
 * @author Sun ShiHuan
 * @version 1.0.0
 * @since 2025/5/13
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HookZlmServerStartEventListener {

    private static final String HOOK_NAME = "服务启动";

    private final String mediaServerType = VideoMediaServerTypeEnum.ZLM.getValue();

    private final ZlmHookOnlineStateWriter onlineStateWriter;

    @EventListener
    public void onApplicationEvent(HookZlmServerStartEvent event) {
        VideoMediaServerResultDTO serverItem = event.getMediaServerItem();
        if (serverItem == null || !mediaServerType.equals(serverItem.getType())) {
            return;
        }
        log.info("[ZLM-HOOK事件-服务启动] ID：{}", serverItem.getMediaIdentification());
        // 服务刚起来还能把报文打过来，就是活着；与 keepalive 共用同一套判据与幂等保证。
        // 不能按事件里的 onlineStatus 快照提前 return：既会漏掉"库里其实是离线"的情况，
        // 也会在 onlineStatus 为 null 时拆箱 NPE。
        onlineStateWriter.markOnline(serverItem, HOOK_NAME);
    }
}
