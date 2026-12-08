package com.mqttsnet.thinglinks.video.service.device.impl;

import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.mqttsnet.basic.base.service.impl.SuperServiceImpl;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.database.mybatis.conditions.query.QueryWrap;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.cache.Jt1078TenantIndexCacheVO;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceExtendParams;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.device.event.DeviceInfoUpdatedEvent;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.entity.device.VideoDevice;
import com.mqttsnet.thinglinks.video.constants.VideoDeviceDefaults;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.manager.device.VideoDeviceManager;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078TenantIndexManager;
import com.mqttsnet.thinglinks.video.event.publisher.VideoDeviceEventPublisher;
import com.mqttsnet.thinglinks.video.event.source.VideoDeviceDeletedEventSource;
import com.mqttsnet.thinglinks.video.service.group.VideoCatalogGroupSyncService;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.support.VideoWriteTransactionExecutor;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.vo.save.device.VideoDeviceSaveVO;
import com.mqttsnet.thinglinks.video.vo.update.device.VideoDeviceUpdateVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import com.mqttsnet.thinglinks.video.utils.clock.VideoStatusEventClock;
import com.mqttsnet.thinglinks.video.cache.VideoDeviceCacheVO;

/**
 * 业务实现类 - 统一设备表
 *
 * @author mqttsnet
 * @date 2026-03-31
 */
@DS(DsConstant.BASE_TENANT)
@Slf4j
@RequiredArgsConstructor
@Service
public class VideoDeviceServiceImpl extends SuperServiceImpl<VideoDeviceManager, Long, VideoDevice> implements VideoDeviceService {

    /** JT/T 1078 逻辑通道号上界，报文里只有一个字节。 */
    private static final int JT1078_MAX_CHANNEL_NO = 255;

    private static final int CONFIG_LOCK_RETRY_TIMES = 60;
    private static final long CONFIG_LOCK_RETRY_SLEEP_MILLIS = 50L;

    private final VideoMediaServerService videoMediaServerService;
    private final VideoCacheDataHelper videoCacheDataHelper;
    private final ApplicationEventPublisher eventPublisher;
    @Lazy
    private final VideoChannelService videoChannelService;
    private final DistributedLock distributedLock;
    private final VideoWriteTransactionExecutor videoWriteTransactionExecutor;
    private final Jt1078TenantIndexManager jt1078TenantIndexManager;
    private final VideoCatalogGroupSyncService videoCatalogGroupSyncService;
    private final VideoDeviceEventPublisher videoDeviceEventPublisher;

    @Override
    public VideoDeviceResultVO getByDeviceIdentification(String deviceIdentification) {
        ArgumentAssert.notBlank(deviceIdentification, "deviceIdentification不能为空");
        VideoDevice device = superManager.getOneByDeviceIdentification(deviceIdentification);
        return BeanPlusUtil.toBeanIgnoreError(device, VideoDeviceResultVO.class);
    }

    @Override
    public void saveDeviceInfo(VideoDeviceSaveVO saveVO) {
        ArgumentAssert.notNull(saveVO, "saveVO不能为空");
        VideoDevice entity = BeanPlusUtil.toBeanIgnoreError(saveVO, VideoDevice.class);
        bindDefaultMediaServerIfAbsent(entity);
        superManager.save(entity);
        indexJt1078Tenant(entity);
    }

    /**
     * 建档时没指定流媒体节点，就绑到默认节点上（默认节点里心跳最近的一台）。
     *
     * <p>页面新增与设备注册两条路都要绑，规则只这一份。留着空值不是不能用——点播时会现选——
     * 但设备详情页上看不出这台设备的流走哪个节点，也没法按节点分流。
     *
     * <p>用户在表单里明确填了节点就是他的意图，不覆盖。
     */
    private void bindDefaultMediaServerIfAbsent(VideoDevice entity) {
        if (entity == null
                || !VideoDeviceDefaults.isAutoMediaIdentification(entity.getMediaIdentification())) {
            return;
        }
        entity.setMediaIdentification(videoMediaServerService.resolveBindingMediaIdentification());
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void updateDeviceInfo(VideoDeviceUpdateVO updateVO) {
        ArgumentAssert.notNull(updateVO, "updateVO不能为空");
        writeDeviceUpdate(updateVO);
    }

    @Override
    // 与本类其它写方法保持一致：脱离调用方可能持有的（只读）事务，独立提交。
    // 少这一行的后果不是报错，而是 UPDATE 在别人的事务语义下执行——同事务内回查看得到、
    // 事务外却看不到，排查时极具迷惑性。
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public boolean updateDeviceLiveness(String deviceIdentification, String lastKeepaliveTime,
                                        Boolean onlineStatus, Long eventHlc) {
        ArgumentAssert.notBlank(deviceIdentification, "设备标识不能为空");
        ArgumentAssert.notNull(onlineStatus, "在线状态不能为空");
        ArgumentAssert.isTrue(eventHlc != null && eventHlc > 0, "事件因果时钟必须为正数");
        // CAS 单调写：仅当库内 hlc 严格小于本次事件时才覆盖。
        // 列 NOT NULL DEFAULT 0，存量行 0 < 任何合法 hlc，首次事件总能写入。
        UpdateWrapper<VideoDevice> updateWrapper = new UpdateWrapper<>();
        updateWrapper.lambda()
                .eq(VideoDevice::getDeviceIdentification, deviceIdentification)
                .lt(VideoDevice::getLastStatusEventHlc, eventHlc)
                .set(VideoDevice::getOnlineStatus, onlineStatus)
                .set(VideoDevice::getLastStatusEventHlc, eventHlc)
                .set(StrUtil.isNotBlank(lastKeepaliveTime),
                        VideoDevice::getLastKeepaliveTime, lastKeepaliveTime);
        boolean updated = superManager.update(updateWrapper);
        // 设备离线时通道必然一起离线:设备都不可达了,它名下的通道不可能还在推流。
        // 不联动的话,设备列表显示离线、实时监控却还是绿点,点播又会被"设备离线"挡下来。
        // 反向不成立——设备上线时通道状态要等 Catalog 同步的结果,这里不臆测。
        // 缓存与库必须同一次写入里一起更新。设备列表读缓存、点播读库,
        // 谁漏了这一步就会出现"列表显示在线、点播说设备离线"这类自相矛盾的表现。
        // 放在这里而不是各调用点,是因为状态写入已经收口到本方法 ——
        // 散在调用点维护,必然有人漏掉。
        if (updated) {
            try {
                VideoDeviceCacheVO cached = videoCacheDataHelper.getDeviceInfo(deviceIdentification);
                if (cached != null) {
                    cached.setOnlineStatus(onlineStatus);
                    if (StrUtil.isNotBlank(lastKeepaliveTime)) {
                        cached.setLastKeepaliveTime(lastKeepaliveTime);
                    }
                    cached.setLastStatusEventHlc(eventHlc);
                    videoCacheDataHelper.setDeviceInfo(cached);
                }
            } catch (Exception e) {
                // 缓存刷新失败不能翻转已经落库的状态:库是权威,缓存下次读会回源。
                log.warn("[设备存活] 缓存刷新失败（库已更新）: 设备={}, error={}",
                        deviceIdentification, e.getMessage());
            }
        }
        if (updated && Boolean.FALSE.equals(onlineStatus)) {
            try {
                int affected = videoChannelService.markAllChannelsOffline(deviceIdentification);
                if (affected > 0) {
                    log.info("[设备存活] 设备离线联动通道置离线: 设备={}, 通道数={}",
                            deviceIdentification, affected);
                }
            } catch (Exception e) {
                log.warn("[设备存活] 通道联动置离线失败（设备状态已落库）: 设备={}, error={}",
                        deviceIdentification, e.getMessage());
            }
        }
        if (updated && Boolean.TRUE.equals(onlineStatus)) {
            cascadeChannelsOnlineWhenNoOtherSource(deviceIdentification);
        }
        if (!updated) {
            // 不是故障：有更新的事件已经落库，本次是迟到的旧事件，按 event-time 语义丢弃。
            log.info("[设备存活] CAS 拒绝（已有更新的状态事件）: 设备={}, hlc={}, 期望在线={}",
                    deviceIdentification, eventHlc, onlineStatus);
        }
        return updated;
    }

    /**
     * 设备上线时把通道一并置回在线——仅限通道状态没有别的来源的协议。
     *
     * <p>上面那段离线联动的注释说「反向不成立，要等 Catalog 同步的结果」，那是针对国标的：
     * 国标通道的在线状态由设备上报的 Catalog 决定，平台不该臆测。但 JT/T 1078 没有 Catalog，
     * 通道是平台按通道数生成的逻辑位，除了跟随设备再无第二个信息源。
     * 不补这一步，设备只要离线过一次，通道就永久停在离线上，回放和云台会一直被「通道离线」挡住。
     *
     * <p>协议先读设备缓存，缓存没有才回库——本方法在心跳链路上，多一次查库就是多一份与心跳同频的负载。
     */
    private void cascadeChannelsOnlineWhenNoOtherSource(String deviceIdentification) {
        try {
            String accessProtocol = resolveAccessProtocolQuietly(deviceIdentification);
            if (!AccessProtocolEnum.JT1078.getValue().equalsIgnoreCase(accessProtocol)) {
                return;
            }
            int affected = videoChannelService.markAllChannelsOnline(deviceIdentification);
            if (affected > 0) {
                log.info("[设备存活] 设备上线联动通道置在线: 设备={}, 通道数={}",
                        deviceIdentification, affected);
            }
        } catch (Exception e) {
            log.warn("[设备存活] 通道联动置在线失败（设备状态已落库）: 设备={}, error={}",
                    deviceIdentification, e.getMessage());
        }
    }

    private String resolveAccessProtocolQuietly(String deviceIdentification) {
        VideoDeviceCacheVO cached = videoCacheDataHelper.getDeviceInfo(deviceIdentification);
        if (cached != null && StrUtil.isNotBlank(cached.getAccessProtocol())) {
            return cached.getAccessProtocol();
        }
        VideoDevice device = superManager.getOneByDeviceIdentification(deviceIdentification);
        return device == null ? null : device.getAccessProtocol();
    }

    /**
     * SuperController PUT 的实际入口。必须委托到与协议 handler 相同的锁和 fresh-merge 路径，
     * 否则通用 CRUD 会绕过 {@code protocol_config} 并发保护。
     */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public <UpdateVO> VideoDevice updateById(UpdateVO updateVO) {
        if (!(updateVO instanceof VideoDeviceUpdateVO deviceUpdateVO)) {
            throw BizException.wrap("视频设备更新仅支持 VideoDeviceUpdateVO");
        }
        return writeDeviceUpdate(deviceUpdateVO);
    }

    /**
     * 全列覆盖无法区分 UI 所有字段与协议 handler 所有字段，禁止绕过 fresh-merge 路径。
     */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public <UpdateVO> VideoDevice updateAllById(UpdateVO updateVO) {
        throw BizException.wrap("视频设备不支持全字段覆盖更新，请使用 updateById 或 patchProtocolConfig");
    }

    private VideoDevice writeDeviceUpdate(VideoDeviceUpdateVO updateVO) {
        ArgumentAssert.notNull(updateVO, "updateVO不能为空");
        long tenantId = requireTenantId();
        VideoDevice current = resolveDeviceForUpdate(updateVO);
        String deviceIdentification = current.getDeviceIdentification();
        assertDeviceIdentityUnchanged(updateVO.getDeviceIdentification(), deviceIdentification);
        return withDeviceConfigWriteLock(tenantId, deviceIdentification,
                () -> videoWriteTransactionExecutor.required(() -> doDeviceUpdate(updateVO, current.getId(), deviceIdentification)));
    }

    private VideoDevice resolveDeviceForUpdate(VideoDeviceUpdateVO updateVO) {
        VideoDevice existing = updateVO.getId() == null
                ? null
                : superManager.getById(updateVO.getId());
        if (existing == null && StrUtil.isNotBlank(updateVO.getDeviceIdentification())) {
            existing = superManager.getOneByDeviceIdentification(updateVO.getDeviceIdentification());
        }
        if (existing == null) {
            throw BizException.wrap("视频设备不存在: id=" + updateVO.getId()
                    + ", deviceIdentification=" + updateVO.getDeviceIdentification());
        }
        return existing;
    }

    private VideoDevice doDeviceUpdate(VideoDeviceUpdateVO updateVO, Long id, String deviceIdentification) {
        VideoDevice fresh = superManager.getOneByDeviceIdentificationForUpdate(deviceIdentification);
        if (fresh == null) {
            throw BizException.wrap("视频设备不存在或无法锁定: deviceIdentification=" + deviceIdentification);
        }
        if (!id.equals(fresh.getId()) || !deviceIdentification.equals(fresh.getDeviceIdentification())) {
            throw BizException.wrap("设备身份已变化，拒绝更新: " + deviceIdentification);
        }
        assertDeviceIdentityUnchanged(updateVO.getDeviceIdentification(), deviceIdentification);
        requireValidJt1078ChannelCount(
                StrUtil.blankToDefault(updateVO.getAccessProtocol(), fresh.getAccessProtocol()),
                updateVO.getChannelCount(), false);

        VideoDevice entity = BeanPlusUtil.toBeanIgnoreError(updateVO, VideoDevice.class);
        entity.setId(id);
        // 设备标识是锁身份，不允许进入 UPDATE SET 子句。
        entity.setDeviceIdentification(null);
        if (updateVO.getProtocolConfig() != null) {
            VideoDeviceProtocolConfig merged = fresh.getProtocolConfig() == null
                    ? new VideoDeviceProtocolConfig()
                    : fresh.getProtocolConfig().toBuilder().build();
            // merge 保留 handler/catalog 字段；gb28181 节点非 null 时整节替换。
            merged.merge(updateVO.getProtocolConfig());
            entity.setProtocolConfig(merged);
        } else {
            entity.setProtocolConfig(null);
        }
        // online_status 只允许经 updateDeviceLiveness 的 HLC CAS 写入。实体更新路径不带因果时钟,
        // 放行就等于用"写库先后"覆盖"事件先后"——迟到的旧状态能盖掉最新的真实状态。
        if (entity.getOnlineStatus() != null) {
            log.warn("[在线状态] 丢弃实体更新携带的 onlineStatus={}(须走 updateDeviceLiveness): 设备={}",
                    entity.getOnlineStatus(), deviceIdentification);
            entity.setOnlineStatus(null);
        }
        if (!superManager.updateById(entity)) {
            throw BizException.wrap("视频设备更新失败: " + deviceIdentification);
        }
        publishDeviceUpdated(deviceIdentification, id);
        // 通道数改大要补出新通道；这里用 fresh 而不是 entity，entity 只带本次提交的字段。
        VideoDevice merged = BeanPlusUtil.toBeanIgnoreError(fresh, VideoDevice.class);
        if (entity.getChannelCount() != null) {
            merged.setChannelCount(entity.getChannelCount());
        }
        ensureJt1078Channels(merged);
        // 持久化对象必须隐藏锁身份，API 返回对象则保留调用方可见的设备标识。
        VideoDevice result = BeanPlusUtil.toBeanIgnoreError(entity, VideoDevice.class);
        result.setId(id);
        result.setDeviceIdentification(deviceIdentification);
        return result;
    }

    /**
     * JT/T 1078 设备的通道数必须落在报文可表达的范围内。
     *
     * <p>通道行只按通道数生成，建档时不填，这台终端就没有任何通道可点播；
     * 通道号在报文里只有一个字节，超过上限的部分生成出来也用不上。
     *
     * @param accessProtocol 接入协议
     * @param channelCount   通道数
     * @param required       是否必填：建档必填，更新时不传表示不改
     */
    private static void requireValidJt1078ChannelCount(String accessProtocol, Integer channelCount, boolean required) {
        if (!AccessProtocolEnum.JT1078.getValue().equalsIgnoreCase(accessProtocol)) {
            return;
        }
        if (channelCount == null) {
            if (required) {
                throw BizException.wrap("JT1078 设备必须填写通道数（1~" + JT1078_MAX_CHANNEL_NO + "）");
            }
            return;
        }
        if (channelCount < 1 || channelCount > JT1078_MAX_CHANNEL_NO) {
            throw BizException.wrap("JT1078 设备的通道数必须在 1~" + JT1078_MAX_CHANNEL_NO + " 之间: " + channelCount);
        }
    }

    private void assertDeviceIdentityUnchanged(String incoming, String current) {
        if (StrUtil.isNotBlank(incoming) && !incoming.equals(current)) {
            throw BizException.wrap("不允许修改设备标识: current=" + current + ", incoming=" + incoming);
        }
    }

    /**
     * 发布设备更新事件。优先用 deviceIdentification；只有 id 时用 id 反查。
     */
    private void publishDeviceUpdated(String deviceIdentification, Long id) {
        try {
            String key = deviceIdentification;
            if (StrUtil.isBlank(key) && id != null) {
                VideoDevice fresh = superManager.getById(id);
                key = fresh != null ? fresh.getDeviceIdentification() : null;
            }
            if (StrUtil.isNotBlank(key)) {
                eventPublisher.publishEvent(new DeviceInfoUpdatedEvent(key));
            }
        } catch (Exception e) {
            log.warn("[设备缓存] 更新事件发布失败，回退为直接清缓存: deviceIdentification={}, id={}", deviceIdentification, id, e);
            try {
                if (StrUtil.isNotBlank(deviceIdentification)) {
                    videoCacheDataHelper.removeDeviceInfo(deviceIdentification);
                }
            } catch (Exception ignore) {
                // ignore
            }
        }
    }

    /**
     * SuperController 通用 save 入口的前置处理：
     * <ul>
     *   <li>对主动拉流类协议（RTSP / ONVIF）做必填字段校验</li>
     *   <li>校验通过后，确保设备有合理默认值（在线状态、传输模式等）</li>
     * </ul>
     */
    @SuppressWarnings("unchecked")
    @Override
    protected <SaveVO> VideoDevice saveBefore(SaveVO saveVO) {
        VideoDevice entity = super.saveBefore(saveVO);
        if (saveVO instanceof VideoDeviceSaveVO vo) {
            requireValidJt1078ChannelCount(vo.getAccessProtocol(), vo.getChannelCount(), true);
            applyActiveStreamProtocolDefaults(vo, entity);
        }
        // 页面新增走的是基类通用保存，不经过 saveDeviceInfo（那个只有设备注册在调），
        // 绑定必须挂在这里，否则页面建出来的设备绑不上节点。
        bindDefaultMediaServerIfAbsent(entity);
        return entity;
    }

    /**
     * SuperController 通用 save 入口的后置处理：
     * 对主动拉流类协议（RTSP / ONVIF）自动创建一条默认通道，
     * channelIdentification 复用 deviceIdentification，便于前端单通道点播。
     */
    @SuppressWarnings("unchecked")
    @Override
    protected <SaveVO> void saveAfter(SaveVO saveVO, VideoDevice entity) {
        super.saveAfter(saveVO, entity);
        if (saveVO instanceof VideoDeviceSaveVO vo && isActiveStreamProtocol(vo.getAccessProtocol())) {
            ensureDefaultChannel(entity);
        }
        indexJt1078Tenant(entity);
        ensureJt1078Channels(entity);
    }

    /**
     * 车载终端按通道数物化逻辑通道行。
     *
     * <p>JT/T 1078 的通道号是标准约定的逻辑位（1 号驾驶员、2 号车前方……），终端不上报通道清单，
     * 平台也没有国标那样的 Catalog 同步——通道行只能按建档时填的通道数生成。不生成的后果是
     * 回放、云台这些要校验「通道属于设备且在线」的入口一律报「通道不存在，请先完成 Catalog 同步」，
     * 而 1078 根本没有 Catalog 同步这回事，用户照提示做也修不好。
     *
     * <p>通道标识按 {@code 手机号_通道号} 生成而不是裸通道号：通道标识在租户内要全局唯一
     * （国标用 20 位编码、主动拉流类复用设备编号），两台车都用「1」会互相顶掉。
     *
     * <p>只补不删：通道数调小时留着多出来的行，那上面可能已经挂了录像计划或告警配置，
     * 静默删掉比留着更糟。
     */
    private void ensureJt1078Channels(VideoDevice device) {
        if (device == null
                || !AccessProtocolEnum.JT1078.getValue().equalsIgnoreCase(device.getAccessProtocol())) {
            return;
        }
        String deviceId = device.getDeviceIdentification();
        Integer channelCount = device.getChannelCount();
        if (StrUtil.isBlank(deviceId) || channelCount == null || channelCount <= 0) {
            return;
        }
        List<VideoChannelResultVO> existing = videoChannelService.listByDeviceIdentification(deviceId);
        Set<String> present = existing == null ? Set.of() : existing.stream()
                .map(VideoChannelResultVO::getChannelIdentification)
                .filter(StrUtil::isNotBlank)
                .collect(Collectors.toSet());
        String baseName = StrUtil.blankToDefault(device.getCustomName(), device.getDeviceName());
        int created = 0;
        for (int channelNo = 1; channelNo <= Math.min(channelCount, JT1078_MAX_CHANNEL_NO); channelNo++) {
            String channelIdentification = buildJt1078ChannelIdentification(deviceId, channelNo);
            if (present.contains(channelIdentification)) {
                continue;
            }
            VideoChannel channel = new VideoChannel();
            channel.setDeviceIdentification(deviceId);
            channel.setChannelIdentification(channelIdentification);
            channel.setChannelNo(channelNo);
            channel.setChannelName(StrUtil.isBlank(baseName)
                    ? "通道" + channelNo : baseName + "-通道" + channelNo);
            channel.setChannelType(0);
            channel.setOnlineStatus(Boolean.TRUE.equals(device.getOnlineStatus()));
            channel.setManufacturer(device.getManufacturer());
            channel.setModel(device.getModel());
            videoChannelService.save(channel);
            created++;
        }
        if (created > 0) {
            log.info("[JT1078 通道] 已生成: deviceIdentification={}, 通道数={}, 新建={}",
                    deviceId, channelCount, created);
        }
    }

    /**
     * 拼 JT1078 的通道标识。
     *
     * @param deviceIdentification 终端手机号
     * @param channelNo            逻辑通道号
     * @return 租户内全局唯一的通道标识
     */
    public static String buildJt1078ChannelIdentification(String deviceIdentification, int channelNo) {
        return deviceIdentification + "_" + channelNo;
    }

    /**
     * 车载终端建档后，把「手机号 → 租户」写进全局索引。
     *
     * <p>终端注册时报文里只有手机号，平台得靠这张表才知道该切哪个租户库。
     * 建档是唯一能同时拿到手机号和租户的时刻，错过这一刻，那台终端就永远注册不上——
     * 现象是终端反复重连、平台侧一直回 0x04「数据库中无该终端」。
     *
     * <p>只对 JT1078 设备做。其它协议自有各自的入站路由（国标按 sipId，主动拉流类根本不入站）。
     */
    private void indexJt1078Tenant(VideoDevice entity) {
        if (entity == null || !AccessProtocolEnum.JT1078.getValue().equalsIgnoreCase(entity.getAccessProtocol())) {
            return;
        }
        String simNumber = entity.getDeviceIdentification();
        Long tenantId = ContextUtil.getTenantId();
        if (StrUtil.isBlank(simNumber) || tenantId == null) {
            return;
        }
        assertJt1078SimNotOccupied(simNumber, tenantId);
        jt1078TenantIndexManager.put(Jt1078TenantIndexCacheVO.builder()
                .simNumber(simNumber)
                .tenantId(tenantId)
                .createdOrgId(entity.getCreatedOrgId())
                .build());
        log.info("[JT1078 租户索引] 已登记: sim={}, tenantId={}", simNumber, tenantId);
    }

    /**
     * 手机号在平台内必须全局唯一。
     *
     * <p>索引是一张全局表，一个手机号只能指向一个租户。若两个租户各建一台同号终端，
     * 后建的会把先建的指向改掉，先建那家的终端从此被路由到别人的库里——跨租户串号，
     * 而且不报任何错。宁可在建档时挡下来。
     */
    private void assertJt1078SimNotOccupied(String simNumber, Long tenantId) {
        Jt1078TenantIndexCacheVO occupied = jt1078TenantIndexManager.resolve(simNumber).orElse(null);
        if (occupied != null && occupied.getTenantId() != null
                && !Objects.equals(tenantId, occupied.getTenantId())) {
            throw BizException.wrap("终端手机号 [" + simNumber + "] 已被其他租户占用，请换一个号码");
        }
    }

    /**
     * 主动拉流类协议（RTSP / ONVIF）：缺省字段补齐 + 必填校验。
     * 对 GB28181 / JT1078 等被动注册协议保持原行为。
     */
    private void applyActiveStreamProtocolDefaults(VideoDeviceSaveVO saveVO, VideoDevice entity) {
        String protocol = saveVO.getAccessProtocol();
        if (!isActiveStreamProtocol(protocol)) {
            return;
        }
        VideoDeviceProtocolConfig.StreamSource src = Optional.ofNullable(entity.getProtocolConfig())
                .map(VideoDeviceProtocolConfig::getStreamSource).orElse(null);

        boolean hasUrl = src != null && StrUtil.isNotBlank(src.getUrl());
        boolean hasHostPort = StrUtil.isNotBlank(entity.getHost()) && entity.getPort() != null && entity.getPort() > 0;
        if (!hasUrl && !hasHostPort) {
            throw BizException.wrap(protocol + " 设备必须填写完整 URL 或 host+port");
        }
        // RTSP / ONVIF 设备不会自己 REGISTER，直接置在线，由后续点播时 ZLM 反馈纠正
        if (entity.getOnlineStatus() == null) {
            entity.setOnlineStatus(Boolean.TRUE);
        }
        if (StrUtil.isBlank(entity.getDeviceIdentification())) {
            // 主动拉流设备没有国标编号概念，缺省用 host:port 生成稳定 ID
            entity.setDeviceIdentification(generateActiveStreamDeviceId(protocol, entity.getHost(), entity.getPort()));
        }
    }

    private boolean isActiveStreamProtocol(String accessProtocol) {
        return AccessProtocolEnum.isActiveStream(accessProtocol);
    }

    /**
     * 主动拉流设备稳定标识：{@code RTSP_192.168.1.108_554}。
     * 同 host/port 重复创建会被通道唯一约束拦截，便于幂等。
     */
    private String generateActiveStreamDeviceId(String protocol, String host, Integer port) {
        return protocol + "_" + host + "_" + port;
    }

    @Override
    public String buildActiveStreamDeviceIdentification(String accessProtocol, String host, Integer port) {
        return generateActiveStreamDeviceId(accessProtocol, host, port);
    }

    /**
     * 为主动拉流设备创建默认通道（单通道场景），channelIdentification 复用 deviceIdentification。
     * 已存在则跳过，确保幂等。
     */
    private void ensureDefaultChannel(VideoDevice device) {
        String deviceId = device.getDeviceIdentification();
        if (StrUtil.isBlank(deviceId)) {
            return;
        }
        List<VideoChannelResultVO> existing = videoChannelService.listByDeviceIdentification(deviceId);
        if (existing != null && !existing.isEmpty()) {
            log.debug("[默认通道] 设备已存在通道，跳过自动创建: deviceIdentification={}, count={}", deviceId, existing.size());
            return;
        }
        VideoChannel channel = new VideoChannel();
        channel.setDeviceIdentification(deviceId);
        channel.setChannelIdentification(deviceId);
        channel.setChannelName(StrUtil.blankToDefault(device.getCustomName(), device.getDeviceName()));
        channel.setChannelType(0);
        channel.setOnlineStatus(Boolean.TRUE.equals(device.getOnlineStatus()));
        channel.setHost(device.getHost());
        channel.setPort(device.getPort());
        channel.setManufacturer(device.getManufacturer());
        channel.setModel(device.getModel());
        videoChannelService.save(channel);
        log.info("[默认通道] 自动创建: deviceIdentification={}, channelIdentification={}", deviceId, deviceId);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void patchProtocolConfig(String deviceIdentification, VideoDeviceProtocolConfig patch) {
        ArgumentAssert.notBlank(deviceIdentification, "deviceIdentification不能为空");
        if (patch == null) {
            return;
        }
        long tenantId = requireTenantId();
        withDeviceConfigWriteLock(tenantId, deviceIdentification,
                () -> videoWriteTransactionExecutor.required(() -> {
                    doPatchProtocolConfig(deviceIdentification, patch);
                    return null;
                }));
    }

    private void doPatchProtocolConfig(String deviceIdentification, VideoDeviceProtocolConfig patch) {
        VideoDevice device = superManager.getOneByDeviceIdentificationForUpdate(deviceIdentification);
        if (device == null) {
            throw BizException.wrap("设备不存在或无法锁定: deviceIdentification=" + deviceIdentification);
        }
        VideoDeviceProtocolConfig current = device.getProtocolConfig() == null
                ? new VideoDeviceProtocolConfig()
                : device.getProtocolConfig().toBuilder().build();
        current.merge(patch);
        // 仅写 protocol_config 一列：构造空 entity，只 set id + protocolConfig，让 MyBatis-Plus
        // NOT_NULL 策略把 SET 子句裁剪到只剩这两个字段，其他字段保留 DB 原值。
        VideoDevice slim = new VideoDevice();
        slim.setId(device.getId());
        slim.setProtocolConfig(current);
        if (!superManager.updateById(slim)) {
            throw BizException.wrap("设备协议配置更新失败: " + deviceIdentification);
        }
        log.debug("[patchProtocolConfig] 设备: {}, 已合并字段", deviceIdentification);
        // 主动刷缓存，下游读到的 protocol_config 始终是最新合并结果。
        publishDeviceUpdated(deviceIdentification, device.getId());
    }

    @Override
    public void patchExtendParams(String deviceIdentification, VideoDeviceExtendParams patch) {
        ArgumentAssert.notBlank(deviceIdentification, "deviceIdentification不能为空");
        if (patch == null) {
            return;
        }
        VideoDevice device = superManager.getOneByDeviceIdentification(deviceIdentification);
        if (device == null) {
            log.warn("[patchExtendParams] 设备不存在，跳过: deviceIdentification={}", deviceIdentification);
            return;
        }
        VideoDeviceExtendParams current = VideoDeviceExtendParams.fromJson(device.getExtendParams());
        if (current == null) {
            current = new VideoDeviceExtendParams();
        }
        current.merge(patch);
        // 仅写 extend_params，禁止把本次读取携带的旧 protocol_config 一并覆盖回库。
        VideoDevice slim = new VideoDevice();
        slim.setId(device.getId());
        slim.setExtendParams(current.toJsonString());
        if (!superManager.updateById(slim)) {
            throw BizException.wrap("设备扩展参数更新失败: " + deviceIdentification);
        }
        log.debug("[patchExtendParams] 设备: {}, 已合并字段", deviceIdentification);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void finalizeCatalogSync(String deviceIdentification,
                                    Set<String> aliveChannelIdentifications,
                                    int expectedCount,
                                    String syncTime) {
        ArgumentAssert.notBlank(deviceIdentification, "deviceIdentification不能为空");
        if (StrUtil.isBlank(syncTime)) {
            throw BizException.wrap("Catalog同步时间不能为空");
        }
        if (expectedCount < 0) {
            throw BizException.wrap("Catalog通道总数不能为负数: " + expectedCount);
        }

        Set<String> requestedAlive = aliveChannelIdentifications == null
                ? Set.of()
                : new LinkedHashSet<>(aliveChannelIdentifications);
        if (requestedAlive.stream().anyMatch(StrUtil::isBlank)) {
            throw BizException.wrap("Catalog存活通道集合不能包含空标识");
        }
        Set<String> alive = Set.copyOf(requestedAlive);
        if (expectedCount == 0 && !alive.isEmpty()) {
            throw BizException.wrap("零通道Catalog快照不能包含存活通道");
        }
        if (expectedCount > 0 && (alive.isEmpty() || alive.size() < expectedCount)) {
            throw BizException.wrap(String.format("Catalog快照数量不一致: expectedCount=%d, aliveCount=%d",
                    expectedCount, alive.size()));
        }

        long tenantId = requireTenantId();
        withDeviceConfigWriteLock(tenantId, deviceIdentification, () -> {
            String deviceName = videoWriteTransactionExecutor.required(
                    () -> doFinalizeCatalogSync(deviceIdentification, alive, expectedCount, syncTime));
            syncCatalogGroupTree(deviceIdentification, deviceName);
            return null;
        });
    }

    /**
     * 目录树落库。走独立事务，且失败只记日志。
     *
     * <p>通道数据才是目录同步的交付物，分组树是它的呈现方式。分组建不出来时通道已经写好了，
     * 让它把整轮同步一起拖失败，代价是下一轮 Catalog 之前设备目录全是旧的——不值得。</p>
     */
    private void syncCatalogGroupTree(String deviceIdentification, String deviceName) {
        try {
            videoCatalogGroupSyncService.syncFromCatalog(deviceIdentification, deviceName);
        } catch (Exception failure) {
            log.error("[Catalog同步收尾] 目录分组树同步失败，通道数据已写入: device={}",
                    deviceIdentification, failure);
        }
    }

    /** @return 设备名称，供目录树命名根节点用 */
    private String doFinalizeCatalogSync(String deviceIdentification,
                                         Set<String> alive,
                                         int expectedCount,
                                         String syncTime) {
        // 通道操作必须先完成；任一异常由外层事务回滚，不能写 count/syncTime 成功标记。
        // 固定 DB 加锁顺序为 channel -> device，与 deleteDeviceWithChannels 保持一致，避免死锁。
        if (expectedCount == 0) {
            videoChannelService.markAllChannelsOffline(deviceIdentification);
        } else {
            videoChannelService.markStaleChannelsOffline(deviceIdentification, alive);
        }

        VideoDevice device = superManager.getOneByDeviceIdentificationForUpdate(deviceIdentification);
        if (device == null) {
            throw BizException.wrap("Catalog同步收尾时设备不存在或无法锁定: " + deviceIdentification);
        }

        VideoDeviceProtocolConfig protocolConfig = device.getProtocolConfig() == null
                ? new VideoDeviceProtocolConfig()
                : device.getProtocolConfig().toBuilder().build();
        protocolConfig.setCatalogSyncTime(syncTime);

        VideoDevice update = new VideoDevice();
        update.setId(device.getId());
        update.setChannelCount(alive.size());
        update.setProtocolConfig(protocolConfig);
        if (!superManager.updateById(update)) {
            throw BizException.wrap("Catalog同步设备收尾写库失败: " + deviceIdentification);
        }

        eventPublisher.publishEvent(new DeviceInfoUpdatedEvent(deviceIdentification));
        log.info("[Catalog同步收尾] 设备: {}, 通道数: {}, syncTime: {}",
                deviceIdentification, alive.size(), syncTime);
        return device.getDeviceName();
    }

    @Override
    public void forceOffline(String deviceIdentification) {
        ArgumentAssert.notBlank(deviceIdentification, "deviceIdentification不能为空");
        VideoDevice device = superManager.getOneByDeviceIdentification(deviceIdentification);
        if (ObjectUtil.isNotNull(device)) {
            // 1. 更新 DB 在线状态。强制下线也是一次状态事件,同样走 HLC CAS,
            //    这样它与心跳/注册在同一条时间线上定序,而不是靠谁后写库谁赢。
            log.info("[在线状态写入] 强制下线 设备={}", deviceIdentification);
            updateDeviceLiveness(deviceIdentification, null, false, VideoStatusEventClock.next());

            // 2. 清理 Redis 设备缓存
            videoCacheDataHelper.removeDeviceInfo(deviceIdentification);

            log.info("强制设备下线: deviceIdentification={}, DB已更新, Redis缓存已清理", deviceIdentification);
        }
    }



    private long requireTenantId() {
        Long tenantId = ContextUtil.getTenantId();
        if (tenantId == null) {
            throw BizException.wrap("设备配置写入缺少租户上下文");
        }
        return tenantId;
    }

    private <T> T withDeviceConfigWriteLock(long tenantId,
                                            String deviceIdentification,
                                            Supplier<T> action) {
        CacheKey lockKey = VideoLockKeyBuilder.forDeviceConfigWrite(tenantId, deviceIdentification);
        boolean locked = distributedLock.lock(
                lockKey.getKey(),
                lockKey.getExpire().toMillis(),
                CONFIG_LOCK_RETRY_TIMES,
                CONFIG_LOCK_RETRY_SLEEP_MILLIS);
        if (!locked) {
            throw BizException.wrap("设备配置正在更新，请稍后重试: deviceIdentification=" + deviceIdentification);
        }
        try {
            return action.get();
        } finally {
            try {
                if (!distributedLock.releaseLock(lockKey.getKey())) {
                    log.warn("释放设备配置写锁失败（锁已过期或非当前持有者）: key={}", lockKey.getKey());
                }
            } catch (Exception e) {
                // DB 事务此时已经提交，释放异常不能制造“调用失败但数据已提交”。
                log.warn("释放设备配置写锁异常（DB写入结果保持成功）: key={}, error={}",
                        lockKey.getKey(), e.getMessage());
            }
        }
    }

    @Override
    public long countOnline() {
        QueryWrap<VideoDevice> wrap = new QueryWrap<>();
        wrap.lambda().eq(VideoDevice::getOnlineStatus, true);
        return superManager.count(wrap);
    }

    @Override
    public long countOffline() {
        QueryWrap<VideoDevice> wrap = new QueryWrap<>();
        wrap.lambda().eq(VideoDevice::getOnlineStatus, false);
        return superManager.count(wrap);
    }

    @Override
    public long countTotal() {
        return superManager.count();
    }

    @Override
    public List<VideoDeviceResultVO> listByAccessProtocol(String accessProtocol) {
        ArgumentAssert.notBlank(accessProtocol, "accessProtocol不能为空");
        QueryWrap<VideoDevice> wrap = new QueryWrap<>();
        wrap.lambda().eq(VideoDevice::getAccessProtocol, accessProtocol);
        List<VideoDevice> devices = superManager.list(wrap);
        return BeanPlusUtil.toBeanList(devices, VideoDeviceResultVO.class);
    }

    @Override
    public List<VideoDeviceResultVO> listOnlineDevices() {
        QueryWrap<VideoDevice> wrap = new QueryWrap<>();
        wrap.lambda().eq(VideoDevice::getOnlineStatus, true);
        List<VideoDevice> devices = superManager.list(wrap);
        return BeanPlusUtil.toBeanList(devices, VideoDeviceResultVO.class);
    }


    @Transactional(rollbackFor = Exception.class)
    @Override
    public void deleteDeviceWithChannels(String deviceIdentification) {
        ArgumentAssert.notBlank(deviceIdentification, "deviceIdentification不能为空");

        VideoDevice device = superManager.getOneByDeviceIdentification(deviceIdentification);
        if (device == null) {
            return;
        }

        // 1. 删除该设备下所有通道
        List<VideoChannelResultVO> channels =
                videoChannelService.listByDeviceIdentification(deviceIdentification);
        if (channels != null && !channels.isEmpty()) {
            List<Long> channelIds = channels.stream()
                    .map(VideoChannelResultVO::getId)
                    .toList();
            videoChannelService.removeByIds(channelIds);
            log.info("[级联删除] 设备: {}, 删除通道 {} 个", deviceIdentification, channelIds.size());
        }

        // 2. 删除设备
        superManager.removeById(device.getId());

        // 3. 清理 Redis 缓存
        videoCacheDataHelper.removeDeviceInfo(deviceIdentification);
        if (AccessProtocolEnum.JT1078.getValue().equalsIgnoreCase(device.getAccessProtocol())) {
            // 索引留着的话，这个手机号会一直被判为本租户所有，别的租户想用同一个号会被唯一性挡住
            jt1078TenantIndexManager.remove(deviceIdentification);
        }

        // 4. 广播删除事件：分组、绑定关系这类"持有设备指针"的残留由各自订阅方清理。
        //    同步监听、与本事务同生共死——清理失败就连带回滚，不留孤儿数据。
        videoDeviceEventPublisher.publishVideoDeviceDeletedEvent(
                VideoDeviceDeletedEventSource.builder()
                        .deviceId(device.getId())
                        .deviceIdentification(deviceIdentification)
                        .accessProtocol(device.getAccessProtocol())
                        .build());

        log.info("[级联删除] 设备: {} 及其通道已删除", deviceIdentification);
    }

    @Override
    public int refreshJt1078TenantIndex() {
        Long tenantId = requireTenantId();
        List<VideoDevice> devices = superManager.listByAccessProtocol(AccessProtocolEnum.JT1078.getValue());
        Map<String, Jt1078TenantIndexCacheVO> expected = new LinkedHashMap<>();
        for (VideoDevice device : devices == null ? List.<VideoDevice>of() : devices) {
            if (device == null || StrUtil.isBlank(device.getDeviceIdentification())) {
                continue;
            }
            expected.put(device.getDeviceIdentification(), Jt1078TenantIndexCacheVO.builder()
                    .simNumber(device.getDeviceIdentification())
                    .tenantId(tenantId)
                    .createdOrgId(device.getCreatedOrgId())
                    .build());
        }

        // 只动本租户名下的条目。别的租户的手机号即使指向已删设备也不归这里管，
        // 越权清理会把人家在线的终端踢下来。
        Map<String, Jt1078TenantIndexCacheVO> existing = jt1078TenantIndexManager.listAll();
        List<String> stale = new ArrayList<>();
        existing.forEach((simNumber, cached) -> {
            if (cached != null && Objects.equals(tenantId, cached.getTenantId())
                    && !expected.containsKey(simNumber)) {
                stale.add(simNumber);
            }
        });
        // 手机号被别的租户占着就跳过，不覆盖——覆盖等于把对方的终端劫持到本租户库。
        expected.keySet().removeIf(simNumber -> {
            Jt1078TenantIndexCacheVO occupied = existing.get(simNumber);
            boolean conflict = occupied != null && occupied.getTenantId() != null
                    && !Objects.equals(tenantId, occupied.getTenantId());
            if (conflict) {
                log.error("[JT1078 租户索引] 手机号 {} 已被租户 {} 占用，租户 {} 的同号设备无法接入，请修改其中一方",
                        simNumber, occupied.getTenantId(), tenantId);
            }
            return conflict;
        });

        jt1078TenantIndexManager.removeAll(stale);
        jt1078TenantIndexManager.putAll(expected);
        if (!expected.isEmpty() || !stale.isEmpty()) {
            log.info("[JT1078 租户索引] 租户 {} 重建完成, 登记={}, 清理={}", tenantId, expected.size(), stale.size());
        }
        return expected.size();
    }
}
