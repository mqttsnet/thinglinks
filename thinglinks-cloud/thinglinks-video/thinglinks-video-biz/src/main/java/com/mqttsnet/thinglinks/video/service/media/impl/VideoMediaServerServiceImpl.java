package com.mqttsnet.thinglinks.video.service.media.impl;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Comparator;
import java.util.Optional;
import java.util.stream.Stream;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.mqttsnet.basic.base.service.impl.SuperServiceImpl;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.basic.database.mybatis.conditions.query.LbQueryWrap;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.video.constants.VideoDeviceDefaults;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.event.MediaServerChangeEvent;
import com.mqttsnet.thinglinks.video.enumeration.media.VideoMediaServerTypeEnum;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.manager.media.VideoMediaServerManager;
import com.mqttsnet.thinglinks.video.manager.hook.ZlmHookCredentialManager;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.service.anytenant.ZlmMediaServerOpenAnyTenantService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookTokenService;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookCredentialLifecycleService;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookMediaIdentityValidator;
import com.mqttsnet.thinglinks.video.vo.result.media.VideoMediaServerMetricsResultVO;
import com.mqttsnet.thinglinks.video.vo.query.media.VideoMediaServerPageQuery;
import com.mqttsnet.thinglinks.video.vo.result.media.VideoMediaServerResultVO;
import com.mqttsnet.thinglinks.video.vo.save.media.VideoMediaServerSaveVO;
import com.mqttsnet.thinglinks.video.vo.update.media.VideoMediaServerUpdateVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * <p>
 * 业务实现类
 * 流媒体服务器信息表
 * </p>
 *
 * @author mqttsnet
 * @date 2024-07-03 17:56:38
 * @create [2024-07-03 17:56:38] [mqttsnet]
 */
@DS(DsConstant.BASE_TENANT)
@Slf4j
@RequiredArgsConstructor
@Service
public class VideoMediaServerServiceImpl extends SuperServiceImpl<VideoMediaServerManager, Long, VideoMediaServer> implements VideoMediaServerService {


    private final ZlmMediaServerOpenAnyTenantService zlmMediaServerOpenAnyTenantService;
    private final MediaNodeServiceFactory mediaNodeServiceFactory;
    private final ZlmHookCredentialManager hookCredentialManager;
    private final ZlmHookTokenService hookTokenService;
    private final ZlmHookCredentialLifecycleService hookCredentialLifecycleService;
    private final ApplicationEventPublisher eventPublisher;

    /** {@code is_default} 的取值，与 {@code video_sip_config.is_default} 一致。 */
    private static final int DEFAULT_FLAG_YES = 1;
    private static final int DEFAULT_FLAG_NO = 0;

    /**
     * 判离线的附加条件：这么久没有任何存活证据。
     *
     * <p>{@code last_alive_time} 由 hook 到达和探测成功共同刷新，是两路独立的存活信号；
     * 只有两路都停了才认定节点真的没了。这样任何一个实例「我这边探测不通」都无法单方面
     * 把节点打成离线——多实例（甚至多套环境）共用一张表时，谁网络不通谁就把别人正在用的
     * 节点写离线，表现为状态来回抖。
     *
     * <p>时间比较刻意放在库里做（{@code NOW()}）：{@code last_alive_time} 是别的实例用它自己的
     * 钟写的，拿本地钟去比正好踩中这个特性要解决的问题。<b>注意这是 MySQL 方言。</b>
     */
    private static final String ALIVE_STALE_CONDITION =
            "(last_alive_time IS NULL OR last_alive_time < DATE_SUB(NOW(), INTERVAL {0} SECOND))";

    /**
     * 保存流媒体服务器信息
     *
     * @param saveVO 保存参数
     * @return {@link VideoMediaServerSaveVO} 实体
     */
    @Override
    public VideoMediaServerSaveVO saveMediaServer(VideoMediaServerSaveVO saveVO) {
        // 校验参数准确性
        checkSaveVO(saveVO);

        // 校验连接是否有效并更新 saveVO
        VideoMediaServerResultDTO checkMediaServerConfig = validateAndUpdateMediaServerConfig(saveVO.getHost(), saveVO.getHttpPort(), saveVO.getSecret());
        // 合并 saveVO 和 checkMediaServerConfig
        saveVO = mergeSaveVOAndConfig(saveVO, checkMediaServerConfig);

        // 构建实体
        VideoMediaServer entity = buildSaveVO(saveVO);

        long tenantId = requirePositiveContext(ContextUtil.getTenantId(), "tenantId");
        return hookCredentialLifecycleService.withLock(
                tenantId, entity.getMediaIdentification(), () -> {
                    validateUniqueMediaIdentification(entity.getMediaIdentification(), null);
                    PendingCredential pending = preparePendingCredential(entity);
                    try {
                        if (!superManager.save(entity)) {
                            throw BizException.wrap("流媒体节点保存失败");
                        }
                    } catch (RuntimeException databaseFailure) {
                        compensatePendingCredential(pending, databaseFailure);
                        throw databaseFailure;
                    }
                    return BeanPlusUtil.toBeanIgnoreError(entity, VideoMediaServerSaveVO.class);
                });
    }

    /**
     * 更新流媒体服务器信息
     *
     * @param updateVO 更新参数
     * @return {@link VideoMediaServerUpdateVO} 实体
     */
    @Override
    public VideoMediaServerUpdateVO updateMediaServer(VideoMediaServerUpdateVO updateVO) {
        // 校验参数
        VideoMediaServer existing = checkUpdateVO(updateVO);

        // 校验连接是否有效并更新 updateVO
        VideoMediaServerResultDTO checkMediaServerConfig = validateAndUpdateMediaServerConfig(updateVO.getHost(), updateVO.getHttpPort(), updateVO.getSecret());
        // 合并 updateVO 和 checkMediaServerConfig
        VideoMediaServerUpdateVO mergedUpdate = mergeUpdateVOAndConfig(updateVO, checkMediaServerConfig);

        VideoMediaServer target = builderVideoMediaServerUpdateVO(mergedUpdate);
        target.setCreatedOrgId(existing.getCreatedOrgId());
        long tenantId = requirePositiveContext(ContextUtil.getTenantId(), "tenantId");
        VideoMediaServerUpdateVO updated = hookCredentialLifecycleService.withLocks(
                tenantId,
                List.of(existing.getMediaIdentification(), target.getMediaIdentification()),
                () -> {
                    VideoMediaServer current = superManager.getById(existing.getId());
                    if (!sameCredentialSnapshot(existing, current)) {
                        throw BizException.wrap("流媒体节点已被并发修改，请重试");
                    }
                    target.setCreatedOrgId(current.getCreatedOrgId());
                    validateUniqueMediaIdentification(
                            target.getMediaIdentification(), current.getId());
                    PendingCredential pending = prepareCredentialRotation(current, target);
                    try {
                        if (!superManager.updateById(target)) {
                            throw BizException.wrap("流媒体节点更新失败");
                        }
                    } catch (RuntimeException databaseFailure) {
                        compensatePendingCredential(pending, databaseFailure);
                        throw databaseFailure;
                    }
                    return mergedUpdate;
                });
        // 节点信息改动后必须把配置重新推给 ZLM：Hook 地址、端口、密钥都在这份配置里，
        // 只改库不下发的话，ZLM 会一直按旧配置回调，页面上却显示新值。
        publishMediaServerChanged(target.getMediaIdentification());
        return updated;
    }

    /**
     * 通知下发链路：该节点的配置需要重新推送给 ZLM。
     *
     * <p>走事件而不是直接调用，是因为下发管理器本身依赖本服务，直接注入会形成循环依赖。
     */
    private void publishMediaServerChanged(String mediaIdentification) {
        try {
            VideoMediaServerResultDTO changed = getVideoMediaServerResultDTO(mediaIdentification);
            if (changed == null) {
                return;
            }
            MediaServerChangeEvent event = new MediaServerChangeEvent(this);
            event.setMediaServerItemList(List.of(changed));
            eventPublisher.publishEvent(event);
        } catch (Exception notifyFailure) {
            // 下发是尽力而为：编辑已经落库成功，不能因为推送失败把用户的修改回滚掉。
            log.warn("[流媒体节点] 配置变更通知发布失败: mediaIdentification={}, error={}",
                    mediaIdentification, notifyFailure.getMessage());
        }
    }

    /**
     * 校验并更新流媒体服务器配置
     *
     * @param ip       服务器IP
     * @param httpPort HTTP端口
     * @param secret   密钥
     * @return {@link VideoMediaServerResultDTO}
     */
    private VideoMediaServerResultDTO validateAndUpdateMediaServerConfig(String ip, Integer httpPort, String secret) {
        VideoMediaServerResultDTO checkMediaServerConfig = zlmMediaServerOpenAnyTenantService.checkMediaServerConfig(ip, httpPort, secret);

        if (Objects.isNull(checkMediaServerConfig)) {
            throw BizException.wrap("多媒体服务器认证失败，请检查通信是否正常!");
        }
        // 校验流媒体服务标识合法性
        validateMediaIdentifier(checkMediaServerConfig.getMediaIdentification());

        return checkMediaServerConfig;
    }

    @Override
    public Boolean deleteMediaServer(Long id) {
        ArgumentAssert.notNull(id, "Media Server ID cannot be null");
        VideoMediaServer existing = superManager.getById(id);
        ArgumentAssert.notNull(existing, "Media Server cannot be null");
        long tenantId = requirePositiveContext(ContextUtil.getTenantId(), "tenantId");
        return hookCredentialLifecycleService.withLock(
                tenantId, existing.getMediaIdentification(), () -> {
                    VideoMediaServer current = superManager.getById(id);
                    if (!sameCredentialSnapshot(existing, current)) {
                        throw BizException.wrap("流媒体节点已被并发修改，请重试");
                    }
                    if (isZlm(current)) {
                        revokeExactCredential(current);
                    }
                    if (!superManager.removeById(id)) {
                        throw BizException.wrap("流媒体节点删除失败");
                    }
                    return true;
                });
    }

    @Override
    public VideoMediaServerResultVO getMediaServerDetails(Long id) {
        ArgumentAssert.notNull(id, "Media Server ID cannot be null");
        VideoMediaServer videoMediaServer = superManager.getById(id);
        ArgumentAssert.notNull(videoMediaServer, "Media Server cannot be null");
        return BeanPlusUtil.toBeanIgnoreError(videoMediaServer, VideoMediaServerResultVO.class);
    }

    @Override
    public VideoMediaServerResultVO getOneByMediaIdentification(String mediaIdentification) {
        return BeanPlusUtil.toBeanIgnoreError(superManager.getOneByMediaIdentification(mediaIdentification), VideoMediaServerResultVO.class);
    }

    @Override
    public VideoMediaServerResultDTO getVideoMediaServerResultDTO(String mediaIdentification) {
        return BeanPlusUtil.toBeanIgnoreError(superManager.getOneByMediaIdentification(mediaIdentification), VideoMediaServerResultDTO.class);
    }


    @Override
    public List<VideoMediaServerResultDTO> getVideoMediaServerResultDTOList(VideoMediaServerPageQuery query) {
        List<VideoMediaServer> mediaServerList = superManager.getVideoMediaServerList(query);
        return BeanPlusUtil.toBeanList(mediaServerList, VideoMediaServerResultDTO.class);
    }

    @Override
    public void setDefault(Long id) {
        ArgumentAssert.notNull(id, "节点ID不能为空");
        VideoMediaServer target = superManager.getById(id);
        ArgumentAssert.notNull(target, "流媒体节点不存在");

        // 取消旧默认用一条 UPDATE，不逐条 updateById：历史数据或并发写入下旧默认可能不止一条，
        // 逐条读改写既多打 N 次库，也会在读和写之间留窗口。
        UpdateWrapper<VideoMediaServer> clearOld = new UpdateWrapper<>();
        clearOld.lambda()
                .eq(VideoMediaServer::getIsDefault, DEFAULT_FLAG_YES)
                .ne(VideoMediaServer::getId, id)
                .set(VideoMediaServer::getIsDefault, DEFAULT_FLAG_NO);
        superManager.update(clearOld);

        UpdateWrapper<VideoMediaServer> markNew = new UpdateWrapper<>();
        markNew.lambda()
                .eq(VideoMediaServer::getId, id)
                .set(VideoMediaServer::getIsDefault, DEFAULT_FLAG_YES);
        superManager.update(markNew);
        log.info("流媒体默认节点已切换: id={}, mediaIdentification={}", id, target.getMediaIdentification());
    }

    @Override
    public Optional<VideoMediaServerResultDTO> pickDefaultForBinding() {
        return mostRecentlyAlive(defaultNodes());
    }

    @Override
    public String resolveBindingMediaIdentification() {
        try {
            return pickDefaultForBinding()
                    .map(VideoMediaServerResultDTO::getMediaIdentification)
                    .orElse(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO);
        } catch (RuntimeException lookupFailure) {
            log.warn("[选节点] 选取默认节点失败，按 auto 处理: errorType={}",
                    lookupFailure.getClass().getSimpleName());
            return VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO;
        }
    }

    @Override
    public VideoMediaServerResultDTO resolveForStreaming(String mediaIdentification) {
        if (VideoDeviceDefaults.isAutoMediaIdentification(mediaIdentification)) {
            return pickUsable().orElseThrow(() -> BizException.wrap("无可用的流媒体服务器"));
        }
        VideoMediaServerResultDTO bound = getVideoMediaServerResultDTO(mediaIdentification);
        if (bound == null) {
            throw BizException.wrap("指定的流媒体服务器不存在: " + mediaIdentification);
        }
        if (!bound.isOffline()) {
            return bound;
        }
        // 设备上记的节点多数是注册时自动挑的，不是人工钉死的。它真的挂了就换一台，
        // 而不是让这台设备从此点不了流。
        VideoMediaServerResultDTO fallback = pickUsable()
                .orElseThrow(() -> BizException.wrap("流媒体服务器离线: " + mediaIdentification));
        log.warn("[选节点] 绑定节点不可用，改用可用节点: bound={}, fallback={}",
                mediaIdentification, fallback.getMediaIdentification());
        return fallback;
    }

    /** 默认节点优先；一个可用的默认节点都没有时，退回全部节点。 */
    private Optional<VideoMediaServerResultDTO> pickUsable() {
        Optional<VideoMediaServerResultDTO> fromDefaults = mostRecentlyAlive(defaultNodes());
        if (fromDefaults.isPresent()) {
            return fromDefaults;
        }
        return mostRecentlyAlive(allNodes().stream());
    }

    private Stream<VideoMediaServerResultDTO> defaultNodes() {
        return allNodes().stream()
                .filter(node -> Objects.equals(DEFAULT_FLAG_YES, node.getIsDefault()));
    }

    private List<VideoMediaServerResultDTO> allNodes() {
        return getVideoMediaServerResultDTOList(new VideoMediaServerPageQuery());
    }

    /**
     * 候选里挑心跳最近的一台。
     *
     * <p>用 {@code lastAliveTime} 排序而不是在线状态：在线状态是异步刷新的快照，多个节点同时
     * 显示在线时它区分不出谁更活；存活时间是 hook 到达和探测成功共同刷出来的连续量，
     * 越新代表这台越可能立刻就能收流。{@code lastAliveTime} 为空的排在最后。
     */
    private static Optional<VideoMediaServerResultDTO> mostRecentlyAlive(
            Stream<VideoMediaServerResultDTO> candidates) {
        return candidates
                .filter(node -> !node.isOffline())
                .max(Comparator.comparing(VideoMediaServerResultDTO::getLastAliveTime,
                        Comparator.nullsFirst(Comparator.naturalOrder())));
    }

    @Override
    public boolean serverOnline(VideoMediaServerResultDTO mediaServer) {
        validateMediaServer(mediaServer);
        return updateServerStatus(mediaServer.getMediaIdentification(),
                mediaServer.getOnlineStatus(),
                mediaServer.getHookAliveInterval());

    }

    @Override
    public boolean serverOffline(VideoMediaServerResultDTO mediaServer) {
        validateMediaServer(mediaServer);
        return updateServerStatus(mediaServer.getMediaIdentification(),
                mediaServer.getOnlineStatus(),
                null,
                mediaServer.aliveGraceSeconds());
    }

    @Override
    public void touchAliveTime(String mediaIdentification) {
        ArgumentAssert.notBlank(mediaIdentification, "媒体标识不能为空");
        UpdateWrapper<VideoMediaServer> updateWrapper = new UpdateWrapper<>();
        updateWrapper.lambda()
                .eq(VideoMediaServer::getMediaIdentification, mediaIdentification)
                .set(VideoMediaServer::getLastAliveTime, LocalDateTime.now());
        superManager.update(updateWrapper);
    }

    private void validateMediaServer(VideoMediaServerResultDTO mediaServer) {
        ArgumentAssert.notNull(mediaServer, "媒体服务器参数不能为空");
        ArgumentAssert.notBlank(mediaServer.getMediaIdentification(), "媒体标识不能为空");
    }


    /**
     * 更新媒体服务器状态
     *
     * @param mediaIdentification 媒体标识
     * @param onlineStatus        在线状态
     * @param hookInterval        心跳间隔
     */
    /**
     * 更新媒体节点在线状态。
     *
     * <p>用单条条件更新而不是「先读、再比、后写」：后者在读和写之间留了窗口，
     * 而心跳与缓存刷新是两个独立的定时任务、跑的是同一套探测逻辑，会并发进来。
     * 各自基于同一份旧快照决策，写入互相覆盖，状态就会在 true/false 之间抖动——
     * 表现为播放间歇性报「流媒体服务器离线」。
     *
     * <p>WHERE 里带上「当前值不等于目标值」，因此重复调用天然幂等：
     * 影响 0 行说明已经是目标状态，不是失败。
     *
     * @param mediaIdentification 媒体节点标识
     * @param onlineStatus        目标在线状态
     * @param hookInterval        心跳间隔，为空则不更新该列
     * @param aliveGraceSeconds   非空时附加「最近没有存活证据」条件，见 {@link #ALIVE_STALE_CONDITION}
     * @return true 表示本次调用真的改了状态；false 表示已经是目标状态（重复调用，不是失败）
     */
    private boolean updateServerStatus(String mediaIdentification, Boolean onlineStatus,
                                       Integer hookInterval, Integer aliveGraceSeconds) {
        ArgumentAssert.notNull(onlineStatus, "onlineStatus不能为空");
        UpdateWrapper<VideoMediaServer> updateWrapper = new UpdateWrapper<>();
        LambdaUpdateWrapper<VideoMediaServer> conditions = updateWrapper.lambda();
        conditions.eq(VideoMediaServer::getMediaIdentification, mediaIdentification)
                .and(w -> w.ne(VideoMediaServer::getOnlineStatus, onlineStatus)
                        .or().isNull(VideoMediaServer::getOnlineStatus))
                .set(VideoMediaServer::getOnlineStatus, onlineStatus)
                .set(hookInterval != null, VideoMediaServer::getHookAliveInterval, hookInterval);
        if (aliveGraceSeconds != null) {
            conditions.apply(ALIVE_STALE_CONDITION, aliveGraceSeconds);
        }

        if (!superManager.update(updateWrapper)) {
            return false;
        }
        log.info("{}:媒体服务器状态更新为 {}", mediaIdentification, onlineStatus ? "在线" : "离线");
        return true;
    }

    private boolean updateServerStatus(String mediaIdentification, Boolean onlineStatus, Integer hookInterval) {
        return updateServerStatus(mediaIdentification, onlineStatus, hookInterval, null);
    }


    @Override
    public void updateServerMetrics(String mediaIdentification,
                                    BigDecimal cpuUsage,
                                    BigDecimal memoryUsage,
                                    Integer currentStreams,
                                    Long networkInSpeed,
                                    Long networkOutSpeed) {
        VideoMediaServer existServer = superManager.getOneByMediaIdentification(mediaIdentification);
        if (existServer == null) {
            log.warn("[更新指标] 媒体服务器不存在: {}", mediaIdentification);
            return;
        }

        UpdateWrapper<VideoMediaServer> updateWrapper = new UpdateWrapper<>();
        updateWrapper.lambda()
                .eq(VideoMediaServer::getMediaIdentification, mediaIdentification)
                .set(VideoMediaServer::getCpuUsage, cpuUsage)
                .set(VideoMediaServer::getMemoryUsage, memoryUsage)
                .set(VideoMediaServer::getCurrentStreams, currentStreams)
                .set(VideoMediaServer::getNetworkInSpeed, networkInSpeed)
                .set(VideoMediaServer::getNetworkOutSpeed, networkOutSpeed)
                .set(VideoMediaServer::getLastAliveTime, LocalDateTime.now());
        superManager.update(updateWrapper);
        log.debug("[更新指标] mediaId={}, cpu={}%, mem={}%, streams={}, in={}, out={}",
                mediaIdentification, cpuUsage, memoryUsage, currentStreams, networkInSpeed, networkOutSpeed);
    }

    @Override
    public VideoMediaServerMetricsResultVO getRealTimeMetrics(Long id) {
        VideoMediaServer server = superManager.getById(id);
        if (server == null) {
            return VideoMediaServerMetricsResultVO.builder()
                    .currentStreams(0).networkInSpeed(0L).networkOutSpeed(0L).build();
        }
        return mediaNodeServiceFactory.getService(server).getServerMetrics(server);
    }

    @Override
    public boolean testConnection(String host, Integer httpPort, String secret) {
        try {
            zlmMediaServerOpenAnyTenantService.checkMediaServerConfig(host, httpPort, secret);
            return true;
        } catch (Exception e) {
            log.warn("[测试连接] 连接失败: host={}, httpPort={}, error={}", host, httpPort, e.getMessage());
            return false;
        }
    }

    /**
     * 构建更新参数
     *
     * @param updateVO 更新参数
     * @return {@link VideoMediaServer} 实体
     */
    private VideoMediaServer builderVideoMediaServerUpdateVO(VideoMediaServerUpdateVO updateVO) {
        return BeanPlusUtil.toBeanIgnoreError(updateVO, VideoMediaServer.class);
    }


    /**
     * 合并 saveVO 和 checkMediaServerConfig
     *
     * @param saveVO                 原始保存参数
     * @param checkMediaServerConfig 校验返回的配置
     * @return 合并后的保存参数
     */
    private VideoMediaServerSaveVO mergeSaveVOAndConfig(VideoMediaServerSaveVO saveVO, VideoMediaServerResultDTO checkMediaServerConfig) {
        VideoMediaServerSaveVO mergedVO = BeanPlusUtil.toBeanIgnoreError(checkMediaServerConfig, VideoMediaServerSaveVO.class);

        Optional.ofNullable(saveVO.getAppId()).ifPresent(mergedVO::setAppId);
        Optional.ofNullable(saveVO.getHost()).ifPresent(mergedVO::setHost);
        Optional.ofNullable(saveVO.getHookHost()).ifPresent(mergedVO::setHookHost);
        Optional.ofNullable(saveVO.getSdpHost()).filter(StrUtil::isNotBlank).ifPresent(mergedVO::setSdpHost);
        Optional.ofNullable(saveVO.getStreamHost()).filter(StrUtil::isNotBlank).ifPresent(mergedVO::setStreamHost);
        Optional.ofNullable(saveVO.getHttpPort()).ifPresent(mergedVO::setHttpPort);
        Optional.ofNullable(saveVO.getSecret()).ifPresent(mergedVO::setSecret);
        Optional.ofNullable(saveVO.getType()).ifPresent(mergedVO::setType);
        // 缺省开启：ZLM 的 Hook 凭据要靠自动配置下发给节点后才会激活
        mergedVO.setAutoConfig(saveVO.getAutoConfig() == null ? Boolean.TRUE : saveVO.getAutoConfig());
        Optional.ofNullable(saveVO.getRemark()).ifPresent(mergedVO::setRemark);
        Optional.ofNullable(saveVO.getExtendParams()).ifPresent(mergedVO::setExtendParams);
        Optional.ofNullable(saveVO.getName()).ifPresent(mergedVO::setName);

        return mergedVO;
    }


    /**
     * 合并 updateVO 和 checkMediaServerConfig
     *
     * @param updateVO               原始修改参数
     * @param checkMediaServerConfig 校验返回的配置
     * @return 合并后的保存参数
     */
    private VideoMediaServerUpdateVO mergeUpdateVOAndConfig(VideoMediaServerUpdateVO updateVO, VideoMediaServerResultDTO checkMediaServerConfig) {
        VideoMediaServerUpdateVO mergedUpdateVO = BeanPlusUtil.toBeanIgnoreError(checkMediaServerConfig, VideoMediaServerUpdateVO.class);

        mergedUpdateVO.setId(updateVO.getId());
        Optional.ofNullable(updateVO.getAppId()).ifPresent(mergedUpdateVO::setAppId);
        Optional.ofNullable(updateVO.getHost()).ifPresent(mergedUpdateVO::setHost);
        Optional.ofNullable(updateVO.getHookHost()).ifPresent(mergedUpdateVO::setHookHost);
        Optional.ofNullable(updateVO.getSdpHost()).filter(StrUtil::isNotBlank).ifPresent(mergedUpdateVO::setSdpHost);
        Optional.ofNullable(updateVO.getStreamHost()).filter(StrUtil::isNotBlank).ifPresent(mergedUpdateVO::setStreamHost);
        Optional.ofNullable(updateVO.getHttpPort()).ifPresent(mergedUpdateVO::setHttpPort);
        Optional.ofNullable(updateVO.getSecret()).ifPresent(mergedUpdateVO::setSecret);
        Optional.ofNullable(updateVO.getType()).ifPresent(mergedUpdateVO::setType);
        Optional.ofNullable(updateVO.getAutoConfig()).ifPresent(mergedUpdateVO::setAutoConfig);
        Optional.ofNullable(updateVO.getRemark()).ifPresent(mergedUpdateVO::setRemark);
        Optional.ofNullable(updateVO.getExtendParams()).ifPresent(mergedUpdateVO::setExtendParams);
        Optional.ofNullable(updateVO.getName()).ifPresent(mergedUpdateVO::setName);

        return mergedUpdateVO;
    }

    /**
     * 校验保存参数
     *
     * @param saveVO 保存参数
     */
    private void checkSaveVO(VideoMediaServerSaveVO saveVO) {
        ArgumentAssert.notBlank(saveVO.getAppId(), "应用ID不能为空");
        ArgumentAssert.notBlank(saveVO.getName(), "名称不能为空");
        ArgumentAssert.notBlank(saveVO.getType(), "类型不能为空");
        ArgumentAssert.notBlank(saveVO.getHost(), "服务器地址不能为空");
        ArgumentAssert.notNull(saveVO.getHttpPort(), "HTTP端口不能为空");
        ArgumentAssert.notNull(saveVO.getSecret(), "鉴权参数不能为空");


        // 校验相同链接是否存在
        validateUniqueConnection(saveVO.getHost(), saveVO.getHttpPort(), null);


        Optional<VideoMediaServerTypeEnum> videoMediaServerTypeEnum = VideoMediaServerTypeEnum.fromValue(saveVO.getType());
        if (videoMediaServerTypeEnum.isEmpty()) {
            throw BizException.wrap("type is not exist");
        }
        requireAutoConfigForZlm(saveVO.getType(), saveVO.getAutoConfig());


    }

    /**
     * ZLM 节点必须开启自动配置。
     *
     * <p>ZLM 的 Hook 回调要带平台按节点派生的凭据，凭据只能由平台连同回调地址一起下发给节点，
     * 下发成功后才会激活。关闭自动配置后心跳不再下发，凭据激活不了，该节点的 Hook 回调都会被拒绝，
     * 表现为点播一直转圈、流上下线收不到。
     *
     * @param type       节点类型
     * @param autoConfig 是否开启自动配置
     */
    private static void requireAutoConfigForZlm(String type, Boolean autoConfig) {
        if (VideoMediaServerTypeEnum.ZLM.getValue().equalsIgnoreCase(type) && Boolean.FALSE.equals(autoConfig)) {
            throw BizException.wrap("ZLM 节点必须开启自动配置：Hook 回调地址与凭据由平台自动下发，关闭后该节点的 Hook 回调都会被拒绝");
        }
    }

    /**
     * 校验更新参数
     *
     * @param updateVO 更新参数
     */
    private VideoMediaServer checkUpdateVO(VideoMediaServerUpdateVO updateVO) {
        ArgumentAssert.notNull(updateVO.getId(), "id不能为空");
        ArgumentAssert.notBlank(updateVO.getAppId(), "应用ID不能为空");
        ArgumentAssert.notBlank(updateVO.getName(), "名称不能为空");
        ArgumentAssert.notBlank(updateVO.getType(), "类型不能为空");
        ArgumentAssert.notBlank(updateVO.getHost(), "服务器地址不能为空");
        ArgumentAssert.notNull(updateVO.getHttpPort(), "HTTP端口不能为空");
        ArgumentAssert.notNull(updateVO.getSecret(), "鉴权参数不能为空");
        requireAutoConfigForZlm(updateVO.getType(), updateVO.getAutoConfig());


        VideoMediaServer videoMediaServer = superManager.getById(updateVO.getId());

        if (null == videoMediaServer) {
            throw BizException.wrap("videoMediaServer is not exist");
        }
        // 校验相同链接是否存在，排除当前记录
        validateUniqueConnection(updateVO.getHost(), updateVO.getHttpPort(), updateVO.getId());
        return videoMediaServer;
    }

    /**
     * 校验媒体唯一标识合法性
     *
     * @param mediaIdentifier 媒体唯一标识
     */
    private void validateMediaIdentifier(String mediaIdentifier) {
        final ZlmHookMediaIdentityValidator.MediaIdentity identity;
        try {
            identity = ZlmHookMediaIdentityValidator.require(mediaIdentifier);
        } catch (IllegalArgumentException invalidIdentity) {
            throw BizException.wrap("媒体唯一标识格式错误，必须为ASCII节点名@正整数租户ID");
        }
        Long tenantId = ContextUtil.getTenantId();
        if (tenantId == null || tenantId <= 0L || identity.tenantId() != tenantId) {
            throw BizException.wrap("您无权操作其他租户资源");
        }
    }


    private void validateUniqueConnection(String ip, Integer httpPort, Long excludeId) {
        LbQueryWrap<VideoMediaServer> wrap = Wraps.lbQ();
        wrap.eq(VideoMediaServer::getHost, ip)
                .eq(VideoMediaServer::getHttpPort, httpPort);
        if (excludeId != null) {
            wrap.ne(VideoMediaServer::getId, excludeId);
        }
        List<VideoMediaServer> list = list(wrap);

        if (CollUtil.isNotEmpty(list)) {
            throw BizException.wrap("This connection already exists, do not add it again");
        }
    }

    /** Must run while holding the target media lifecycle lock. The DB unique key is the backstop. */
    private void validateUniqueMediaIdentification(String mediaIdentification, Long excludeId) {
        VideoMediaServer conflict = superManager
                .getOwnerByMediaIdentification(mediaIdentification);
        if (conflict != null && !Objects.equals(excludeId, conflict.getId())) {
            throw BizException.wrap("媒体唯一标识已被其他流媒体节点使用");
        }
    }

    /**
     * 构建保存参数
     *
     * @param saveVO 保存参数
     * @return {@link VideoMediaServer} 实体
     */
    private VideoMediaServer buildSaveVO(VideoMediaServerSaveVO saveVO) {
        saveVO.setCreatedOrgId(ContextUtil.getCurrentDeptId());
        return BeanPlusUtil.toBeanIgnoreError(saveVO, VideoMediaServer.class);
    }

    private PendingCredential prepareCredentialRotation(VideoMediaServer existing,
                                                        VideoMediaServer target) {
        boolean oldZlm = isZlm(existing);
        boolean newZlm = isZlm(target);
        boolean sameMedia = Objects.equals(
                existing.getMediaIdentification(), target.getMediaIdentification());
        boolean sameSecret = Objects.equals(existing.getSecret(), target.getSecret());
        if (oldZlm && (!newZlm || !sameMedia)) {
            revokeExactCredential(existing);
        }
        if (newZlm && (!oldZlm || !sameMedia || !sameSecret)) {
            return preparePendingCredential(target);
        }
        return null;
    }

    private PendingCredential preparePendingCredential(VideoMediaServer server) {
        if (!isZlm(server)) {
            return null;
        }
        long tenantId = requirePositiveContext(ContextUtil.getTenantId(), "tenantId");
        Long createdOrgId = server.getCreatedOrgId();
        String token = hookTokenService.deriveToken(
                server.getSecret(), server.getMediaIdentification());
        hookCredentialManager.putPending(
                server.getMediaIdentification(), tenantId, createdOrgId, token);
        return new PendingCredential(
                server.getMediaIdentification(), tenantId, createdOrgId, token);
    }

    private void compensatePendingCredential(PendingCredential pending,
                                             RuntimeException databaseFailure) {
        if (pending == null) {
            return;
        }
        try {
            if (!hookCredentialManager.revoke(
                    pending.mediaIdentification(), pending.tenantId(),
                    pending.createdOrgId(), pending.hookToken())) {
                // Exact owner/token no longer matches: a replacement won. Never delete it.
                log.warn("数据库写入失败后的 Hook PENDING 精确补偿未命中，保留 replacement");
            }
        } catch (RuntimeException compensationFailure) {
            databaseFailure.addSuppressed(compensationFailure);
            log.warn("数据库写入失败后的 Hook PENDING 精确补偿异常: errorType={}",
                    compensationFailure.getClass().getSimpleName());
        }
    }

    private void revokeExactCredential(VideoMediaServer server) {
        long tenantId = requirePositiveContext(ContextUtil.getTenantId(), "tenantId");
        Long createdOrgId = server.getCreatedOrgId();
        String token = hookTokenService.deriveToken(
                server.getSecret(), server.getMediaIdentification());
        if (!hookCredentialManager.revoke(
                server.getMediaIdentification(), tenantId, createdOrgId, token)) {
            throw BizException.wrap("ZLM Hook credential owner mismatch");
        }
    }

    private static long requirePositiveContext(Long value, String name) {
        if (value == null || value <= 0L) {
            throw new IllegalStateException(name + " must be positive");
        }
        return value;
    }

    private static boolean isZlm(VideoMediaServer server) {
        return server != null
                && VideoMediaServerTypeEnum.ZLM.getValue().equals(server.getType());
    }

    private static boolean sameCredentialSnapshot(VideoMediaServer left, VideoMediaServer right) {
        return left != null && right != null
                && Objects.equals(left.getId(), right.getId())
                && Objects.equals(left.getMediaIdentification(), right.getMediaIdentification())
                && Objects.equals(left.getSecret(), right.getSecret())
                && Objects.equals(left.getType(), right.getType());
    }

    /** createdOrgId 可为空：没有部门的账号（如内置超管）建的节点就是空归属。 */
    private record PendingCredential(String mediaIdentification,
                                     long tenantId,
                                     Long createdOrgId,
                                     String hookToken) {
    }
}
