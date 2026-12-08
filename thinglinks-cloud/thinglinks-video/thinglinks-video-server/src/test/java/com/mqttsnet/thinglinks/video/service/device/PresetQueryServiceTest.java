package com.mqttsnet.thinglinks.video.service.device;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.ErrorCodeEnum;
import com.mqttsnet.thinglinks.video.gb28181.cmd.QueryCommander;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.MessageSubscribe;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelPresetResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 国标预置位查询：把一对异步的 SIP 收发包成一次同步调用。
 *
 * <p>要钉住的核心是顺序——应答与请求只靠 SN 关联，订阅晚于发送时，回得快的设备
 * 那条应答会因为"没人在等"而被丢掉，调用方一路等到超时。</p>
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
class PresetQueryServiceTest {

    private static final String DEVICE = "34020000001320000001";
    private static final String CHANNEL = "34020000001310000001";

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    /** 订阅必须先于发送建立。 */
    @Test
    void subscriptionIsEstablishedBeforeTheQueryGoesOut() {
        Fixture f = fixture(onlineDevice());
        f.completeWith(presetList());

        f.service.listPresets(DEVICE, CHANNEL);

        InOrder order = inOrder(f.messageSubscribe, f.queryCommander);
        order.verify(f.messageSubscribe).subscribe(eq("PresetQuery"), anyString(), eq(DEVICE), anyLong());
        order.verify(f.queryCommander).presetQuery(eq(DEVICE), eq(CHANNEL), anyString(), anyInt(),
                anyString(), anyString());
    }

    @Test
    void presetListIsMappedToTheProtocolNeutralShape() {
        Fixture f = fixture(onlineDevice());
        f.completeWith(presetList());

        List<VideoChannelPresetResultVO> presets = f.service.listPresets(DEVICE, CHANNEL);

        assertEquals(2, presets.size());
        assertEquals("1", presets.get(0).getPresetToken());
        assertEquals(1, presets.get(0).getPresetId());
        assertEquals("大门", presets.get(0).getPresetName());
        // 国标不给名字是常态，这里不能编一个出来
        assertEquals("2", presets.get(1).getPresetToken());
        assertNull(presets.get(1).getPresetName());
    }

    /** 设备回了应答但一个预置位都没有，是合法结果，不是失败。 */
    @Test
    void anEmptyPresetListIsAnAnswerNotAFailure() {
        Fixture f = fixture(onlineDevice());
        f.completeWith(new JSONArray());

        assertTrue(f.service.listPresets(DEVICE, CHANNEL).isEmpty());
    }

    /** 离线设备直接拒掉，不占用一次 5 秒的等待窗口。 */
    @Test
    void anOfflineDeviceIsRefusedWithoutSendingAnything() {
        VideoDeviceResultVO offline = onlineDevice();
        offline.setOnlineStatus(false);
        Fixture f = fixture(offline);

        assertThrows(BizException.class, () -> f.service.listPresets(DEVICE, CHANNEL));
        verifyNoInteractions(f.queryCommander, f.messageSubscribe);
    }

    /**
     * 发送失败必须把订阅撤掉：留着的话这条订阅要一直占到超时才释放，
     * 而调用方早已经拿到异常返回了。
     */
    @Test
    void aFailedSendCancelsTheSubscriptionInsteadOfLeakingIt() {
        Fixture f = fixture(onlineDevice());
        when(f.queryCommander.nextQuerySn()).thenReturn("11");
        when(f.messageSubscribe.subscribe(anyString(), anyString(), anyString(), anyLong()))
                .thenReturn(new CompletableFuture<>());
        doThrow(BizException.wrap("发送失败")).when(f.queryCommander)
                .presetQuery(anyString(), anyString(), anyString(), anyInt(), anyString(), anyString());

        assertThrows(BizException.class, () -> f.service.listPresets(DEVICE, CHANNEL));
        verify(f.messageSubscribe).cancel(anyLong(), eq(DEVICE), eq("PresetQuery"), anyString());
    }

    private Fixture fixture(VideoDeviceResultVO device) {
        ContextUtil.setTenantId(7L);
        VideoDeviceService devices = mock(VideoDeviceService.class);
        QueryCommander queryCommander = mock(QueryCommander.class);
        MessageSubscribe messageSubscribe = mock(MessageSubscribe.class);
        when(devices.getByDeviceIdentification(DEVICE)).thenReturn(device);
        return new Fixture(new PresetQueryService(devices, queryCommander, messageSubscribe),
                queryCommander, messageSubscribe);
    }

    private record Fixture(PresetQueryService service,
                           QueryCommander queryCommander,
                           MessageSubscribe messageSubscribe) {

        void completeWith(JSONArray presetArray) {
            when(messageSubscribe.subscribe(anyString(), anyString(), anyString(), anyLong()))
                    .thenReturn(CompletableFuture.completedFuture(new MessageSubscribe.MsgResult(
                            ErrorCodeEnum.SUCCESS.getCode(), ErrorCodeEnum.SUCCESS.getMsg(), presetArray)));
            when(queryCommander.nextQuerySn()).thenReturn("11");
        }
    }

    private VideoDeviceResultVO onlineDevice() {
        VideoDeviceResultVO device = new VideoDeviceResultVO();
        device.setDeviceIdentification(DEVICE);
        device.setOnlineStatus(true);
        device.setHost("10.0.0.9");
        device.setPort(5060);
        device.setTransport("UDP");
        return device;
    }

    private JSONArray presetList() {
        JSONArray presets = new JSONArray();
        JSONObject first = new JSONObject();
        first.put("PresetID", "1");
        first.put("PresetName", "大门");
        presets.add(first);
        JSONObject second = new JSONObject();
        second.put("PresetID", "2");
        presets.add(second);
        return presets;
    }
}
