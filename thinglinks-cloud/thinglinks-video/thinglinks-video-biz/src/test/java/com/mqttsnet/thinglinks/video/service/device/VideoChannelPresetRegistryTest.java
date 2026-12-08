package com.mqttsnet.thinglinks.video.service.device;

import com.mqttsnet.thinglinks.video.entity.device.VideoChannelPreset;
import com.mqttsnet.thinglinks.video.enumeration.device.PresetSourceEnum;
import com.mqttsnet.thinglinks.video.manager.device.VideoChannelPresetManager;
import com.mqttsnet.thinglinks.video.service.device.impl.VideoChannelPresetServiceImpl;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelPresetResultVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 预置位登记簿的覆盖语义。
 *
 * <p>这张表存在的理由是名字：国标的 PTZCmd 根本不传预置位名称，名字只可能在平台侧。
 * 所以"同步"这个动作的分寸很关键——既要把设备上的真实情况覆盖进来，又不能把用户
 * 起的名字冲掉。</p>
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
class VideoChannelPresetRegistryTest {

    private static final String DEVICE = "34020000001320000001";
    private static final String CHANNEL = "34020000001310000001";

    @Test
    void syncInsertsPresetsTheRegistryHasNotSeenBefore() {
        Fixture f = fixture();
        when(f.manager.listByChannel(DEVICE, CHANNEL)).thenReturn(List.of(), List.of());

        f.service.replaceFromDevice(DEVICE, CHANNEL,
                List.of(devicePreset("1", 1, "大门")));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<VideoChannelPreset>> inserted = ArgumentCaptor.forClass(List.class);
        verify(f.manager).saveBatch(inserted.capture());
        VideoChannelPreset row = inserted.getValue().get(0);
        assertEquals("1", row.getPresetToken());
        assertEquals(1, row.getPresetId());
        assertEquals("大门", row.getPresetName());
        assertEquals(PresetSourceEnum.DEVICE.getValue(), row.getPresetSource());
    }

    /**
     * 国标的 PresetList 经常只回编号不回名字，照单覆盖会把用户起的名字清空，
     * 而这张表存在的全部意义就是那个名字。
     */
    @Test
    void syncKeepsThePlatformNameWhenTheDeviceReturnsNone() {
        Fixture f = fixture();
        VideoChannelPreset existing = registryRow(9L, "1", 1, "大门");
        when(f.manager.listByChannel(DEVICE, CHANNEL)).thenReturn(List.of(existing), List.of(existing));

        f.service.replaceFromDevice(DEVICE, CHANNEL, List.of(devicePreset("1", 1, null)));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<VideoChannelPreset>> updated = ArgumentCaptor.forClass(List.class);
        verify(f.manager).updateBatchById(updated.capture());
        assertEquals("大门", updated.getValue().get(0).getPresetName());
    }

    /** 设备给了名字就以设备为准：ONVIF 的名字存在设备上，那边才是权威。 */
    @Test
    void syncTakesTheDeviceNameWhenItHasOne() {
        Fixture f = fixture();
        VideoChannelPreset existing = registryRow(9L, "1", 1, "旧名字");
        when(f.manager.listByChannel(DEVICE, CHANNEL)).thenReturn(List.of(existing), List.of(existing));

        f.service.replaceFromDevice(DEVICE, CHANNEL, List.of(devicePreset("1", 1, "新名字")));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<VideoChannelPreset>> updated = ArgumentCaptor.forClass(List.class);
        verify(f.manager).updateBatchById(updated.capture());
        assertEquals("新名字", updated.getValue().get(0).getPresetName());
    }

    /** 设备上已经没有的位必须清掉：留在页面上点一次失败一次，比看不见更糟。 */
    @Test
    void syncRemovesPresetsTheDeviceNoLongerHas() {
        Fixture f = fixture();
        VideoChannelPreset stale = registryRow(11L, "7", 7, "已删掉的位");
        when(f.manager.listByChannel(DEVICE, CHANNEL)).thenReturn(List.of(stale), List.of());

        f.service.replaceFromDevice(DEVICE, CHANNEL, List.of());

        verify(f.manager).removeByIds(List.of(11L));
    }

    /** ONVIF 的 token 不保证是数字，解析不出编号时留空，不编造一个。 */
    @Test
    void nonNumericTokenLeavesThePresetIdEmptyInsteadOfInventingOne() {
        Fixture f = fixture();
        when(f.manager.getByToken(DEVICE, CHANNEL, "PresetToken-7")).thenReturn(Optional.empty());

        f.service.upsertFromPlatform(DEVICE, CHANNEL, "PresetToken-7", "西南角");

        ArgumentCaptor<VideoChannelPreset> saved = ArgumentCaptor.forClass(VideoChannelPreset.class);
        verify(f.manager).save(saved.capture());
        assertNull(saved.getValue().getPresetId(), "非数字 token 不能凭空得到一个编号");
        assertEquals(PresetSourceEnum.PLATFORM.getValue(), saved.getValue().getPresetSource());
    }

    /**
     * 改名不该把来源从"设备同步"退回"平台设置"：设备上确实有这一位是更强的事实，
     * 退回去会让页面把一个真实存在的位标成只是平台记了一笔。
     */
    @Test
    void renamingASyncedPresetDoesNotDowngradeItsSource() {
        Fixture f = fixture();
        VideoChannelPreset synced = registryRow(9L, "1", 1, "大门");
        synced.setPresetSource(PresetSourceEnum.DEVICE.getValue());
        when(f.manager.getByToken(DEVICE, CHANNEL, "1")).thenReturn(Optional.of(synced));

        f.service.upsertFromPlatform(DEVICE, CHANNEL, "1", "正门");

        ArgumentCaptor<VideoChannelPreset> updated = ArgumentCaptor.forClass(VideoChannelPreset.class);
        verify(f.manager).updateById(updated.capture());
        assertEquals("正门", updated.getValue().getPresetName());
        assertEquals(PresetSourceEnum.DEVICE.getValue(), updated.getValue().getPresetSource());
    }

    /** 登记簿里没有的位不能悄悄改名成功，否则页面会显示一个设备上并不存在的名字。 */
    @Test
    void renamingAnUnknownPresetReportsFailureInsteadOfCreatingOne() {
        Fixture f = fixture();
        when(f.manager.getByToken(anyString(), anyString(), anyString())).thenReturn(Optional.empty());

        assertFalse(f.service.rename(DEVICE, CHANNEL, "99", "不存在"));
        verify(f.manager, never()).save(any(VideoChannelPreset.class));
    }

    private Fixture fixture() {
        VideoChannelPresetManager manager = mock(VideoChannelPresetManager.class);
        VideoChannelPresetServiceImpl service = new VideoChannelPresetServiceImpl();
        ReflectionTestUtils.setField(service, "superManager", manager);
        return new Fixture(service, manager);
    }

    private record Fixture(VideoChannelPresetServiceImpl service, VideoChannelPresetManager manager) {
    }

    private VideoChannelPresetResultVO devicePreset(String token, Integer presetId, String name) {
        return VideoChannelPresetResultVO.builder()
                .presetToken(token).presetId(presetId).presetName(name).build();
    }

    private VideoChannelPreset registryRow(Long id, String token, Integer presetId, String name) {
        VideoChannelPreset row = new VideoChannelPreset()
                .setDeviceIdentification(DEVICE)
                .setChannelIdentification(CHANNEL)
                .setPresetToken(token)
                .setPresetId(presetId)
                .setPresetName(name)
                .setPresetSource(PresetSourceEnum.PLATFORM.getValue());
        row.setId(id);
        return row;
    }
}
