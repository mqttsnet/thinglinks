package com.mqttsnet.thinglinks.video.service.group.impl;

import com.mqttsnet.thinglinks.video.dto.device.config.VideoChannelExtendParams;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.entity.group.VideoDeviceGroup;
import com.mqttsnet.thinglinks.video.entity.group.VideoDeviceGroupRelation;
import com.mqttsnet.thinglinks.video.enumeration.device.DeviceGroupTypeEnum;
import com.mqttsnet.thinglinks.video.manager.device.VideoChannelManager;
import com.mqttsnet.thinglinks.video.manager.group.VideoDeviceGroupManager;
import com.mqttsnet.thinglinks.video.manager.group.VideoDeviceGroupRelationManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 目录树落库的用例。
 *
 * <p>用一个内存替身顶掉两个 Manager：这里要验的是"同一份目录反复同步得到同一棵树"以及
 * "只动自己建的行"，这两件事都是跨多次调用的状态，用打桩单次返回值验不出来。</p>
 *
 * @author mqttsnet
 * @since 2026-09-10
 */
class CatalogGroupTreePersistenceTest {

    private static final String DEVICE = "34020000002000000001";
    private static final String BUSINESS_GROUP = "34020000002150000001";
    private static final String VIRTUAL_ORG = "34020000002160000001";
    private static final String CAMERA = "34020000001320000001";

    private FakeGroupStore groups;
    private FakeRelationStore relations;
    private VideoChannelManager channelManager;
    private VideoCatalogGroupSyncServiceImpl service;

    @BeforeEach
    void setUp() {
        groups = new FakeGroupStore();
        relations = new FakeRelationStore();
        channelManager = mock(VideoChannelManager.class);
        service = new VideoCatalogGroupSyncServiceImpl(channelManager, groups.manager, relations.manager);
    }

    @Test
    @DisplayName("首次同步：建出设备根节点、两级分组和通道关联，路径按主键拼")
    void firstSyncBuildsTheWholeTree() {
        givenCatalog(container(BUSINESS_GROUP, "园区业务", DEVICE),
                container(VIRTUAL_ORG, "一号楼", BUSINESS_GROUP),
                leaf(CAMERA, "球机1", VIRTUAL_ORG));

        assertEquals(3, service.syncFromCatalog(DEVICE, "前端平台"));

        VideoDeviceGroup root = groups.bySource(DEVICE);
        VideoDeviceGroup business = groups.bySource(BUSINESS_GROUP);
        VideoDeviceGroup virtual = groups.bySource(VIRTUAL_ORG);
        assertEquals(DeviceGroupTypeEnum.DEVICE_ROOT.getValue(), root.getGroupType());
        assertNull(root.getParentId());
        assertEquals(1, root.getGroupLevel());
        assertEquals("/" + root.getId(), root.getGroupPath());

        assertEquals(root.getId(), business.getParentId());
        assertEquals(2, business.getGroupLevel());
        assertEquals("/" + root.getId() + "/" + business.getId(), business.getGroupPath());

        assertEquals(business.getId(), virtual.getParentId());
        assertEquals(3, virtual.getGroupLevel());
        assertEquals("/" + root.getId() + "/" + business.getId() + "/" + virtual.getId(),
                virtual.getGroupPath());

        assertEquals(1, relations.live().size());
        VideoDeviceGroupRelation relation = relations.live().get(0);
        assertEquals(virtual.getId(), relation.getGroupId());
        assertEquals(DEVICE, relation.getDeviceIdentification());
        assertEquals(CAMERA, relation.getChannelIdentification());
        assertEquals(DEVICE, groups.bySource(DEVICE).getSourceDeviceIdentification());
    }

    @Test
    @DisplayName("同一份目录再同步一次：分组和关联都不新增，主键不变")
    void resyncIsIdempotent() {
        givenCatalog(container(BUSINESS_GROUP, "园区业务", DEVICE),
                leaf(CAMERA, "球机1", BUSINESS_GROUP));
        service.syncFromCatalog(DEVICE, "前端平台");
        Long rootId = groups.bySource(DEVICE).getId();
        Long groupId = groups.bySource(BUSINESS_GROUP).getId();
        Long relationId = relations.live().get(0).getId();

        assertEquals(2, service.syncFromCatalog(DEVICE, "前端平台"));

        assertEquals(2, groups.live().size(), "重复同步不该长出新分组");
        assertEquals(1, relations.live().size());
        assertEquals(rootId, groups.bySource(DEVICE).getId());
        assertEquals(groupId, groups.bySource(BUSINESS_GROUP).getId());
        assertEquals(relationId, relations.live().get(0).getId(), "关联行应被复用而不是删掉重建");
    }

    @Test
    @DisplayName("分组改名、通道换父：改的是同一行，不是删掉重建")
    void renameAndReparentUpdateInPlace() {
        givenCatalog(container(BUSINESS_GROUP, "园区业务", DEVICE),
                container(VIRTUAL_ORG, "一号楼", BUSINESS_GROUP),
                leaf(CAMERA, "球机1", VIRTUAL_ORG));
        service.syncFromCatalog(DEVICE, "前端平台");
        Long groupId = groups.bySource(BUSINESS_GROUP).getId();
        Long relationId = relations.live().get(0).getId();

        givenCatalog(container(BUSINESS_GROUP, "园区业务（改）", DEVICE),
                container(VIRTUAL_ORG, "一号楼", BUSINESS_GROUP),
                leaf(CAMERA, "球机1", BUSINESS_GROUP));
        service.syncFromCatalog(DEVICE, "前端平台");

        assertEquals("园区业务（改）", groups.bySource(BUSINESS_GROUP).getGroupName());
        assertEquals(groupId, groups.bySource(BUSINESS_GROUP).getId());
        assertEquals(1, relations.live().size());
        assertEquals(relationId, relations.live().get(0).getId());
        assertEquals(groups.bySource(BUSINESS_GROUP).getId(), relations.live().get(0).getGroupId());
    }

    @Test
    @DisplayName("目录变平：此前同步出来的分组和关联全部清掉")
    void flattenedCatalogClearsPreviousTree() {
        givenCatalog(container(BUSINESS_GROUP, "园区业务", DEVICE),
                leaf(CAMERA, "球机1", BUSINESS_GROUP));
        service.syncFromCatalog(DEVICE, "前端平台");
        assertEquals(2, groups.live().size());

        givenCatalog(leaf(CAMERA, "球机1", null));
        assertEquals(0, service.syncFromCatalog(DEVICE, "前端平台"));

        assertTrue(groups.live().isEmpty(), "目录平了就不该留下分组");
        assertTrue(relations.live().isEmpty());
    }

    @Test
    @DisplayName("通道从目录里消失：它的关联行删掉，空掉的分组一并回收")
    void vanishedChannelDropsItsRelationAndEmptyGroup() {
        givenCatalog(container(BUSINESS_GROUP, "园区业务", DEVICE),
                container(VIRTUAL_ORG, "一号楼", BUSINESS_GROUP),
                leaf(CAMERA, "球机1", VIRTUAL_ORG));
        service.syncFromCatalog(DEVICE, "前端平台");

        givenCatalog(container(BUSINESS_GROUP, "园区业务", DEVICE));
        service.syncFromCatalog(DEVICE, "前端平台");

        assertTrue(relations.live().isEmpty());
        assertNull(groups.bySource(VIRTUAL_ORG), "空掉的虚拟组织应被回收");
        assertNotNull(groups.bySource(BUSINESS_GROUP), "还在目录里的分组要留着");
    }

    @Test
    @DisplayName("分组不在目录里了但还挂着别的设备：保留，不连坐删掉别人的数据")
    void staleGroupWithForeignContentIsKept() {
        givenCatalog(container(BUSINESS_GROUP, "园区业务", DEVICE),
                leaf(CAMERA, "球机1", BUSINESS_GROUP));
        service.syncFromCatalog(DEVICE, "前端平台");
        Long groupId = groups.bySource(BUSINESS_GROUP).getId();
        relations.insertForeign(groupId, "34020000002000000009", "34020000001320000009");

        givenCatalog(leaf(CAMERA, "球机1", null));
        service.syncFromCatalog(DEVICE, "前端平台");

        assertNotNull(groups.bySource(BUSINESS_GROUP), "别的设备还挂在里面，不能删");
        assertEquals(1, relations.live().size(), "只该剩下别的设备那一行");
        assertEquals("34020000002000000009", relations.live().get(0).getDeviceIdentification());
    }

    @Test
    @DisplayName("用户自建分组里的关联一行不碰")
    void userCreatedGroupsAreNeverTouched() {
        Long manualGroupId = groups.insertManual("我的收藏夹");
        relations.insertForeign(manualGroupId, DEVICE, CAMERA);

        givenCatalog(container(BUSINESS_GROUP, "园区业务", DEVICE),
                leaf(CAMERA, "球机1", BUSINESS_GROUP));
        service.syncFromCatalog(DEVICE, "前端平台");

        assertNotNull(groups.byId(manualGroupId), "用户分组必须还在");
        assertEquals(2, relations.live().size(), "收藏夹里那一行 + 新建的自动关联");
        assertTrue(relations.live().stream().anyMatch(r -> manualGroupId.equals(r.getGroupId())),
                "收藏夹里的关联不该被同步删掉");
    }

    // ------------------------------------------------------------ 夹具

    private void givenCatalog(VideoChannel... channels) {
        when(channelManager.listByDeviceIdentification(DEVICE)).thenReturn(List.of(channels));
    }

    private static VideoChannel container(String identification, String name, String parentId) {
        return build(identification, name, parentId, true);
    }

    private static VideoChannel leaf(String identification, String name, String parentId) {
        return build(identification, name, parentId, false);
    }

    private static VideoChannel build(String identification, String name, String parentId, boolean parental) {
        VideoChannel channel = new VideoChannel();
        channel.setChannelIdentification(identification);
        channel.setChannelName(name);
        channel.setExtendParams(VideoChannelExtendParams.builder()
                .parentId(parentId)
                .parental(parental ? "1" : "0")
                .build()
                .toJsonString());
        return channel;
    }

    /** 分组表的内存替身：主键自增、逻辑删除按行标记。 */
    private static final class FakeGroupStore {
        private final AtomicLong sequence = new AtomicLong(1000L);
        private final Map<Long, VideoDeviceGroup> rows = new LinkedHashMap<>();
        private final VideoDeviceGroupManager manager = mock(VideoDeviceGroupManager.class);

        private FakeGroupStore() {
            doAnswer(call -> {
                VideoDeviceGroup entity = call.getArgument(0);
                entity.setId(sequence.incrementAndGet());
                entity.setDeleted(0);
                rows.put(entity.getId(), copy(entity));
                return true;
            }).when(manager).save(any(VideoDeviceGroup.class));

            doAnswer(call -> {
                VideoDeviceGroup patch = call.getArgument(0);
                VideoDeviceGroup stored = rows.get(patch.getId());
                if (stored == null) {
                    return false;
                }
                // MyBatis-Plus 的 updateById 默认忽略 null 字段，替身照抄这个语义。
                if (patch.getGroupName() != null) {
                    stored.setGroupName(patch.getGroupName());
                }
                if (patch.getParentId() != null) {
                    stored.setParentId(patch.getParentId());
                }
                if (patch.getGroupType() != null) {
                    stored.setGroupType(patch.getGroupType());
                }
                if (patch.getGroupLevel() != null) {
                    stored.setGroupLevel(patch.getGroupLevel());
                }
                if (patch.getGroupPath() != null) {
                    stored.setGroupPath(patch.getGroupPath());
                }
                return true;
            }).when(manager).updateById(any(VideoDeviceGroup.class));

            doAnswer(call -> {
                VideoDeviceGroup stored = rows.get((Long) call.getArgument(0));
                if (stored != null) {
                    stored.setDeleted(1);
                }
                return true;
            }).when(manager).removeById(any(Long.class));

            when(manager.listBySourceDeviceIdentification(anyString())).thenAnswer(call -> live().stream()
                    .filter(row -> call.getArgument(0).equals(row.getSourceDeviceIdentification()))
                    .map(FakeGroupStore::copy)
                    .toList());

            when(manager.listByParentId(any())).thenAnswer(call -> live().stream()
                    .filter(row -> java.util.Objects.equals(call.getArgument(0), row.getParentId()))
                    .map(FakeGroupStore::copy)
                    .toList());
        }

        private Long insertManual(String name) {
            VideoDeviceGroup entity = new VideoDeviceGroup();
            entity.setId(sequence.incrementAndGet());
            entity.setGroupName(name);
            entity.setGroupType(DeviceGroupTypeEnum.CUSTOM.getValue());
            entity.setGroupLevel(1);
            entity.setDeleted(0);
            rows.put(entity.getId(), entity);
            return entity.getId();
        }

        private List<VideoDeviceGroup> live() {
            return rows.values().stream().filter(row -> row.getDeleted() == null || row.getDeleted() == 0).toList();
        }

        private VideoDeviceGroup byId(Long id) {
            VideoDeviceGroup row = rows.get(id);
            return row == null || Integer.valueOf(1).equals(row.getDeleted()) ? null : row;
        }

        private VideoDeviceGroup bySource(String sourceGroupIdentification) {
            return live().stream()
                    .filter(row -> sourceGroupIdentification.equals(row.getSourceGroupIdentification()))
                    .findFirst()
                    .orElse(null);
        }

        /** {@code toBuilder()} 只覆盖本类字段，主键在父类 Entity 上，必须单独搬。 */
        private static VideoDeviceGroup copy(VideoDeviceGroup source) {
            VideoDeviceGroup target = source.toBuilder().build();
            target.setId(source.getId());
            return target;
        }
    }

    /** 关联表的内存替身。 */
    private static final class FakeRelationStore {
        private final AtomicLong sequence = new AtomicLong(2000L);
        private final Map<Long, VideoDeviceGroupRelation> rows = new LinkedHashMap<>();
        private final VideoDeviceGroupRelationManager manager = mock(VideoDeviceGroupRelationManager.class);

        private FakeRelationStore() {
            doAnswer(call -> {
                VideoDeviceGroupRelation entity = call.getArgument(0);
                entity.setId(sequence.incrementAndGet());
                entity.setDeleted(0);
                rows.put(entity.getId(), copy(entity));
                return true;
            }).when(manager).save(any(VideoDeviceGroupRelation.class));

            doAnswer(call -> {
                VideoDeviceGroupRelation patch = call.getArgument(0);
                VideoDeviceGroupRelation stored = rows.get(patch.getId());
                if (stored != null && patch.getGroupId() != null) {
                    stored.setGroupId(patch.getGroupId());
                }
                return true;
            }).when(manager).updateById(any(VideoDeviceGroupRelation.class));

            doAnswer(call -> {
                List<Long> ids = new ArrayList<>(call.getArgument(0));
                ids.forEach(id -> {
                    VideoDeviceGroupRelation stored = rows.get(id);
                    if (stored != null) {
                        stored.setDeleted(1);
                    }
                });
                return true;
            }).when(manager).removeByIds(any());

            when(manager.listByDeviceIdentification(anyString())).thenAnswer(call -> live().stream()
                    .filter(row -> call.getArgument(0).equals(row.getDeviceIdentification()))
                    .map(FakeRelationStore::copy)
                    .toList());

            when(manager.listByGroupId(any())).thenAnswer(call -> live().stream()
                    .filter(row -> java.util.Objects.equals(call.getArgument(0), row.getGroupId()))
                    .map(FakeRelationStore::copy)
                    .toList());
        }

        private void insertForeign(Long groupId, String deviceIdentification, String channelIdentification) {
            VideoDeviceGroupRelation entity = new VideoDeviceGroupRelation();
            entity.setId(sequence.incrementAndGet());
            entity.setGroupId(groupId);
            entity.setDeviceIdentification(deviceIdentification);
            entity.setChannelIdentification(channelIdentification);
            entity.setDeleted(0);
            rows.put(entity.getId(), entity);
        }

        private List<VideoDeviceGroupRelation> live() {
            return rows.values().stream().filter(row -> row.getDeleted() == null || row.getDeleted() == 0).toList();
        }

        private static VideoDeviceGroupRelation copy(VideoDeviceGroupRelation source) {
            VideoDeviceGroupRelation target = source.toBuilder().build();
            target.setId(source.getId());
            return target;
        }
    }
}
