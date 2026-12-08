package com.mqttsnet.thinglinks.video.media.zlm.event.listener;

import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.media.server.event.publisher.MediaEventPublisher;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * hook 到达即认定节点存活：落在线状态，真正翻转了才发上线事件。
 *
 * <p>心跳任务判在线靠的是平台 → ZLM 的 {@code getServerConfig} 反向探测，只覆盖一个方向；
 * NAT、防火墙、容器网络单向可达时探测会失败，但节点其实活得好好的。
 * hook 是 ZLM 主动打过来的，报文到达本身就是存活证据，而且 {@code hook_alive_interval}
 * 通常远密于心跳任务的调度周期，上线能更快被看见。
 *
 * <p>离线仍然只由心跳任务判定：hook 停了不代表节点死了（也可能是回调地址配错），
 * 需要一次真实探测来定性。
 *
 * <p>幂等性：落库是带「当前值不等于目标值」的条件更新，每 10 秒来一次 hook 只有第一次
 * 真正写行，其余匹配 0 行。上线事件也只跟着这个写结果发——判据取自 {@code serverOnline}
 * 返回的「本次是否真的翻转」，而不是入参里那份快照：快照是 hook 进来时在 controller 里读的，
 * 到这里已经隔了一次异步派发，并发的多个 hook（以及同时在跑的心跳任务）手里可能是同一份
 * 「离线」快照，照快照判就会重复发事件。
 *
 * <p>keepalive 与 server_started 两个 hook 共用本类，判据只有这一份。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ZlmHookOnlineStateWriter {

    private final VideoMediaServerService videoMediaServerService;
    private final MediaEventPublisher eventPublisher;

    /**
     * @param hookName 只用于日志，标明是哪个 hook 触发的
     */
    void markOnline(VideoMediaServerResultDTO serverItem, String hookName) {
        String mediaId = serverItem.getMediaIdentification();
        try {
            serverItem.setOnlineStatus(true);
            if (videoMediaServerService.serverOnline(serverItem)) {
                log.info("[ZLM-HOOK事件-{}] 状态翻转 OFFLINE → ONLINE: ID={}", hookName, mediaId);
                eventPublisher.mediaServerOnlineEventPublish(serverItem);
            }
        } catch (RuntimeException writeFailure) {
            // hook 是 ZLM 的回调，落库失败不能让它拿到错误响应，与指标采集一样按尽力而为处理
            log.warn("[ZLM-HOOK事件-{}] 在线状态落库失败: mediaId={}, errorType={}",
                    hookName, mediaId, writeFailure.getClass().getSimpleName());
        }
    }

    /**
     * 只补存活时间。给「hook 到了但反向指标采集不通」这条路用：
     * 状态已经是在线，存活时间不补上就会显示成"在线但很久没心跳"。
     */
    void touchAlive(String mediaId, String hookName) {
        try {
            videoMediaServerService.touchAliveTime(mediaId);
        } catch (RuntimeException writeFailure) {
            log.warn("[ZLM-HOOK事件-{}] 存活时间落库失败: mediaId={}, errorType={}",
                    hookName, mediaId, writeFailure.getClass().getSimpleName());
        }
    }
}
