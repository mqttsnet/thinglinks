package com.mqttsnet.thinglinks.video.service.device.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.base.service.impl.SuperServiceImpl;
import com.mqttsnet.basic.database.mybatis.conditions.query.QueryWrap;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoChannelConfig;
import com.mqttsnet.thinglinks.video.dto.device.event.ChannelInfoOfflineEvent;
import com.mqttsnet.thinglinks.video.dto.device.event.ChannelInfoOnlineEvent;
import com.mqttsnet.thinglinks.video.dto.device.event.ChannelInfoUpdatedEvent;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.entity.device.VideoDevice;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.manager.device.CatalogSyncManager;
import com.mqttsnet.thinglinks.video.manager.device.VideoChannelManager;
import com.mqttsnet.thinglinks.video.manager.device.VideoDeviceManager;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.support.VideoWriteTransactionExecutor;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import com.mqttsnet.thinglinks.video.vo.update.device.VideoChannelUpdateVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 业务实现类 - 统一通道表
 *
 * @author mqttsnet
 * @date 2026-03-31
 */
@DS(DsConstant.BASE_TENANT)
@Slf4j
@RequiredArgsConstructor
@Service
public class VideoChannelServiceImpl extends SuperServiceImpl<VideoChannelManager, Long, VideoChannel> implements VideoChannelService {

    private final ApplicationEventPublisher eventPublisher;
    private final CatalogSyncManager catalogSyncManager;
    private final VideoWriteTransactionExecutor videoWriteTransactionExecutor;
    private final VideoDeviceManager videoDeviceManager;

    @Override
    public List<VideoChannelResultVO> listByDeviceIdentification(String deviceIdentification) {
        ArgumentAssert.notBlank(deviceIdentification, "deviceIdentification不能为空");
        List<VideoChannel> channels = superManager.listByDeviceIdentification(deviceIdentification);
        List<VideoChannelResultVO> result = BeanPlusUtil.toBeanList(channels, VideoChannelResultVO.class);
        enrichAccessProtocols(result);
        return result;
    }

    @Override
    public VideoChannelResultVO getByChannelIdentification(String channelIdentification) {
        ArgumentAssert.notBlank(channelIdentification, "channelIdentification不能为空");
        VideoChannel channel = superManager.getOneByChannelIdentification(channelIdentification);
        if (channel == null) {
            return null;
        }
        VideoChannelResultVO result = BeanPlusUtil.toBeanIgnoreError(channel, VideoChannelResultVO.class);
        enrichAccessProtocols(Collections.singletonList(result));
        return result;
    }

    @Override
    public void enrichAccessProtocols(List<VideoChannelResultVO> channels) {
        if (CollUtil.isEmpty(channels)) {
            return;
        }
        Set<String> deviceIdentifications = channels.stream()
                .filter(Objects::nonNull)
                .map(VideoChannelResultVO::getDeviceIdentification)
                .filter(StrUtil::isNotBlank)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (deviceIdentifications.isEmpty()) {
            return;
        }

        List<VideoDevice> devices = videoDeviceManager.listByDeviceIdentifications(deviceIdentifications);
        Map<String, String> protocolByDevice = CollUtil.emptyIfNull(devices).stream()
                .filter(Objects::nonNull)
                .filter(device -> StrUtil.isNotBlank(device.getDeviceIdentification()))
                .collect(Collectors.toMap(
                        VideoDevice::getDeviceIdentification,
                        device -> normalizeAccessProtocol(device.getAccessProtocol()),
                        (first, ignored) -> first));

        channels.stream()
                .filter(Objects::nonNull)
                .filter(channel -> StrUtil.isNotBlank(channel.getDeviceIdentification()))
                .forEach(channel -> channel.setAccessProtocol(
                        protocolByDevice.get(channel.getDeviceIdentification())));
    }

    private static String normalizeAccessProtocol(String accessProtocol) {
        return StrUtil.isBlank(accessProtocol)
                ? AccessProtocolEnum.GB28181.getValue()
                : accessProtocol;
    }

    /**
     * SuperController PUT 入口。UI 写与 Catalog full/notify 使用相同的 tenant+device guard，
     * 防止 UI 基于旧 channel_config 抹掉刚同步的 Info 节点。
     */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public <UpdateVO> VideoChannel updateById(UpdateVO updateVO) {
        if (!(updateVO instanceof VideoChannelUpdateVO channelUpdateVO)) {
            throw BizException.wrap("视频通道更新仅支持 VideoChannelUpdateVO");
        }
        ArgumentAssert.notNull(channelUpdateVO.getId(), "通道id不能为空");
        VideoChannel current = superManager.getById(channelUpdateVO.getId());
        if (current == null) {
            throw BizException.wrap("视频通道不存在: id=" + channelUpdateVO.getId());
        }
        String deviceIdentification = current.getDeviceIdentification();
        return catalogSyncManager.withDeviceGuard(deviceIdentification,
                () -> videoWriteTransactionExecutor.required(
                        () -> doUiUpdate(channelUpdateVO, deviceIdentification)));
    }

    private VideoChannel doUiUpdate(VideoChannelUpdateVO updateVO, String guardedDeviceIdentification) {
        VideoChannel fresh = superManager.getById(updateVO.getId());
        if (fresh == null) {
            throw BizException.wrap("视频通道不存在: id=" + updateVO.getId());
        }
        if (!Objects.equals(guardedDeviceIdentification, fresh.getDeviceIdentification())) {
            throw BizException.wrap("通道所属设备已变化，拒绝更新: id=" + updateVO.getId());
        }
        assertChannelIdentityUnchanged(updateVO, fresh);

        VideoChannel entity = BeanPlusUtil.toBeanIgnoreError(updateVO, VideoChannel.class);
        entity.setId(fresh.getId());
        // 两个标识共同定义 guard 身份，不允许进入 UPDATE SET 子句。
        entity.setDeviceIdentification(null);
        entity.setChannelIdentification(null);

        if (updateVO.getChannelConfig() == null) {
            // UI 未提交 channelConfig 时保持整列不变。
            entity.setChannelConfig(null);
        } else {
            VideoChannelConfig merged = fresh.getChannelConfig() == null
                    ? new VideoChannelConfig()
                    : fresh.getChannelConfig().toBuilder().build();
            // UI 只拥有 pullMode；即使显式传 null 也表示清空。Info 与未来业务字段保留 fresh 值。
            merged.setPullMode(updateVO.getChannelConfig().getPullMode());
            entity.setChannelConfig(merged);
        }

        if (!superManager.updateById(entity)) {
            throw BizException.wrap("视频通道更新失败: channelIdentification=" + fresh.getChannelIdentification());
        }

        VideoChannel eventSnapshot = new VideoChannel()
                .setDeviceIdentification(fresh.getDeviceIdentification())
                .setChannelIdentification(fresh.getChannelIdentification())
                .setOnlineStatus(updateVO.getOnlineStatus() != null
                        ? updateVO.getOnlineStatus()
                        : fresh.getOnlineStatus());
        publishChannelChangeEvent(eventSnapshot, fresh.getOnlineStatus(), updateVO.getOnlineStatus() != null);
        // UPDATE SET 不包含两个身份列，但通用 Controller 的响应仍须保留完整身份。
        VideoChannel result = BeanPlusUtil.toBeanIgnoreError(entity, VideoChannel.class);
        result.setId(fresh.getId());
        result.setDeviceIdentification(fresh.getDeviceIdentification());
        result.setChannelIdentification(fresh.getChannelIdentification());
        return result;
    }

    private void assertChannelIdentityUnchanged(VideoChannelUpdateVO updateVO, VideoChannel fresh) {
        if (StrUtil.isNotBlank(updateVO.getDeviceIdentification())
                && !updateVO.getDeviceIdentification().equals(fresh.getDeviceIdentification())) {
            throw BizException.wrap("不允许修改通道所属设备: " + updateVO.getDeviceIdentification());
        }
        if (StrUtil.isNotBlank(updateVO.getChannelIdentification())
                && !updateVO.getChannelIdentification().equals(fresh.getChannelIdentification())) {
            throw BizException.wrap("不允许修改通道标识: " + updateVO.getChannelIdentification());
        }
    }

    @Transactional(rollbackFor = Exception.class)
    @Override
    public int syncChannels(String deviceIdentification, List<VideoChannel> channels) {
        ArgumentAssert.notBlank(deviceIdentification, "deviceIdentification不能为空");
        if (CollUtil.isEmpty(channels)) {
            return 0;
        }
        int count = 0;
        for (VideoChannel incoming : channels) {
            incoming.setDeviceIdentification(deviceIdentification);
            VideoChannel existing = superManager.getOneByDeviceAndChannel(
                    deviceIdentification, incoming.getChannelIdentification());
            boolean statusProvided = incoming.getOnlineStatus() != null;
            Boolean previousStatus = existing == null ? null : existing.getOnlineStatus();
            if (existing != null) {
                incoming.setId(existing.getId());
                // Notify UPDATE 允许缺 Status；缺失表示“不修改”，不能在后续事件分型时把 null 当离线。
                if (incoming.getOnlineStatus() == null) {
                    incoming.setOnlineStatus(existing.getOnlineStatus());
                }
                mergeChannelConfig(existing, incoming);
                if (hasChannelChanges(existing, incoming)) {
                    ensurePersisted(superManager.updateById(incoming), "更新", incoming);
                    publishChannelChangeEvent(incoming, previousStatus, statusProvided);
                }
            } else {
                ensurePersisted(superManager.save(incoming), "新增", incoming);
                publishChannelChangeEvent(incoming, null, statusProvided);
            }
            count++;
        }
        log.info("[通道同步] 设备: {}, 同步通道数: {}", deviceIdentification, count);
        return count;
    }

    /**
     * Catalog 同步 channelConfig 合并策略。
     * <p>
     * 约定：{@link VideoChannelConfig#getInfo()} 节点由 GB28181 Catalog 全权维护，
     * 每次同步以 incoming 为准覆盖；其他顶层字段视为业务自定义配置，合并时从 existing
     * 原样保留，避免 catalog 同步抹掉业务侧写入的设置。
     * <p>未来若 {@link VideoChannelConfig} 新增业务自定义字段，需要在这里同步判断保留，
     * 以保证 catalog 只管自己的那一块。
     */
    private static void mergeChannelConfig(VideoChannel existing, VideoChannel incoming) {
        VideoChannelConfig existingCfg = existing.getChannelConfig();
        if (existingCfg == null) {
            return;
        }
        VideoChannelConfig incomingCfg = incoming.getChannelConfig();
        if (incomingCfg == null) {
            // incoming 没带 config（例如 catalog 没上报 Info），但要保留 existing 的全部内容
            incoming.setChannelConfig(existingCfg);
            return;
        }
        // pullMode 是平台业务设置，Catalog 不拥有；incoming 无论是否带 Info 都必须保留 existing 值。
        incomingCfg.setPullMode(existingCfg.getPullMode());
    }

    /**
     * 仅比较 {@code CatalogChannelParser} 明确拥有的字段。
     * id、审计字段和业务自定义列不参与判定；incoming 为 null 的字段也不视为清空，
     * 与当前 MyBatis NOT_NULL 更新策略保持一致。
     */
    private static boolean hasChannelChanges(VideoChannel existing, VideoChannel incoming) {
        return valueChanged(existing.getChannelNo(), incoming.getChannelNo())
                || valueChanged(existing.getChannelType(), incoming.getChannelType())
                || valueChanged(existing.getChannelName(), incoming.getChannelName())
                || valueChanged(existing.getManufacturer(), incoming.getManufacturer())
                || valueChanged(existing.getModel(), incoming.getModel())
                || valueChanged(existing.getOnlineStatus(), incoming.getOnlineStatus())
                || valueChanged(existing.getHost(), incoming.getHost())
                || valueChanged(existing.getPort(), incoming.getPort())
                || valueChanged(existing.getPassword(), incoming.getPassword())
                || valueChanged(existing.getLongitude(), incoming.getLongitude())
                || valueChanged(existing.getLatitude(), incoming.getLatitude())
                || valueChanged(existing.getFullAddress(), incoming.getFullAddress())
                || valueChanged(existing.getProvinceCode(), incoming.getProvinceCode())
                || valueChanged(existing.getCityCode(), incoming.getCityCode())
                || valueChanged(existing.getRegionCode(), incoming.getRegionCode())
                || valueChanged(existing.getPtzType(), incoming.getPtzType())
                || valueChanged(existing.getPtzCapability(), incoming.getPtzCapability())
                || valueChanged(existing.getSecrecy(), incoming.getSecrecy())
                || valueChanged(existing.getChannelConfig(), incoming.getChannelConfig())
                || valueChanged(existing.getExtendParams(), incoming.getExtendParams());
    }

    private static boolean valueChanged(Object existing, Object incoming) {
        return incoming != null && !Objects.equals(existing, incoming);
    }

    private static void ensurePersisted(boolean persisted, String operation, VideoChannel channel) {
        if (!persisted) {
            throw BizException.wrap(String.format("Catalog通道%s失败: deviceIdentification=%s, channelIdentification=%s",
                    operation, channel.getDeviceIdentification(), channel.getChannelIdentification()));
        }
    }

    @Override
    public void updateOnlineStatus(String deviceIdentification, String channelIdentification, boolean online) {
        VideoChannel channel = superManager.getOneByDeviceAndChannel(deviceIdentification, channelIdentification);
        if (channel != null && !Objects.equals(channel.getOnlineStatus(), online)) {
            Boolean previousStatus = channel.getOnlineStatus();
            channel.setOnlineStatus(online);
            ensurePersisted(superManager.updateById(channel), "更新状态", channel);
            publishChannelChangeEvent(channel, previousStatus, true);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    @Override
    public int markStaleChannelsOffline(String deviceIdentification, Set<String> aliveChannelIdentifications) {
        ArgumentAssert.notBlank(deviceIdentification, "deviceIdentification不能为空");
        if (CollUtil.isEmpty(aliveChannelIdentifications)
                || aliveChannelIdentifications.stream().anyMatch(StrUtil::isBlank)) {
            throw BizException.wrap("正数Catalog快照的aliveChannelIdentifications不能为空且不能包含空标识");
        }
        return markChannelsOffline(deviceIdentification, aliveChannelIdentifications);
    }

    @Transactional(rollbackFor = Exception.class)
    @Override
    public int markAllChannelsOffline(String deviceIdentification) {
        ArgumentAssert.notBlank(deviceIdentification, "deviceIdentification不能为空");
        return markChannelsOffline(deviceIdentification, null);
    }

    @Transactional(rollbackFor = Exception.class)
    @Override
    public int markAllChannelsOnline(String deviceIdentification) {
        ArgumentAssert.notBlank(deviceIdentification, "deviceIdentification不能为空");
        List<VideoChannel> channels = superManager.listByDeviceIdentification(deviceIdentification);
        if (CollUtil.isEmpty(channels)) {
            return 0;
        }
        int changed = 0;
        for (VideoChannel channel : channels) {
            if (Boolean.TRUE.equals(channel.getOnlineStatus())) {
                continue;
            }
            Boolean previousStatus = channel.getOnlineStatus();
            channel.setOnlineStatus(true);
            ensurePersisted(superManager.updateById(channel), "标记在线", channel);
            publishChannelChangeEvent(channel, previousStatus, true);
            changed++;
        }
        return changed;
    }

    private int markChannelsOffline(String deviceIdentification, Set<String> aliveChannelIdentifications) {
        List<VideoChannel> channels = superManager.listByDeviceIdentification(deviceIdentification);
        if (CollUtil.isEmpty(channels)) {
            return 0;
        }
        int changed = 0;
        for (VideoChannel channel : channels) {
            boolean stale = aliveChannelIdentifications == null
                    || !aliveChannelIdentifications.contains(channel.getChannelIdentification());
            if (!stale || Boolean.FALSE.equals(channel.getOnlineStatus())) {
                continue;
            }
            Boolean previousStatus = channel.getOnlineStatus();
            channel.setOnlineStatus(false);
            ensurePersisted(superManager.updateById(channel), "标记离线", channel);
            publishChannelChangeEvent(channel, previousStatus, true);
            changed++;
        }
        return changed;
    }

    private void publishChannelChangeEvent(VideoChannel channel,
                                           Boolean previousStatus,
                                           boolean statusProvided) {
        if (channel == null || channel.getChannelIdentification() == null) {
            return;
        }
        VideoChannelResultVO vo = BeanPlusUtil.toBeanIgnoreError(channel, VideoChannelResultVO.class);
        boolean statusChanged = statusProvided
                && channel.getOnlineStatus() != null
                && !Objects.equals(previousStatus, channel.getOnlineStatus());
        if (!statusChanged) {
            eventPublisher.publishEvent(new ChannelInfoUpdatedEvent(vo));
        } else if (Boolean.TRUE.equals(channel.getOnlineStatus())) {
            eventPublisher.publishEvent(new ChannelInfoOnlineEvent(vo));
        } else {
            eventPublisher.publishEvent(new ChannelInfoOfflineEvent(vo));
        }
    }

    @Override
    public void removeByChannelIdentification(String deviceIdentification, String channelIdentification) {
        VideoChannel channel = superManager.getOneByDeviceAndChannel(deviceIdentification, channelIdentification);
        if (channel != null) {
            superManager.removeById(channel.getId());
        }
    }

    @Override
    public int countByDeviceIdentification(String deviceIdentification) {
        QueryWrap<VideoChannel> wrap = new QueryWrap<>();
        wrap.lambda().eq(VideoChannel::getDeviceIdentification, deviceIdentification);
        return (int) superManager.count(wrap);
    }
}
