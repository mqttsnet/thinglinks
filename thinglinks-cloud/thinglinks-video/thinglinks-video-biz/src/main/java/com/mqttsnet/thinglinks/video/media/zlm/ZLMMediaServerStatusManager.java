package com.mqttsnet.thinglinks.video.media.zlm;

import java.io.File;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import cn.hutool.core.collection.CollUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.cache.ZlmHookCredentialCacheVO;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.zlm.ZLMServerConfig;
import com.mqttsnet.thinglinks.video.enumeration.media.VideoMediaServerTypeEnum;
import com.mqttsnet.thinglinks.video.enumeration.hook.ZlmHookCredentialStatus;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.manager.media.VideoMediaServerManager;
import com.mqttsnet.thinglinks.video.manager.hook.ZlmHookCredentialManager;
import com.mqttsnet.thinglinks.video.media.common.MediaApiResult;
import com.mqttsnet.thinglinks.video.media.common.MediaHeartbeatExecutionException;
import com.mqttsnet.thinglinks.video.media.common.MediaHeartbeatResult;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.media.server.event.publisher.MediaEventPublisher;
import com.mqttsnet.thinglinks.video.vo.result.media.VideoMediaServerMetricsResultVO;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookTokenService;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookCredentialLifecycleService;
import com.mqttsnet.thinglinks.video.vo.query.media.VideoMediaServerPageQuery;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Component;
import org.springframework.util.ObjectUtils;
import org.slf4j.MDC;

/**
 * 管理 ZLM 流媒体节点的状态
 * <p>
 * 由 iot-executor 通过 XXL-Job 调度触发心跳检测。
 * 该类是 executor → FacadeImpl 调用链中第一个业务入口 Bean，
 * 必须标注 {@code @DS} 以确保多租户场景下数据源正确切换，
 * 参照 link 模块 {@code DeviceCacheService} 的处理方式。
 * </p>
 *
 * @author mqttsnet
 */
@Slf4j
@Component
// 无状态(字段全为注入的协作者),加 refresh scope 让下面的 @Value 能跟随 Nacos 变更重新注入。
// 调用方经 XXL-Job 触发,不在消息热路径,scope 代理的额外一跳可忽略。
@RefreshScope
@RequiredArgsConstructor
@DS(DsConstant.BASE_TENANT)
public class ZLMMediaServerStatusManager {

    private final String mediaServerType = VideoMediaServerTypeEnum.ZLM.getValue();
    private final ZlmRestClient zlmRestClient;
    private final VideoMediaServerService videoMediaServerService;
    private final VideoMediaServerManager videoMediaServerManager;
    private final com.mqttsnet.thinglinks.video.manager.stream.RtpPortManager rtpPortManager;
    private final MediaEventPublisher eventPublisher;
    private final MediaNodeServiceFactory mediaNodeServiceFactory;
    private final ZlmHookCredentialManager hookCredentialManager;
    private final ZlmHookTokenService hookTokenService;
    private final ZlmHookCredentialLifecycleService hookCredentialLifecycleService;
    @Value("${media.hook-domain-prefix:http://127.0.0.1:18760/video/anyTenant/zlmHook/index/hook}")
    private String mediaHookDomainPrefix;

    /**
     * 供 VideoJobHandlerFacadeImpl 调用的入口方法（已设置租户上下文）。
     * <p>
     * 原 {@code @Scheduled(fixedRate = 60 * 1000)} 已移除，
     * 改由 iot-executor 通过 XXL-Job 调度触发。
     * </p>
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
        //获取所有媒体服务器
        VideoMediaServerPageQuery mediaServerPageQuery = new VideoMediaServerPageQuery()
                .setType(mediaServerType);
        List<VideoMediaServerResultDTO> mediaServerResultDTOList = videoMediaServerService.getVideoMediaServerResultDTOList(mediaServerPageQuery);

        if (CollUtil.isEmpty(mediaServerResultDTOList)) {
            log.info("[获取媒体服务器列表] tenantId: {} ,未找到媒体服务器", tenantId);
            return MediaHeartbeatResult.empty();
        }

        // 每次心跳都对每个节点做真实探测——cache 不再决定走不走业务，仅作为最近心跳的快照（业务侧可读）
        int succeeded = 0;
        int failed = 0;
        RuntimeException firstFailure = null;
        for (VideoMediaServerResultDTO server : mediaServerResultDTOList) {
            try {
                heartbeatOne(server);
                succeeded++;
            } catch (RuntimeException nodeFailure) {
                // Credential/config failures are node-scoped. One bad node must not starve later nodes.
                failed++;
                if (firstFailure == null) {
                    firstFailure = nodeFailure;
                }
                log.warn("[ZLM-心跳检测] 单节点处理失败: mediaIdentification={}, errorType={}",
                        server == null ? null : server.getMediaIdentification(),
                        nodeFailure.getClass().getSimpleName());
            }
        }
        MediaHeartbeatResult result = new MediaHeartbeatResult(succeeded + failed, succeeded, failed);
        if (failed > 0) {
            throw new MediaHeartbeatExecutionException(
                    "ZLM media heartbeat failed for " + failed + " node(s)",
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
     * 单节点心跳：探测 → 落库（幂等）→ 状态翻转才发事件 → 顺手刷新 cache。
     * <p>事件机制只用于"状态翻转通知"（避免狂发上线/离线事件给订阅者）。
     * DB 一致性由 {@code service.serverOnline/serverOffline} 直接写保证，不依赖事件链是否能跑到。
     */
    private void heartbeatOne(VideoMediaServerResultDTO server) {
        String mediaId = server.getMediaIdentification();
        ZLMServerConfig config = probeServerConfig(server);
        boolean reachable = config != null;

        if (reachable) {
            log.info("[ZLM-心跳成功] ID={}, 地址={}:{}", mediaId, server.getHost(), server.getHttpPort());
            initZLMMediaServerPort(server, config);
            server.setOnlineStatus(true);
            // 直接落库（幂等）；翻转与否以真正写到的行为准，不看 server 里那份快照——
            // 上线现在还有 keepalive hook 这个写入方，同一轮里两边拿到的快照可能都是"离线"。
            if (videoMediaServerService.serverOnline(server)) {
                log.info("[ZLM-状态翻转] OFFLINE → ONLINE: ID={}", mediaId);
                eventPublisher.mediaServerOnlineEventPublish(server);
            }
            if (Boolean.FALSE.equals(server.getAutoConfig())) {
                // 未开启自动配置时平台不向 ZLM 下发配置，派生的 Hook 凭据激活不了，该节点的回调会一直被拒绝。
                // 保存与编辑会拒绝这种配置，这里兜住库里已有的这类节点，至少让日志说清原因。
                log.warn("[ZLM-心跳] 节点未开启自动配置，平台不会下发 Hook 配置与凭据，回调会被拒绝: ID={}", mediaId);
            } else {
                boolean hookConfigDrift = "0".equals(config.getHookEnable())
                        || !Objects.equals(server.getHookAliveInterval(), config.getHookAliveInterval());
                // 地址漂移单独判定：它只需重新下发，不必重启 ZLM。
                if (hookConfigDrift || hookAddressDrift(server, config)
                        || needsHookCredentialRefresh(server)) {
                    setZLMConfig(server, hookConfigDrift);
                }
            }
            collectAndUpdateMetrics(server);
        } else {
            log.warn("[ZLM-心跳失败] ID={}, 地址={}:{}", mediaId, server.getHost(), server.getHttpPort());
            server.setOnlineStatus(false);
            if (videoMediaServerService.serverOffline(server)) {
                log.warn("[ZLM-状态翻转] ONLINE → OFFLINE: ID={}", mediaId);
                eventPublisher.mediaServerOfflineEventPublish(server);
            }
        }
    }

    /**
     * 探测 ZLM 服务器配置；不可达或失败响应返回 null（由调用方判定离线）。
     * 客户端契约之外的处理异常继续向上抛出，由组织级聚合记录失败。
     */
    private ZLMServerConfig probeServerConfig(VideoMediaServerResultDTO server) {
        MediaApiResult result = zlmRestClient.get(toEntity(server), "getServerConfig", null);
        if (!result.isSuccess() || result.getData() == null) {
            return null;
        }
        JSONArray data = result.getData().getJSONArray("data");
        if (data == null || data.isEmpty()) {
            return null;
        }
        return JSON.parseObject(JSON.toJSONString(data.get(0)), ZLMServerConfig.class);
    }

    private void initZLMMediaServerPort(VideoMediaServerResultDTO mediaServerItem, ZLMServerConfig zlmServerConfig) {
        // 端口只会从配置中读取一次，一旦自己配置或者读取过了将不在配置
        if (mediaServerItem.getHttpSslPort() == 0) {
            mediaServerItem.setHttpSslPort(zlmServerConfig.getHttpSSLport());
        }
        if (mediaServerItem.getRtmpPort() == 0) {
            mediaServerItem.setRtmpPort(zlmServerConfig.getRtmpPort());
        }
        if (mediaServerItem.getRtmpSslPort() == 0) {
            mediaServerItem.setRtmpSslPort(zlmServerConfig.getRtmpSslPort());
        }
        if (mediaServerItem.getRtspPort() == 0) {
            mediaServerItem.setRtspPort(zlmServerConfig.getRtspPort());
        }
        if (mediaServerItem.getRtspSslPort() == 0) {
            mediaServerItem.setRtspSslPort(zlmServerConfig.getRtspSSlport());
        }
        if (mediaServerItem.getRtpProxyPort() == 0) {
            mediaServerItem.setRtpProxyPort(zlmServerConfig.getRtpProxyPort());
        }
        syncRtpPortRangeFromZlm(mediaServerItem, zlmServerConfig);
        if (mediaServerItem.getFlvSslPort() == 0) {
            mediaServerItem.setFlvSslPort(zlmServerConfig.getHttpSSLport());
        }
        if (mediaServerItem.getWsFlvSslPort() == 0) {
            mediaServerItem.setWsFlvSslPort(zlmServerConfig.getHttpSSLport());
        }
        if (Objects.isNull(zlmServerConfig.getTranscodeSuffix())) {
            mediaServerItem.setTranscodeSuffix(null);
        } else {
            mediaServerItem.setTranscodeSuffix(zlmServerConfig.getTranscodeSuffix());
        }
        mediaServerItem.setHookAliveInterval(10);
    }

    /**
     * 把 ZLM 实际监听的收流端口范围回填到库里。
     *
     * <p>平台的 RTP 端口池按这个范围分配端口，再通过 SDP 告诉设备往哪推。库里为空时会落到
     * 代码里的兜底范围，而兜底范围一旦比 ZLM 实际监听的宽，分配出来的端口 ZLM 根本不收——
     * 设备把流推过去石沉大海。这种故障最难查：信令全程正常（INVITE、200 OK、ACK 都通），
     * 平台也返回播放成功，就是没有画面，且没有任何一处报错。
     *
     * <p>只在库里为空时回填，不覆盖运维显式配置过的值。
     */
    private void syncRtpPortRangeFromZlm(VideoMediaServerResultDTO mediaServerItem,
                                         ZLMServerConfig zlmServerConfig) {
        if (cn.hutool.core.util.StrUtil.isNotBlank(mediaServerItem.getRtpPortRange())) {
            return;
        }
        String zlmRange = zlmServerConfig == null ? null : zlmServerConfig.getPortRange();
        if (cn.hutool.core.util.StrUtil.isBlank(zlmRange)) {
            return;
        }
        // ZLM 用 "30000-30063"，平台内部用 "30000,30063"。
        String normalized = zlmRange.trim().replace("-", ",");
        mediaServerItem.setRtpPortRange(normalized);
        try {
            videoMediaServerManager.update(com.baomidou.mybatisplus.core.toolkit.Wrappers
                    .<VideoMediaServer>lambdaUpdate()
                    .eq(VideoMediaServer::getMediaIdentification, mediaServerItem.getMediaIdentification())
                    .set(VideoMediaServer::getRtpPortRange, normalized));
            // 池子可能是按旧范围建的，清掉让它按新范围重建。
            rtpPortManager.clearPool(mediaServerItem.getMediaIdentification());
            log.info("[媒体服务节点] 回填 RTP 收流端口范围: mediaIdentification={}, range={}",
                    mediaServerItem.getMediaIdentification(), normalized);
        } catch (RuntimeException persistFailure) {
            log.warn("[媒体服务节点] RTP 端口范围回填失败: mediaIdentification={}, error={}",
                    mediaServerItem.getMediaIdentification(), persistFailure.getMessage());
        }
    }

    public void setZLMConfig(VideoMediaServerResultDTO mediaServerItem, boolean restart) {
        String mediaIdentification = requireText(
                mediaServerItem.getMediaIdentification(), "mediaIdentification");
        Long tenantId = ContextUtil.getTenantId();
        if (tenantId == null || tenantId <= 0L) {
            throw new IllegalStateException("tenantId must be positive");
        }
        hookCredentialLifecycleService.withLock(tenantId, mediaIdentification, () -> {
            VideoMediaServerResultDTO current = videoMediaServerService
                    .getVideoMediaServerResultDTO(mediaIdentification);
            if (!sameCredentialSnapshot(mediaServerItem, current)) {
                log.info("[媒体服务节点] 跳过过期的 Hook 配置快照: mediaIdentification={}",
                        mediaIdentification);
                return null;
            }
            setZLMConfigLocked(current, restart);
            return null;
        });
    }

    /**
     * Hook 回调 URL 前缀：优先 per-ZLM 的 hookHost，否则用全局 media.hook-domain-prefix。
     */
    private String resolveHookPrefix(VideoMediaServerResultDTO mediaServerItem) {
        String hookHostFromDb = mediaServerItem.getHookHost();
        return isValidHookPrefix(hookHostFromDb)
                ? normalizeHookPrefix(hookHostFromDb)
                : normalizeHookPrefix(mediaHookDomainPrefix);
    }

    /**
     * ZLM 上现存的回调地址是否已经不是平台期望的前缀。
     *
     * <p>只比 {@code hook.enable} 与心跳间隔是不够的：网关域名或回调路径改动之后，
     * 只要这台 ZLM 一直在线就不会被判成漂移，旧地址会一直沿用——所有 Hook 静默失效，
     * 而 ZLM 自己看起来一切正常（enable=1、地址也在），排查时极难联想到。
     */
    private boolean hookAddressDrift(VideoMediaServerResultDTO mediaServerItem, ZLMServerConfig config) {
        String actual = config == null ? null : config.getHookOnStreamChanged();
        if (cn.hutool.core.util.StrUtil.isBlank(actual)) {
            // 地址为空说明 Hook 压根没配（或该 ZLM 版本不返回此字段），
            // 交给 hook.enable 判定，这里不重复触发下发。
            return false;
        }
        try {
            return !actual.startsWith(resolveHookPrefix(mediaServerItem) + "/");
        } catch (RuntimeException invalidPrefix) {
            // 前缀本身不合法时交给下发流程按既有方式报错，这里不额外判漂移。
            return false;
        }
    }

    private void setZLMConfigLocked(VideoMediaServerResultDTO mediaServerItem, boolean restart) {
        log.info("[媒体服务节点] 正在设置 ：{} -> {}:{}",
                mediaServerItem.getMediaIdentification(), mediaServerItem.getHost(), mediaServerItem.getHttpPort());

        String mediaIdentification = requireText(
                mediaServerItem.getMediaIdentification(), "mediaIdentification");
        String hookToken = hookTokenService.deriveToken(
                mediaServerItem.getSecret(), mediaIdentification);
        Long tenantId = ContextUtil.getTenantId();
        Long createdOrgId = mediaServerItem.getCreatedOrgId();
        if (tenantId == null || tenantId <= 0L) {
            throw new IllegalStateException("ZLM Hook credential tenant context is incomplete");
        }
        hookCredentialManager.putPending(
                mediaIdentification, tenantId, createdOrgId, hookToken);

        // Hook 回调 URL 前缀：优先用 DB 里 per-ZLM 的 hookHost，否则用 Nacos 全局
        // media.hook-domain-prefix。地址填哪里不受限制，只要是形态合法的 http(s) URL。
        // 集群场景下若某个 ZLM 需要回调到不同的平台 Gateway，
        // 可以在"流媒体管理"页面给该 ZLM 单独填 hookHost，不填走全局。
        String hookHostFromDb = mediaServerItem.getHookHost();
        if (cn.hutool.core.util.StrUtil.isNotBlank(hookHostFromDb) && !isValidHookPrefix(hookHostFromDb)) {
            log.warn("[媒体服务节点] DB hookHost 不满足安全 Hook URL 约束，使用全局 Hook 前缀");
        }
        String hookPrefix = resolveHookPrefix(mediaServerItem);
        log.info("[媒体服务节点] Hook 前缀: mediaIdentification={}, prefix={}",
                mediaServerItem.getMediaIdentification(), hookPrefix);

        Map<String, Object> param = new HashMap<>();
        // -profile:v Baseline
        param.put("api.secret", mediaServerItem.getSecret());
        if (mediaServerItem.getRtspPort() != 0) {
            param.put("ffmpeg.snap", "%s -rtsp_transport tcp -i %s -y -f mjpeg -frames:v 1 %s");
        }
        param.put("hook.enable", "1");
        param.put("hook.on_flow_report", "");
        param.put("hook.on_play", hookUrl(hookPrefix, "on_play", hookToken));
        param.put("hook.on_http_access", "");
        param.put("hook.on_publish", hookUrl(hookPrefix, "on_publish", hookToken));
        param.put("hook.on_record_ts", "");
        param.put("hook.on_rtsp_auth", "");
        param.put("hook.on_rtsp_realm", "");
        param.put("hook.on_server_started", hookUrl(hookPrefix, "on_server_started", hookToken));
        param.put("hook.on_shell_login", "");
        param.put("hook.on_stream_changed", hookUrl(hookPrefix, "on_stream_changed", hookToken));
        param.put("hook.on_stream_none_reader", hookUrl(hookPrefix, "on_stream_none_reader", hookToken));
        param.put("hook.on_stream_not_found", hookUrl(hookPrefix, "on_stream_not_found", hookToken));
        param.put("hook.on_server_keepalive", hookUrl(hookPrefix, "on_server_keepalive", hookToken));
        param.put("hook.on_send_rtp_stopped", hookUrl(hookPrefix, "on_send_rtp_stopped", hookToken));
        param.put("hook.on_rtp_server_timeout", hookUrl(hookPrefix, "on_rtp_server_timeout", hookToken));
        param.put("hook.on_record_mp4", hookUrl(hookPrefix, "on_record_mp4", hookToken));
        param.put("hook.timeoutSec", "30");
        param.put("hook.alive_interval", mediaServerItem.getHookAliveInterval());
        // 推流断开后可以在超时时间内重新连接上继续推流，这样播放器会接着播放。
        // 置0关闭此特性(推流断开会导致立即断开播放器)
        // 此参数不应大于播放器超时时间
        // 优化此消息以更快的收到流注销事件
        param.put("protocol.continue_push_ms", "3000");
        // 最多等待未初始化的Track时间，单位毫秒，超时之后会忽略未初始化的Track, 设置此选项优化那些音频错误的不规范流，
        // 等zlm支持给每个rtpServer设置关闭音频的时候可以不设置此选项
        if (mediaServerItem.getRtpEnable() && !ObjectUtils.isEmpty(mediaServerItem.getRtpPortRange())) {
            param.put("rtp_proxy.port_range", mediaServerItem.getRtpPortRange().replace(",", "-"));
        } else {
            param.put("rtp_proxy.port", mediaServerItem.getRtpProxyPort());
        }

        if (!ObjectUtils.isEmpty(mediaServerItem.getRecordPath())) {
            File recordPathFile = new File(mediaServerItem.getRecordPath());
            param.put("protocol.mp4_save_path", recordPathFile.getParentFile().getPath());
            param.put("protocol.downloadRoot", recordPathFile.getParentFile().getPath());
            param.put("record.appName", recordPathFile.getName());
        }

        MediaApiResult setConfigResult = zlmRestClient.postForm(toEntity(mediaServerItem), "setServerConfig", param);

        if (setConfigResult != null && setConfigResult.isSuccess()) {
            if (!hookCredentialManager.activate(
                    mediaIdentification, tenantId, createdOrgId, hookToken)) {
                log.warn("[媒体服务节点] Hook 配置已下发但凭据激活失败，保持 fail-closed: mediaIdentification={}",
                        mediaIdentification);
                return;
            }
            if (restart) {
                log.info("[媒体服务节点] 设置成功,开始重启以保证配置生效 {} -> {}:{}",
                        mediaServerItem.getMediaIdentification(), mediaServerItem.getHost(), mediaServerItem.getHttpPort());
                zlmRestClient.get(toEntity(mediaServerItem), "restartServer", null);
            } else {
                log.info("[媒体服务节点] 设置成功 {} -> {}:{}",
                        mediaServerItem.getMediaIdentification(), mediaServerItem.getHost(), mediaServerItem.getHttpPort());
            }
        } else {
            log.info("[媒体服务节点] 设置媒体服务节点失败 {} -> {}:{}",
                    mediaServerItem.getMediaIdentification(), mediaServerItem.getHost(), mediaServerItem.getHttpPort());
        }
    }

    private static boolean sameCredentialSnapshot(VideoMediaServerResultDTO snapshot,
                                                  VideoMediaServerResultDTO current) {
        return snapshot != null && current != null
                && Objects.equals(snapshot.getMediaIdentification(), current.getMediaIdentification())
                && Objects.equals(snapshot.getSecret(), current.getSecret())
                && Objects.equals(snapshot.getType(), current.getType());
    }

    private boolean needsHookCredentialRefresh(VideoMediaServerResultDTO server) {
        String mediaIdentification = requireText(
                server.getMediaIdentification(), "mediaIdentification");
        String expectedToken = hookTokenService.deriveToken(
                server.getSecret(), mediaIdentification);
        Long tenantId = ContextUtil.getTenantId();
        Long createdOrgId = server.getCreatedOrgId();
        if (tenantId == null || tenantId <= 0L) {
            throw new IllegalStateException("ZLM Hook credential tenant context is incomplete");
        }
        ZlmHookCredentialCacheVO current = hookCredentialManager.get(mediaIdentification);
        return current == null
                || current.getStatus() != ZlmHookCredentialStatus.ACTIVE
                || !Objects.equals(mediaIdentification, current.getMediaIdentification())
                || !Objects.equals(tenantId, current.getTenantId())
                || !hookTokenService.matchesVerifier(
                current.getHookTokenVerifier(), expectedToken);
    }

    private static String hookUrl(String hookPrefix, String hookName, String hookToken) {
        return normalizeHookPrefix(hookPrefix) + "/" + hookName + "?hookToken=" + hookToken;
    }

    private static boolean isValidHookPrefix(String value) {
        try {
            validateHookPrefix(value);
            return true;
        } catch (RuntimeException invalidPrefix) {
            return false;
        }
    }

    private static String normalizeHookPrefix(String value) {
        validateHookPrefix(value);
        String normalized = value;
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    /**
     * Hook 前缀只校验 URL 形态，不限制部署位置：公网域名、内网 IP、loopback 一律接受，
     * http 与 https 一视同仁。明文回调会把 hookToken 暴露在链路上，用不用由部署方自己权衡。
     *
     * <p>仍然拒绝的是拼不出合法回调地址的形态——{@link #hookUrl} 会在前缀后面接
     * {@code /<hookType>?hookToken=...}，前缀自带 query 或 fragment 会拼出坏 URL，
     * user-info 则会把凭据写进 hook 地址本身。
     */
    private static void validateHookPrefix(String value) {
        String prefix = requireText(value, "hookPrefix");
        final URI uri;
        try {
            uri = new URI(prefix);
        } catch (URISyntaxException invalidUri) {
            throw new IllegalArgumentException("hookPrefix must be a valid HTTP(S) URI");
        }
        String scheme = uri.getScheme();
        int port = uri.getPort();
        if (!("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                || uri.getHost() == null || uri.getQuery() != null || uri.getFragment() != null
                || uri.getUserInfo() != null || port == 0 || port > 65_535) {
            throw new IllegalArgumentException(
                    "hookPrefix must be an absolute HTTP(S) URI without user-info, query, or fragment");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    /**
     * 采集流媒体性能指标并更新数据库。
     *
     * <p>通过 {@link MediaNodeServiceFactory} 自动路由到 ZLM/ABL 对应的实现。
     *
     * <p>采集失败不改在线状态：本轮探测已经证明节点可达，指标拿不到只是这一项缺数据，
     * 上下线由下一轮完整探测定性，避免单次抖动误判离线。
     *
     * @param mediaServerItem 流媒体服务器信息
     */
    private void collectAndUpdateMetrics(VideoMediaServerResultDTO mediaServerItem) {
        try {
            VideoMediaServer entity = toEntity(mediaServerItem);
            VideoMediaServerMetricsResultVO metrics = mediaNodeServiceFactory
                    .getService(entity)
                    .getServerMetrics(entity);

            videoMediaServerService.updateServerMetrics(
                    mediaServerItem.getMediaIdentification(),
                    metrics.getCpuUsage(),
                    metrics.getMemoryUsage(),
                    metrics.getCurrentStreams(),
                    metrics.getNetworkInSpeed(),
                    metrics.getNetworkOutSpeed());
        } catch (Exception e) {
            log.warn("[ZLM-指标采集] 采集失败: mediaId={}, error={}",
                    mediaServerItem.getMediaIdentification(), e.getMessage());
        }
    }

    /**
     * 将 DTO 转换为 VideoMediaServer（仅设置 REST 客户端所需字段）
     */
    private VideoMediaServer toEntity(VideoMediaServerResultDTO dto) {
        VideoMediaServer entity = new VideoMediaServer();
        entity.setHost(dto.getHost());
        entity.setHttpPort(dto.getHttpPort());
        entity.setSecret(dto.getSecret());
        entity.setType(dto.getType());
        return entity;
    }

}
