package com.mqttsnet.thinglinks.video.media.abl;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import cn.hutool.core.collection.CollUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.enumeration.media.VideoMediaServerTypeEnum;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.media.common.MediaHeartbeatExecutionException;
import com.mqttsnet.thinglinks.video.media.common.MediaHeartbeatResult;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.media.server.event.publisher.MediaEventPublisher;
import com.mqttsnet.thinglinks.video.vo.result.media.VideoMediaServerMetricsResultVO;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.vo.query.media.VideoMediaServerPageQuery;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/**
 * 管理 ABL 流媒体节点的状态
 * <p>
 * 参照 {@link com.mqttsnet.thinglinks.video.media.zlm.ZLMMediaServerStatusManager} 实现，
 * 由 iot-executor 通过 XXL-Job 调度触发心跳检测。
 * 该类是 executor → FacadeImpl 调用链中第一个业务入口 Bean，
 * 必须标注 {@code @DS} 以确保多租户场景下数据源正确切换，
 * 参照 link 模块 {@code DeviceCacheService} 的处理方式。
 * </p>
 *
 * @author mqttsnet
 * @date 2026-04-05
 */
@Slf4j
@Component
@RequiredArgsConstructor
@DS(DsConstant.BASE_TENANT)
public class ABLMediaServerStatusManager {

    private final String mediaServerType = VideoMediaServerTypeEnum.ABL.getValue();
    private final VideoMediaServerService videoMediaServerService;
    private final MediaEventPublisher eventPublisher;
    private final MediaNodeServiceFactory mediaNodeServiceFactory;

    /**
     * 供 VideoJobHandlerFacadeImpl 调用的入口方法。
     *
     * @param tenantId 租户ID
     */
    public MediaHeartbeatResult executeForTenant(Long tenantId) {
        requirePositive(tenantId, "tenantId");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        try {
            ContextUtil.remove();
            MDC.clear();
            ContextUtil.setTenantId(tenantId);
            MDC.put(com.mqttsnet.basic.context.ContextConstants.TENANT_ID_HEADER,
                    String.valueOf(tenantId));
            return executeMediaServerCacheRefresh(String.valueOf(tenantId));
        } finally {
            ContextUtil.remove();
            if (!originalContext.isEmpty()) {
                ContextUtil.setLocalMap(new HashMap<>(originalContext));
            }
            if (originalMdc == null) {
                MDC.clear();
            } else {
                MDC.setContextMap(new HashMap<>(originalMdc));
            }
        }
    }

    private MediaHeartbeatResult executeMediaServerCacheRefresh(String tenantId) {
        VideoMediaServerPageQuery query = new VideoMediaServerPageQuery()
                .setType(mediaServerType);
        List<VideoMediaServerResultDTO> serverList = videoMediaServerService.getVideoMediaServerResultDTOList(query);

        if (CollUtil.isEmpty(serverList)) {
            log.debug("[ABL-心跳检测] tenantId: {} ,未找到ABL媒体服务器", tenantId);
            return MediaHeartbeatResult.empty();
        }

        // 每次心跳都对每个节点做真实探测
        int succeeded = 0;
        int failed = 0;
        RuntimeException firstFailure = null;
        for (VideoMediaServerResultDTO server : serverList) {
            try {
                heartbeatOne(server);
                succeeded++;
            } catch (RuntimeException nodeFailure) {
                failed++;
                if (firstFailure == null) {
                    firstFailure = nodeFailure;
                }
                log.warn("[ABL-心跳检测] 单节点处理失败: mediaIdentification={}, errorType={}",
                        server == null ? null : server.getMediaIdentification(),
                        nodeFailure.getClass().getSimpleName());
            }
        }
        MediaHeartbeatResult result = new MediaHeartbeatResult(succeeded + failed, succeeded, failed);
        if (failed > 0) {
            throw new MediaHeartbeatExecutionException(
                    "ABL media heartbeat failed for " + failed + " node(s)",
                    result,
                    firstFailure);
        }
        return result;
    }

    private static void requirePositive(Long value, String name) {
        if (value == null || value <= 0L) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    /**
     * 单节点心跳：探测 → 落库（幂等）→ 真正翻转了才发事件。
     */
    private void heartbeatOne(VideoMediaServerResultDTO server) {
        String mediaId = server.getMediaIdentification();
        VideoMediaServerMetricsResultVO metrics = probeMetrics(server);
        boolean reachable = metrics != null;

        if (reachable) {
            log.info("[ABL-心跳成功] ID={}, 地址={}:{}", mediaId, server.getHost(), server.getHttpPort());
            server.setOnlineStatus(true);
            // 直接落库（幂等）；翻转与否以真正写到的行为准，不看 server 里那份快照——
            // 心跳任务不止一个调度入口（单类型心跳与 refreshAll），并发进来时两边的快照可能都是"离线"。
            boolean flippedToOnline = videoMediaServerService.serverOnline(server);
            // 顺手把指标也写一次
            try {
                videoMediaServerService.updateServerMetrics(mediaId,
                        metrics.getCpuUsage(), metrics.getMemoryUsage(),
                        metrics.getCurrentStreams(), metrics.getNetworkInSpeed(), metrics.getNetworkOutSpeed());
            } catch (Exception e) {
                log.debug("[ABL-指标更新] 失败（忽略）: mediaId={}, error={}", mediaId, e.getMessage());
            }
            if (flippedToOnline) {
                log.info("[ABL-状态翻转] OFFLINE → ONLINE: ID={}", mediaId);
                eventPublisher.mediaServerOnlineEventPublish(server);
            }
        } else {
            log.warn("[ABL-心跳失败] ID={}, 地址={}:{}", mediaId, server.getHost(), server.getHttpPort());
            server.setOnlineStatus(false);
            if (videoMediaServerService.serverOffline(server)) {
                log.warn("[ABL-状态翻转] ONLINE → OFFLINE: ID={}", mediaId);
                eventPublisher.mediaServerOfflineEventPublish(server);
            }
        }
    }

    /**
     * 探测 ABL 服务器指标；不可达或失败响应返回 null（由调用方判定离线）。
     * 客户端契约之外的处理异常继续向上抛出，由组织级聚合记录失败。
     */
    private VideoMediaServerMetricsResultVO probeMetrics(VideoMediaServerResultDTO server) {
        VideoMediaServer entity = toEntity(server);
        var mediaNodeService = mediaNodeServiceFactory.getService(entity);
        if (!mediaNodeService.checkServerOnline(entity)) {
            return null;
        }
        return mediaNodeService.getServerMetrics(entity);
    }

    private void collectAndUpdateMetrics(VideoMediaServerResultDTO server) {
        try {
            VideoMediaServer entity = toEntity(server);
            VideoMediaServerMetricsResultVO metrics = mediaNodeServiceFactory
                    .getService(entity)
                    .getServerMetrics(entity);

            videoMediaServerService.updateServerMetrics(
                    server.getMediaIdentification(),
                    metrics.getCpuUsage(),
                    metrics.getMemoryUsage(),
                    metrics.getCurrentStreams(),
                    metrics.getNetworkInSpeed(),
                    metrics.getNetworkOutSpeed());
        } catch (Exception e) {
            log.debug("[ABL-指标采集] 采集失败: mediaId={}, error={}",
                    server.getMediaIdentification(), e.getMessage());
        }
    }

    private VideoMediaServer toEntity(VideoMediaServerResultDTO dto) {
        VideoMediaServer entity = new VideoMediaServer();
        entity.setHost(dto.getHost());
        entity.setHttpPort(dto.getHttpPort());
        entity.setSecret(dto.getSecret());
        entity.setType(dto.getType());
        return entity;
    }
}
