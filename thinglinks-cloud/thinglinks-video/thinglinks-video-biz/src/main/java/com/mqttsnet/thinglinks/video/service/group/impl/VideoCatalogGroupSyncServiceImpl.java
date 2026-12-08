package com.mqttsnet.thinglinks.video.service.group.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoChannelExtendParams;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.entity.group.VideoDeviceGroup;
import com.mqttsnet.thinglinks.video.entity.group.VideoDeviceGroupRelation;
import com.mqttsnet.thinglinks.video.enumeration.device.DeviceGroupTypeEnum;
import com.mqttsnet.thinglinks.video.manager.device.VideoChannelManager;
import com.mqttsnet.thinglinks.video.manager.group.VideoDeviceGroupManager;
import com.mqttsnet.thinglinks.video.manager.group.VideoDeviceGroupRelationManager;
import com.mqttsnet.thinglinks.video.service.group.VideoCatalogGroupSyncService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Description:
 * GB28181 目录树落库实现。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
@DS(DsConstant.BASE_TENANT)
@Slf4j
@RequiredArgsConstructor
@Service
public class VideoCatalogGroupSyncServiceImpl implements VideoCatalogGroupSyncService {

    /**
     * 祖先链的深度上限。国标目录实际只有"行政区划 / 业务分组 / 虚拟组织 / 通道"三到四层，
     * 8 层留足了余量。对端是不受信的一方，ParentID 里出现自环、互指或长链都得能收住——
     * 超限的节点直接挂到设备根节点，宁可树浅一层，不能让同步转不出来。
     */
    private static final int MAX_TREE_DEPTH = 8;

    /** 国标编号第 11 至 13 位：业务分组 */
    private static final String TYPE_CODE_BUSINESS_GROUP = "215";
    /** 国标编号第 11 至 13 位：虚拟组织 */
    private static final String TYPE_CODE_VIRTUAL_ORGANIZATION = "216";
    /** 国标编号长度 */
    private static final int GB_ID_LENGTH = 20;

    private final VideoChannelManager videoChannelManager;
    private final VideoDeviceGroupManager videoDeviceGroupManager;
    private final VideoDeviceGroupRelationManager videoDeviceGroupRelationManager;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int syncFromCatalog(String deviceIdentification, String deviceName) {
        ArgumentAssert.notBlank(deviceIdentification, "deviceIdentification不能为空");
        List<VideoChannel> channels = videoChannelManager.listByDeviceIdentification(deviceIdentification);
        CatalogTreePlan plan = planTree(deviceIdentification, deviceName, channels);
        return applyPlan(deviceIdentification, plan);
    }

    // ---------------------------------------------------------------- 规划

    /**
     * 从通道快照推导目录树。纯函数，不碰库。
     *
     * <p>父子关系优先取 {@code ParentID}，取不到再取 {@code BusinessGroupID}——国标里虚拟组织的
     * ParentID 指向业务分组、业务分组的 ParentID 指向平台自身，这条链天然成立；BusinessGroupID
     * 是各家填法不一时的兜底。两者都解析不到容器节点的，一律挂设备根节点。</p>
     */
    static CatalogTreePlan planTree(String deviceIdentification, String deviceName, List<VideoChannel> channels) {
        Map<String, CatalogItem> items = collectItems(channels);
        Map<String, DeviceGroupTypeEnum> groupTypes = classifyGroups(deviceIdentification, items);
        if (groupTypes.isEmpty()) {
            // 目录是平的：不造根节点，也就没有任何自动分组，交给清理分支把历史行收干净。
            return new CatalogTreePlan(List.of(), Map.of());
        }

        // 值一律填成"某个分组编号"或"设备编号"，不留 null：null 在落库侧会被当成顶层分组，
        // 而这里的语义是"挂设备根节点"。
        Map<String, String> parents = new LinkedHashMap<>();
        for (String identification : groupTypes.keySet()) {
            String parent = resolveParent(identification, items.get(identification), groupTypes);
            parents.put(identification, parent == null ? deviceIdentification : parent);
        }
        breakCycles(deviceIdentification, parents);

        List<GroupNode> groups = new ArrayList<>();
        groups.add(new GroupNode(deviceIdentification, displayName(deviceName, deviceIdentification),
                DeviceGroupTypeEnum.DEVICE_ROOT.getValue(), null));
        groupTypes.keySet().stream()
                .sorted(Comparator.comparingInt((String id) -> depthOf(id, parents))
                        .thenComparing(Comparator.naturalOrder()))
                .forEach(id -> groups.add(new GroupNode(id,
                        displayName(items.get(id).name(), id),
                        groupTypes.get(id).getValue(),
                        parents.get(id))));

        Map<String, String> channelToGroup = new LinkedHashMap<>();
        for (CatalogItem item : items.values()) {
            if (groupTypes.containsKey(item.identification())
                    || item.identification().equals(deviceIdentification)) {
                continue;
            }
            String parent = resolveParent(item.identification(), item, groupTypes);
            channelToGroup.put(item.identification(), parent == null ? deviceIdentification : parent);
        }
        return new CatalogTreePlan(List.copyOf(groups), Map.copyOf(channelToGroup));
    }

    private static Map<String, CatalogItem> collectItems(List<VideoChannel> channels) {
        Map<String, CatalogItem> items = new LinkedHashMap<>();
        if (channels == null) {
            return items;
        }
        for (VideoChannel channel : channels) {
            if (channel == null || StrUtil.isBlank(channel.getChannelIdentification())) {
                continue;
            }
            VideoChannelExtendParams extend = parseExtendParams(channel);
            items.put(channel.getChannelIdentification(), new CatalogItem(
                    channel.getChannelIdentification(),
                    channel.getChannelName(),
                    extend == null ? null : StrUtil.trimToNull(extend.getParentId()),
                    extend == null ? null : StrUtil.trimToNull(extend.getBusinessGroupId()),
                    extend != null && "1".equals(StrUtil.trimToNull(extend.getParental()))));
        }
        return items;
    }

    /** extend_params 是协议兜底字段，历史行里可能是任何东西，解析失败按"没有层级信息"处理。 */
    private static VideoChannelExtendParams parseExtendParams(VideoChannel channel) {
        try {
            return VideoChannelExtendParams.fromJson(channel.getExtendParams());
        } catch (Exception malformed) {
            log.warn("[目录分组] 跳过无法解析的通道扩展参数: channel={}, error={}",
                    channel.getChannelIdentification(), malformed.getMessage());
            return null;
        }
    }

    /**
     * 挑出容器节点。
     *
     * <p>判据一是国标类型码（215 业务分组 / 216 虚拟组织）和 CivilCode 长度（6 或 8 位行政区划）。
     * 判据二兜底：条目自己声明 {@code Parental=1}、并且确实被同目录里别的条目当作父节点引用——
     * 最常见的是挂在下级平台下面的 NVR，它的类型码是 131/132 而不是 215/216，只认判据一的话
     * 它下面的摄像机会全部散到根上。</p>
     *
     * <p>设备自身那条目录项不作为分组：它就是设备根节点。</p>
     */
    private static Map<String, DeviceGroupTypeEnum> classifyGroups(String deviceIdentification,
                                                                   Map<String, CatalogItem> items) {
        Set<String> referencedAsParent = new HashSet<>();
        for (CatalogItem item : items.values()) {
            addIfKnownPeer(referencedAsParent, item.parentId(), item.identification(), items);
            addIfKnownPeer(referencedAsParent, item.businessGroupId(), item.identification(), items);
        }
        Map<String, DeviceGroupTypeEnum> groupTypes = new LinkedHashMap<>();
        for (CatalogItem item : items.values()) {
            if (item.identification().equals(deviceIdentification)) {
                continue;
            }
            DeviceGroupTypeEnum type = classify(item.identification());
            if (type == null && item.parental() && referencedAsParent.contains(item.identification())) {
                type = DeviceGroupTypeEnum.CUSTOM;
            }
            if (type != null) {
                groupTypes.put(item.identification(), type);
            }
        }
        return groupTypes;
    }

    private static void addIfKnownPeer(Set<String> target, String candidate, String self,
                                       Map<String, CatalogItem> items) {
        if (candidate != null && !candidate.equals(self) && items.containsKey(candidate)) {
            target.add(candidate);
        }
    }

    /** 按国标编号结构判断容器类型；不是容器返回 {@code null}。 */
    static DeviceGroupTypeEnum classify(String identification) {
        if (StrUtil.isBlank(identification) || !isDigits(identification)) {
            return null;
        }
        if (identification.length() == GB_ID_LENGTH) {
            String typeCode = identification.substring(10, 13);
            if (TYPE_CODE_BUSINESS_GROUP.equals(typeCode)) {
                return DeviceGroupTypeEnum.BUSINESS_GROUP;
            }
            if (TYPE_CODE_VIRTUAL_ORGANIZATION.equals(typeCode)) {
                return DeviceGroupTypeEnum.VIRTUAL_ORGANIZATION;
            }
            return null;
        }
        // 目录里出现的非 20 位纯数字编号就是 CivilCode：6 位到区县、8 位到基层单位。
        return identification.length() == 6 || identification.length() == 8
                ? DeviceGroupTypeEnum.CIVIL_CODE : null;
    }

    /** 国标编号只能是数字，不能借用通用数值判定：那些会放过正负号、小数点和科学计数法。 */
    private static boolean isDigits(String text) {
        for (int index = 0; index < text.length(); index++) {
            if (!Character.isDigit(text.charAt(index))) {
                return false;
            }
        }
        return true;
    }

    /** 返回父容器节点编号；解析不到返回 {@code null}，由调用方理解为"挂设备根节点"。 */
    private static String resolveParent(String identification, CatalogItem item,
                                        Map<String, DeviceGroupTypeEnum> groupTypes) {
        if (item == null) {
            return null;
        }
        if (isUsableParent(item.parentId(), identification, groupTypes)) {
            return item.parentId();
        }
        return isUsableParent(item.businessGroupId(), identification, groupTypes)
                ? item.businessGroupId() : null;
    }

    private static boolean isUsableParent(String candidate, String self,
                                          Map<String, DeviceGroupTypeEnum> groupTypes) {
        return candidate != null && !candidate.equals(self) && groupTypes.containsKey(candidate);
    }

    /** 走不通的祖先链（自环、互指、超深）就地截断，节点改挂设备根节点。 */
    private static void breakCycles(String deviceIdentification, Map<String, String> parents) {
        for (String identification : new ArrayList<>(parents.keySet())) {
            Set<String> visited = new LinkedHashSet<>();
            String cursor = identification;
            while (cursor != null && visited.add(cursor) && visited.size() <= MAX_TREE_DEPTH) {
                cursor = parents.get(cursor);
            }
            if (cursor != null) {
                log.warn("[目录分组] 祖先链成环或超深，改挂设备根节点: device={}, node={}, chain={}",
                        deviceIdentification, identification, visited);
                parents.put(identification, deviceIdentification);
            }
        }
    }

    /** 祖先链长度，只用于保证父节点排在子节点前面。链路已由 {@link #breakCycles} 保证有限。 */
    private static int depthOf(String identification, Map<String, String> parents) {
        int depth = 1;
        String cursor = parents.get(identification);
        while (cursor != null && depth <= MAX_TREE_DEPTH) {
            depth++;
            cursor = parents.get(cursor);
        }
        return depth;
    }

    private static String displayName(String preferred, String fallback) {
        return StrUtil.isBlank(preferred) ? fallback : preferred;
    }

    // ---------------------------------------------------------------- 落库

    private int applyPlan(String deviceIdentification, CatalogTreePlan plan) {
        List<VideoDeviceGroup> owned = videoDeviceGroupManager.listBySourceDeviceIdentification(deviceIdentification);
        Map<String, VideoDeviceGroup> bySourceKey = new LinkedHashMap<>();
        for (VideoDeviceGroup group : owned) {
            // 同一来源键出现多行（历史软删或并发写）只认第一条，其余当作陈旧行走清理。
            bySourceKey.putIfAbsent(group.getSourceGroupIdentification(), group);
        }

        Map<String, VideoDeviceGroup> persisted = new LinkedHashMap<>();
        for (GroupNode node : plan.groups()) {
            VideoDeviceGroup parent = node.parentIdentification() == null
                    ? null : persisted.get(node.parentIdentification());
            persisted.put(node.identification(),
                    upsertGroup(deviceIdentification, node, parent, bySourceKey.get(node.identification())));
        }

        Set<Long> ownedGroupIds = new HashSet<>();
        owned.forEach(group -> ownedGroupIds.add(group.getId()));
        persisted.values().forEach(group -> ownedGroupIds.add(group.getId()));

        int relations = reconcileRelations(deviceIdentification, plan, persisted, ownedGroupIds);

        Set<Long> keptIds = new HashSet<>();
        persisted.values().forEach(group -> keptIds.add(group.getId()));
        int removed = removeStaleGroups(owned, keptIds);

        log.info("[目录分组] 同步完成: device={}, 分组={}, 关联={}, 清理分组={}",
                deviceIdentification, persisted.size(), relations, removed);
        return persisted.size();
    }

    private VideoDeviceGroup upsertGroup(String deviceIdentification, GroupNode node,
                                         VideoDeviceGroup parent, VideoDeviceGroup existing) {
        Long parentId = parent == null ? null : parent.getId();
        int level = parent == null ? 1 : levelOf(parent) + 1;
        if (existing == null) {
            VideoDeviceGroup entity = new VideoDeviceGroup();
            entity.setGroupName(node.name());
            entity.setParentId(parentId);
            entity.setGroupType(node.groupType());
            entity.setSortOrder(0);
            entity.setGroupLevel(level);
            entity.setEnable(true);
            entity.setSourceDeviceIdentification(deviceIdentification);
            entity.setSourceGroupIdentification(node.identification());
            videoDeviceGroupManager.save(entity);
            // 路径由主键拼成，只能在拿到 id 之后回填。
            entity.setGroupPath(pathOf(parent, entity.getId()));
            videoDeviceGroupManager.updateById(entity);
            return entity;
        }
        String path = pathOf(parent, existing.getId());
        VideoDeviceGroup update = new VideoDeviceGroup();
        update.setId(existing.getId());
        update.setGroupName(node.name());
        update.setParentId(parentId);
        update.setGroupType(node.groupType());
        update.setGroupLevel(level);
        update.setGroupPath(path);
        videoDeviceGroupManager.updateById(update);
        // 同一轮里子节点要读父节点的 path/level，内存视图必须跟着走。
        existing.setParentId(parentId);
        existing.setGroupLevel(level);
        existing.setGroupPath(path);
        return existing;
    }

    private static int levelOf(VideoDeviceGroup group) {
        return group.getGroupLevel() == null ? 1 : group.getGroupLevel();
    }

    private static String pathOf(VideoDeviceGroup parent, Long id) {
        if (parent == null) {
            return "/" + id;
        }
        String parentPath = StrUtil.isBlank(parent.getGroupPath()) ? "/" + parent.getId() : parent.getGroupPath();
        return parentPath + "/" + id;
    }

    /**
     * 对齐通道与分组的关联。
     *
     * <p>只动本设备名下、且落在自动分组里的关联行：用户手工建的分组里的关联一行不碰。
     * 通道换了父节点就改 group_id，通道从目录里消失就删关联行。</p>
     */
    private int reconcileRelations(String deviceIdentification, CatalogTreePlan plan,
                                   Map<String, VideoDeviceGroup> persisted, Set<Long> ownedGroupIds) {
        Map<String, VideoDeviceGroupRelation> existing = new LinkedHashMap<>();
        List<Long> duplicates = new ArrayList<>();
        for (VideoDeviceGroupRelation relation : videoDeviceGroupRelationManager
                .listByDeviceIdentification(deviceIdentification)) {
            if (!ownedGroupIds.contains(relation.getGroupId())
                    || StrUtil.isBlank(relation.getChannelIdentification())) {
                continue;
            }
            if (existing.putIfAbsent(relation.getChannelIdentification(), relation) != null) {
                duplicates.add(relation.getId());
            }
        }

        int kept = 0;
        for (Map.Entry<String, String> entry : plan.channelToGroup().entrySet()) {
            // 计划里的分组编号必定已落库；取不到只可能是目录是平的（persisted 为空），此时不建关联。
            VideoDeviceGroup group = persisted.get(entry.getValue());
            if (group == null) {
                continue;
            }
            VideoDeviceGroupRelation current = existing.remove(entry.getKey());
            if (current == null) {
                VideoDeviceGroupRelation relation = new VideoDeviceGroupRelation();
                relation.setGroupId(group.getId());
                relation.setDeviceIdentification(deviceIdentification);
                relation.setChannelIdentification(entry.getKey());
                relation.setSortOrder(0);
                videoDeviceGroupRelationManager.save(relation);
            } else if (!group.getId().equals(current.getGroupId())) {
                VideoDeviceGroupRelation update = new VideoDeviceGroupRelation();
                update.setId(current.getId());
                update.setGroupId(group.getId());
                videoDeviceGroupRelationManager.updateById(update);
            }
            kept++;
        }

        List<Long> obsolete = new ArrayList<>(duplicates);
        existing.values().forEach(relation -> obsolete.add(relation.getId()));
        if (!obsolete.isEmpty()) {
            videoDeviceGroupRelationManager.removeByIds(obsolete);
        }
        return kept;
    }

    /**
     * 清掉本设备名下已经不在目录里的分组。
     *
     * <p>深的先删，且只删空的：还挂着关联行或子分组的一律留着。用户可能把别的设备手工放进过
     * 自动分组，那种行不属于本次同步的管辖范围，不能连坐删掉。留下的空壳会在下一轮变空之后自然消失。</p>
     */
    private int removeStaleGroups(List<VideoDeviceGroup> owned, Set<Long> keptIds) {
        List<VideoDeviceGroup> stale = owned.stream()
                .filter(group -> !keptIds.contains(group.getId()))
                .sorted(Comparator.comparingInt(VideoCatalogGroupSyncServiceImpl::levelOf).reversed())
                .toList();
        int removed = 0;
        for (VideoDeviceGroup group : stale) {
            if (!videoDeviceGroupRelationManager.listByGroupId(group.getId()).isEmpty()
                    || !videoDeviceGroupManager.listByParentId(group.getId()).isEmpty()) {
                log.info("[目录分组] 分组已不在目录里但仍有内容，保留: device={}, group={}, name={}",
                        group.getSourceDeviceIdentification(), group.getId(), group.getGroupName());
                continue;
            }
            videoDeviceGroupManager.removeById(group.getId());
            removed++;
        }
        return removed;
    }

    // ---------------------------------------------------------------- 模型

    /** 目录里的一条 Item，只保留建树用得上的字段。 */
    record CatalogItem(String identification, String name, String parentId,
                       String businessGroupId, boolean parental) {
    }

    /** 计划中的一个分组节点。{@code parentIdentification} 为空表示挂设备根节点。 */
    record GroupNode(String identification, String name, Integer groupType, String parentIdentification) {
    }

    /**
     * 一棵待落库的目录树。
     *
     * @param groups         按层级升序排列，第一个必定是设备根节点；为空表示目录是平的
     * @param channelToGroup 通道编号 → 所属分组编号；挂设备根节点的取设备国标编号本身
     */
    record CatalogTreePlan(List<GroupNode> groups, Map<String, String> channelToGroup) {
    }
}
