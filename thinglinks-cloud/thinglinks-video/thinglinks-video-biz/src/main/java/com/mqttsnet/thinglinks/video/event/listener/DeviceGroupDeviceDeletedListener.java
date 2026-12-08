package com.mqttsnet.thinglinks.video.event.listener;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.video.entity.group.VideoDeviceGroup;
import com.mqttsnet.thinglinks.video.event.VideoDeviceDeletedEvent;
import com.mqttsnet.thinglinks.video.event.source.VideoDeviceDeletedEventSource;
import com.mqttsnet.thinglinks.video.manager.group.VideoDeviceGroupManager;
import com.mqttsnet.thinglinks.video.manager.group.VideoDeviceGroupRelationManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Description:
 * 设备删除事件 → 设备分组与绑定关系清理监听器。
 *
 * <p><b>同步执行约束（请勿改异步）：</b>本监听器用同步 {@link EventListener}，与发布事件的
 * 删除入口处于同一事务。任一清理失败会连带回滚设备删除，杜绝"设备已删除、分组树里还留着
 * 那棵子树"的孤儿数据。
 *
 * <p><b>DS 兼容性约束：</b>只调用同 {@code @DS(BASE_TENANT)} 的 Manager。将来若要做跨 DS
 * 的清理，必须改用 {@code TransactionalEventListener} 的 {@code AFTER_COMMIT} 阶段，
 * 否则 dynamic-datasource 切库会失败。
 *
 * <p>分组由 Catalog 同步按 {@code sourceDeviceIdentification} 认领，回收口径与
 * {@code VideoCatalogGroupSyncServiceImpl#removeStaleGroups} 保持一致：
 * <b>层级深的先删</b>，否则父分组会因为"还有子分组"而永远删不掉。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-16
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeviceGroupDeviceDeletedListener {

    private final VideoDeviceGroupManager videoDeviceGroupManager;
    private final VideoDeviceGroupRelationManager videoDeviceGroupRelationManager;

    @EventListener
    public void onVideoDeviceDeleted(VideoDeviceDeletedEvent event) {
        String deviceIdentification = Optional.ofNullable(event)
                .map(VideoDeviceDeletedEvent::getEventSource)
                .map(VideoDeviceDeletedEventSource::getDeviceIdentification)
                .filter(StrUtil::isNotBlank)
                .orElse(null);
        if (deviceIdentification == null) {
            log.warn("[设备删除] 事件缺少设备标识，跳过分组清理");
            return;
        }

        // 1. 先断绑定关系：分组要先变空才允许删，顺序反了分组一条都删不掉
        videoDeviceGroupRelationManager.removeByDeviceIdentification(deviceIdentification);

        // 2. 再删该设备名下由目录同步建出来的分组，深的先删
        List<VideoDeviceGroup> owned =
                videoDeviceGroupManager.listBySourceDeviceIdentification(deviceIdentification);
        if (owned == null || owned.isEmpty()) {
            log.info("[设备删除] 该设备名下没有自动分组: deviceIdentification={}", deviceIdentification);
            return;
        }

        int removed = 0;
        int retained = 0;
        for (VideoDeviceGroup group : owned.stream()
                .sorted(Comparator.comparingInt(DeviceGroupDeviceDeletedListener::levelOf).reversed())
                .toList()) {
            // 只删空的：用户可能把别的设备手工放进过自动分组，那种不属于本次清理的管辖范围
            if (!videoDeviceGroupRelationManager.listByGroupId(group.getId()).isEmpty()
                    || !videoDeviceGroupManager.listByParentId(group.getId()).isEmpty()) {
                log.info("[设备删除] 分组仍有内容，保留: deviceIdentification={}, group={}, name={}",
                        deviceIdentification, group.getId(), group.getGroupName());
                retained++;
                continue;
            }
            videoDeviceGroupManager.removeById(group.getId());
            removed++;
        }
        log.info("[设备删除] 分组清理完成: deviceIdentification={}, 删除={}, 保留={}",
                deviceIdentification, removed, retained);
    }

    /**
     * 分组层级。取不到时按 0 处理，排序只需要相对深浅，不需要绝对准确。
     */
    private static int levelOf(VideoDeviceGroup group) {
        return group.getGroupLevel() == null ? 0 : group.getGroupLevel();
    }
}
