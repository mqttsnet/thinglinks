package com.mqttsnet.thinglinks.video.service.group.impl;

import com.mqttsnet.thinglinks.video.dto.device.config.VideoChannelExtendParams;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.enumeration.device.DeviceGroupTypeEnum;
import com.mqttsnet.thinglinks.video.service.group.impl.VideoCatalogGroupSyncServiceImpl.CatalogTreePlan;
import com.mqttsnet.thinglinks.video.service.group.impl.VideoCatalogGroupSyncServiceImpl.GroupNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 目录树推导的用例。只测纯函数，不碰库。
 *
 * <p>对端是不受信的一方：ParentID 可以自指、互指、指向不存在的节点，类型码可以不按国标填。
 * 这些都不该让同步转不出来或者建出一棵错树。</p>
 *
 * @author mqttsnet
 * @since 2026-09-10
 */
class CatalogGroupTreePlanTest {

    private static final String DEVICE = "34020000002000000001";
    private static final String BUSINESS_GROUP = "34020000002150000001";
    private static final String VIRTUAL_ORG = "34020000002160000001";
    private static final String CAMERA = "34020000001320000001";
    private static final String CAMERA_2 = "34020000001320000002";

    @Test
    @DisplayName("目录里一个容器节点都没有：不建根节点，也不建任何关联")
    void flatCatalogPlansNothing() {
        CatalogTreePlan plan = VideoCatalogGroupSyncServiceImpl.planTree(DEVICE, "前端平台",
                List.of(channel(CAMERA, "球机1", null, null, false),
                        channel(CAMERA_2, "球机2", null, null, false)));

        assertTrue(plan.groups().isEmpty(), "平铺目录不该造出分组");
        assertTrue(plan.channelToGroup().isEmpty(), "没有分组就不该有关联");
    }

    @Test
    @DisplayName("业务分组 → 虚拟组织 → 通道：三层树按层级排序，父节点排在子节点前")
    void buildsThreeLevelTree() {
        CatalogTreePlan plan = VideoCatalogGroupSyncServiceImpl.planTree(DEVICE, "前端平台",
                List.of(channel(VIRTUAL_ORG, "一号楼", BUSINESS_GROUP, BUSINESS_GROUP, true),
                        channel(BUSINESS_GROUP, "园区业务", DEVICE, null, true),
                        channel(CAMERA, "球机1", VIRTUAL_ORG, BUSINESS_GROUP, false)));

        List<GroupNode> groups = plan.groups();
        assertEquals(3, groups.size());
        assertEquals(DEVICE, groups.get(0).identification(), "第一个必须是设备根节点");
        assertEquals(DeviceGroupTypeEnum.DEVICE_ROOT.getValue(), groups.get(0).groupType());
        assertEquals("前端平台", groups.get(0).name());
        assertNull(groups.get(0).parentIdentification(), "根节点没有父");

        assertEquals(BUSINESS_GROUP, groups.get(1).identification(), "业务分组必须排在虚拟组织前");
        assertEquals(DeviceGroupTypeEnum.BUSINESS_GROUP.getValue(), groups.get(1).groupType());
        assertEquals(DEVICE, groups.get(1).parentIdentification(), "ParentID 指向设备自身即挂根");

        assertEquals(VIRTUAL_ORG, groups.get(2).identification());
        assertEquals(DeviceGroupTypeEnum.VIRTUAL_ORGANIZATION.getValue(), groups.get(2).groupType());
        assertEquals(BUSINESS_GROUP, groups.get(2).parentIdentification());

        assertEquals(Map.of(CAMERA, VIRTUAL_ORG), plan.channelToGroup(), "通道优先跟 ParentID");
    }

    @Test
    @DisplayName("ParentID 指向目录里没有的节点：通道退回设备根节点，不丢")
    void unresolvedParentFallsBackToDeviceRoot() {
        CatalogTreePlan plan = VideoCatalogGroupSyncServiceImpl.planTree(DEVICE, "前端平台",
                List.of(channel(BUSINESS_GROUP, "园区业务", null, null, true),
                        channel(CAMERA, "球机1", "34020000002160009999", null, false)));

        assertEquals(Map.of(CAMERA, DEVICE), plan.channelToGroup());
    }

    @Test
    @DisplayName("ParentID 缺失时用 BusinessGroupID 兜底")
    void businessGroupIdIsTheFallbackParent() {
        CatalogTreePlan plan = VideoCatalogGroupSyncServiceImpl.planTree(DEVICE, "前端平台",
                List.of(channel(BUSINESS_GROUP, "园区业务", null, null, true),
                        channel(CAMERA, "球机1", null, BUSINESS_GROUP, false)));

        assertEquals(Map.of(CAMERA, BUSINESS_GROUP), plan.channelToGroup());
    }

    @Test
    @DisplayName("6 位 CivilCode 是行政区划节点")
    void civilCodeBecomesAdministrativeGroup() {
        CatalogTreePlan plan = VideoCatalogGroupSyncServiceImpl.planTree(DEVICE, "前端平台",
                List.of(channel("340200", "芜湖市", null, null, true),
                        channel(CAMERA, "球机1", "340200", null, false)));

        assertEquals(DeviceGroupTypeEnum.CIVIL_CODE.getValue(), byId(plan).get("340200").groupType());
        assertEquals(Map.of(CAMERA, "340200"), plan.channelToGroup());
    }

    @Test
    @DisplayName("类型码不是 215/216 但被当作父节点引用且自称有子设备：按容器处理（下级平台下面的 NVR）")
    void referencedParentalNodeBecomesContainer() {
        String nvr = "34020000001310000001";
        CatalogTreePlan plan = VideoCatalogGroupSyncServiceImpl.planTree(DEVICE, "前端平台",
                List.of(channel(nvr, "一号 NVR", null, null, true),
                        channel(CAMERA, "球机1", nvr, null, false)));

        assertEquals(DeviceGroupTypeEnum.CUSTOM.getValue(), byId(plan).get(nvr).groupType());
        assertEquals(Map.of(CAMERA, nvr), plan.channelToGroup());
    }

    @Test
    @DisplayName("自称有子设备但没人引用它：仍是普通通道，不造空分组")
    void parentalWithoutChildrenStaysChannel() {
        String nvr = "34020000001310000001";
        CatalogTreePlan plan = VideoCatalogGroupSyncServiceImpl.planTree(DEVICE, "前端平台",
                List.of(channel(nvr, "一号 NVR", null, null, true)));

        assertTrue(plan.groups().isEmpty());
    }

    @Test
    @DisplayName("ParentID 指向自己：不成环，节点挂根")
    void selfReferenceIsIgnored() {
        CatalogTreePlan plan = VideoCatalogGroupSyncServiceImpl.planTree(DEVICE, "前端平台",
                List.of(channel(BUSINESS_GROUP, "园区业务", BUSINESS_GROUP, null, true),
                        channel(CAMERA, "球机1", BUSINESS_GROUP, null, false)));

        assertEquals(DEVICE, byId(plan).get(BUSINESS_GROUP).parentIdentification());
    }

    @Test
    @Timeout(5)
    @DisplayName("两个容器节点互指成环：能收敛，不死循环")
    void mutualCycleIsBroken() {
        CatalogTreePlan plan = VideoCatalogGroupSyncServiceImpl.planTree(DEVICE, "前端平台",
                List.of(channel(BUSINESS_GROUP, "甲", VIRTUAL_ORG, null, true),
                        channel(VIRTUAL_ORG, "乙", BUSINESS_GROUP, null, true),
                        channel(CAMERA, "球机1", VIRTUAL_ORG, null, false)));

        Map<String, GroupNode> groups = byId(plan);
        assertEquals(3, groups.size(), "两个容器加一个根");
        long rooted = groups.values().stream()
                .filter(node -> DEVICE.equals(node.parentIdentification()))
                .count();
        assertTrue(rooted >= 1, "环上至少有一个节点被截断到根: " + groups);
    }

    @Test
    @DisplayName("设备自身那条目录项既不是分组也不是通道")
    void selfItemIsNeitherGroupNorChannel() {
        CatalogTreePlan plan = VideoCatalogGroupSyncServiceImpl.planTree(DEVICE, "前端平台",
                List.of(channel(DEVICE, "平台自身", null, null, true),
                        channel(BUSINESS_GROUP, "园区业务", DEVICE, null, true),
                        channel(CAMERA, "球机1", BUSINESS_GROUP, null, false)));

        assertEquals(2, plan.groups().size(), "只该有根节点和业务分组");
        assertEquals(Map.of(CAMERA, BUSINESS_GROUP), plan.channelToGroup());
    }

    @Test
    @DisplayName("设备名为空时根节点用国标编号命名")
    void rootFallsBackToIdentificationWhenNameBlank() {
        CatalogTreePlan plan = VideoCatalogGroupSyncServiceImpl.planTree(DEVICE, "  ",
                List.of(channel(BUSINESS_GROUP, null, null, null, true),
                        channel(CAMERA, "球机1", BUSINESS_GROUP, null, false)));

        Map<String, GroupNode> groups = byId(plan);
        assertEquals(DEVICE, groups.get(DEVICE).name());
        assertEquals(BUSINESS_GROUP, groups.get(BUSINESS_GROUP).name(), "分组名为空也回落编号");
    }

    @Test
    @DisplayName("extend_params 不是合法 JSON：当作没有层级信息，不影响其它条目")
    void malformedExtendParamsDoesNotBreakTheBatch() {
        VideoChannel broken = new VideoChannel();
        broken.setChannelIdentification(CAMERA_2);
        broken.setChannelName("球机2");
        broken.setExtendParams("not-json");

        CatalogTreePlan plan = VideoCatalogGroupSyncServiceImpl.planTree(DEVICE, "前端平台",
                List.of(channel(BUSINESS_GROUP, "园区业务", null, null, true),
                        channel(CAMERA, "球机1", BUSINESS_GROUP, null, false),
                        broken));

        assertEquals(BUSINESS_GROUP, plan.channelToGroup().get(CAMERA));
        assertEquals(DEVICE, plan.channelToGroup().get(CAMERA_2), "解析不出层级就挂根");
    }

    @Test
    @DisplayName("空编号、空列表都不炸")
    void toleratesBlankAndEmptyInput() {
        VideoChannel blank = new VideoChannel();
        blank.setChannelIdentification("  ");

        assertTrue(VideoCatalogGroupSyncServiceImpl.planTree(DEVICE, "x", List.of()).groups().isEmpty());
        assertTrue(VideoCatalogGroupSyncServiceImpl.planTree(DEVICE, "x", null).groups().isEmpty());
        assertTrue(VideoCatalogGroupSyncServiceImpl.planTree(DEVICE, "x", List.of(blank)).groups().isEmpty());
    }

    @Test
    @DisplayName("容器类型识别：215/216/6 位/8 位是容器，其余不是")
    void classifyCoversTheGbEncodingRules() {
        assertEquals(DeviceGroupTypeEnum.BUSINESS_GROUP,
                VideoCatalogGroupSyncServiceImpl.classify("34020000002150000001"));
        assertEquals(DeviceGroupTypeEnum.VIRTUAL_ORGANIZATION,
                VideoCatalogGroupSyncServiceImpl.classify("34020000002160000001"));
        assertEquals(DeviceGroupTypeEnum.CIVIL_CODE,
                VideoCatalogGroupSyncServiceImpl.classify("340200"));
        assertEquals(DeviceGroupTypeEnum.CIVIL_CODE,
                VideoCatalogGroupSyncServiceImpl.classify("34020000"));
        assertNull(VideoCatalogGroupSyncServiceImpl.classify("34020000001320000001"), "摄像机不是容器");
        assertNull(VideoCatalogGroupSyncServiceImpl.classify("34020000002000000001"), "中心服务器不是容器");
        assertNull(VideoCatalogGroupSyncServiceImpl.classify("3402000000215000000A"), "非纯数字不认");
        assertNull(VideoCatalogGroupSyncServiceImpl.classify("-340200"), "带符号不认");
        assertNull(VideoCatalogGroupSyncServiceImpl.classify("34020"), "长度不合规不认");
        assertNull(VideoCatalogGroupSyncServiceImpl.classify(null));
        assertNull(VideoCatalogGroupSyncServiceImpl.classify("  "));
    }

    private static Map<String, GroupNode> byId(CatalogTreePlan plan) {
        Map<String, GroupNode> groups = plan.groups().stream()
                .collect(Collectors.toMap(GroupNode::identification, Function.identity()));
        assertNotNull(groups);
        return groups;
    }

    private static VideoChannel channel(String identification, String name, String parentId,
                                        String businessGroupId, boolean parental) {
        VideoChannel channel = new VideoChannel();
        channel.setChannelIdentification(identification);
        channel.setChannelName(name);
        channel.setExtendParams(VideoChannelExtendParams.builder()
                .parentId(parentId)
                .businessGroupId(businessGroupId)
                .parental(parental ? "1" : "0")
                .build()
                .toJsonString());
        return channel;
    }
}
