package com.mqttsnet.thinglinks.video.event;

import com.mqttsnet.thinglinks.video.entity.group.VideoDeviceGroup;
import com.mqttsnet.thinglinks.video.entity.group.VideoDeviceGroupRelation;
import com.mqttsnet.thinglinks.video.event.listener.DeviceGroupDeviceDeletedListener;
import com.mqttsnet.thinglinks.video.event.source.VideoDeviceDeletedEventSource;
import com.mqttsnet.thinglinks.video.manager.group.VideoDeviceGroupManager;
import com.mqttsnet.thinglinks.video.manager.group.VideoDeviceGroupRelationManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 删设备时的分组清理。
 *
 * <p>设备删除后分组不清，设备分组树里就会留下一棵指向已删设备的子树。
 */
@ExtendWith(MockitoExtension.class)
class DeviceGroupDeviceDeletedListenerTest {

    private static final String DEVICE = "34020000001320000001";

    private VideoDeviceGroup group(long id, int level) {
        VideoDeviceGroup group = new VideoDeviceGroup();
        group.setId(id);
        group.setGroupLevel(level);
        group.setGroupName("g" + id);
        return group;
    }

    @Test
    void deletesOwnedGroupsDeepestFirstAfterUnbindingRelations() {
        VideoDeviceGroupManager groups = mock(VideoDeviceGroupManager.class);
        VideoDeviceGroupRelationManager relations = mock(VideoDeviceGroupRelationManager.class);
        // 设备根节点(1) → 业务分组(2) → 虚拟组织(3)
        when(groups.listBySourceDeviceIdentification(DEVICE))
                .thenReturn(List.of(group(1L, 1), group(2L, 2), group(3L, 3)));
        when(relations.listByGroupId(anyLong())).thenReturn(List.of());
        when(groups.listByParentId(anyLong())).thenReturn(List.of());

        new DeviceGroupDeviceDeletedListener(groups, relations)
                .onVideoDeviceDeleted(event());

        // 关系必须先断：分组不为空时一条都删不掉
        InOrder order = inOrder(relations, groups);
        order.verify(relations).removeByDeviceIdentification(DEVICE);
        // 深的先删，否则父分组会因为"还有子分组"而永远删不掉
        order.verify(groups).removeById(3L);
        order.verify(groups).removeById(2L);
        order.verify(groups).removeById(1L);
    }

    @Test
    void keepsGroupsThatStillHoldOtherContent() {
        VideoDeviceGroupManager groups = mock(VideoDeviceGroupManager.class);
        VideoDeviceGroupRelationManager relations = mock(VideoDeviceGroupRelationManager.class);
        when(groups.listBySourceDeviceIdentification(DEVICE)).thenReturn(List.of(group(7L, 1)));
        // 用户把别的设备手工放进过这个自动分组：不属于本次清理的管辖范围
        when(relations.listByGroupId(7L)).thenReturn(List.of(new VideoDeviceGroupRelation()));

        new DeviceGroupDeviceDeletedListener(groups, relations)
                .onVideoDeviceDeleted(event());

        verify(groups, never()).removeById(any());
    }

    @Test
    void missingDeviceIdentificationTouchesNothing() {
        VideoDeviceGroupManager groups = mock(VideoDeviceGroupManager.class);
        VideoDeviceGroupRelationManager relations = mock(VideoDeviceGroupRelationManager.class);

        new DeviceGroupDeviceDeletedListener(groups, relations).onVideoDeviceDeleted(
                new VideoDeviceDeletedEvent(VideoDeviceDeletedEventSource.builder()
                        .deviceId(1L).deviceIdentification("  ").build()));

        verify(relations, never()).removeByDeviceIdentification(anyString());
        verify(groups, never()).listBySourceDeviceIdentification(anyString());
    }

    private VideoDeviceDeletedEvent event() {
        return new VideoDeviceDeletedEvent(VideoDeviceDeletedEventSource.builder()
                .deviceId(101L)
                .deviceIdentification(DEVICE)
                .accessProtocol("GB28181")
                .build());
    }
}
