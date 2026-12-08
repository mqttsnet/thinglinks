package com.mqttsnet.thinglinks.video.jt1078.cmd;

import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078PtzCommands;
import com.mqttsnet.thinglinks.video.jt1078.sdk.Jt1078GatewayAdapter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Description:
 * JT/T 1078 控制指令发送器。
 * 封装远程抓拍和回放控制（暂停/恢复/倍速/拖拽）等控制类指令的发送逻辑。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Jt1078ControlCommander {

    /** 未指定速度时的默认云台速度，取一个字节量程的中间值。 */
    private static final int DEFAULT_ROTATE_SPEED = 128;

    /** 云台速度上限，报文里只有一个字节。 */
    private static final int MAX_SPEED = 255;

    private final Jt1078GatewayAdapter gatewayAdapter;

    /**
     * 远程抓拍。
     *
     * @param simNumber 终端SIM卡号
     * @param channelNo 逻辑通道号
     * @param count     抓拍张数
     * @return 是否发送成功
     */
    public boolean capture(String simNumber, Integer channelNo, Integer count) {
        ArgumentAssert.notBlank(simNumber, "simNumber不能为空");
        ArgumentAssert.notNull(channelNo, "channelNo不能为空");
        ArgumentAssert.notNull(count, "count不能为空");
        log.info("[JT1078] 远程抓拍: simNumber={}, channelNo={}, count={}", simNumber, channelNo, count);
        return gatewayAdapter.sendCaptureRequest(simNumber, channelNo, count);
    }

    /**
     * 回放控制（暂停/恢复/倍速/拖拽等）。
     *
     * @param simNumber   终端SIM卡号
     * @param channelNo   逻辑通道号
     * @param controlType 控制类型（0-正常播放，1-暂停，2-结束，3-快进，4-关键帧快退，5-拖动，6-关键帧播放）
     * @param speed       快进/快退倍数（controlType=3或4时有效）
     * @return 是否发送成功
     */
    /**
     * 云台旋转（0x9301）。
     *
     * @param simNumber 终端SIM卡号
     * @param channelNo 逻辑通道号
     * @param direction 方向，取 {@code Jt1078PtzCommands.ROTATE_*}
     * @param speed     速度 0-255，越界按边界截断
     * @return 是否发送成功
     */
    public boolean ptzRotate(String simNumber, Integer channelNo, byte direction, Integer speed) {
        assertTarget(simNumber, channelNo);
        int clamped = clampSpeed(speed);
        log.info("[JT1078] 云台旋转: simNumber={}, channelNo={}, direction={}, speed={}",
                simNumber, channelNo, direction, clamped);
        return gatewayAdapter.sendPtzRotate(simNumber, channelNo, direction, clamped);
    }

    /**
     * 云台停止：走旋转指令、方向填停止。
     *
     * @param simNumber 终端SIM卡号
     * @param channelNo 逻辑通道号
     * @return 是否发送成功
     */
    public boolean ptzStop(String simNumber, Integer channelNo) {
        assertTarget(simNumber, channelNo);
        log.info("[JT1078] 云台停止: simNumber={}, channelNo={}", simNumber, channelNo);
        return gatewayAdapter.sendPtzRotate(simNumber, channelNo, Jt1078PtzCommands.ROTATE_STOP, 0);
    }

    /**
     * 云台变倍（0x9306）。
     *
     * @param simNumber 终端SIM卡号
     * @param channelNo 逻辑通道号
     * @param zoomIn    true 放大、false 缩小
     * @return 是否发送成功
     */
    public boolean ptzZoom(String simNumber, Integer channelNo, boolean zoomIn) {
        assertTarget(simNumber, channelNo);
        log.info("[JT1078] 云台变倍: simNumber={}, channelNo={}, zoomIn={}", simNumber, channelNo, zoomIn);
        return gatewayAdapter.sendPtzZoom(simNumber, channelNo,
                zoomIn ? Jt1078PtzCommands.ADJUST_INCREASE : Jt1078PtzCommands.ADJUST_DECREASE);
    }

    /**
     * 云台调焦（0x9302）。
     *
     * @param simNumber 终端SIM卡号
     * @param channelNo 逻辑通道号
     * @param far       true 调远、false 调近
     * @return 是否发送成功
     */
    public boolean ptzFocus(String simNumber, Integer channelNo, boolean far) {
        assertTarget(simNumber, channelNo);
        log.info("[JT1078] 云台调焦: simNumber={}, channelNo={}, far={}", simNumber, channelNo, far);
        return gatewayAdapter.sendPtzFocus(simNumber, channelNo,
                far ? Jt1078PtzCommands.ADJUST_INCREASE : Jt1078PtzCommands.ADJUST_DECREASE);
    }

    /**
     * 云台光圈（0x9303）。
     *
     * @param simNumber 终端SIM卡号
     * @param channelNo 逻辑通道号
     * @param larger    true 调大、false 调小
     * @return 是否发送成功
     */
    public boolean ptzIris(String simNumber, Integer channelNo, boolean larger) {
        assertTarget(simNumber, channelNo);
        log.info("[JT1078] 云台光圈: simNumber={}, channelNo={}, larger={}", simNumber, channelNo, larger);
        return gatewayAdapter.sendPtzIris(simNumber, channelNo,
                larger ? Jt1078PtzCommands.ADJUST_INCREASE : Jt1078PtzCommands.ADJUST_DECREASE);
    }

    /**
     * 云台雨刷（0x9304）。
     *
     * @param simNumber 终端SIM卡号
     * @param channelNo 逻辑通道号
     * @param on        true 开、false 关
     * @return 是否发送成功
     */
    public boolean ptzWiper(String simNumber, Integer channelNo, boolean on) {
        assertTarget(simNumber, channelNo);
        log.info("[JT1078] 云台雨刷: simNumber={}, channelNo={}, on={}", simNumber, channelNo, on);
        return gatewayAdapter.sendPtzWiper(simNumber, channelNo, on);
    }

    /**
     * 红外补光（0x9305）。
     *
     * @param simNumber 终端SIM卡号
     * @param channelNo 逻辑通道号
     * @param on        true 开、false 关
     * @return 是否发送成功
     */
    public boolean ptzInfrared(String simNumber, Integer channelNo, boolean on) {
        assertTarget(simNumber, channelNo);
        log.info("[JT1078] 红外补光: simNumber={}, channelNo={}, on={}", simNumber, channelNo, on);
        return gatewayAdapter.sendPtzInfrared(simNumber, channelNo, on);
    }

    private void assertTarget(String simNumber, Integer channelNo) {
        ArgumentAssert.notBlank(simNumber, "simNumber不能为空");
        ArgumentAssert.notNull(channelNo, "channelNo不能为空");
    }

    /**
     * 速度只有一个字节，越界按边界截断而不是抛错——云台速度是个体感参数，
     * 上层传 300 的意图显然是「最快」，为此让整条指令失败没有意义。
     */
    private int clampSpeed(Integer speed) {
        if (speed == null) {
            return DEFAULT_ROTATE_SPEED;
        }
        return Math.max(0, Math.min(MAX_SPEED, speed));
    }

    public boolean playbackControl(String simNumber, Integer channelNo,
                                   Integer controlType, Integer speed) {
        ArgumentAssert.notBlank(simNumber, "simNumber不能为空");
        ArgumentAssert.notNull(channelNo, "channelNo不能为空");
        ArgumentAssert.notNull(controlType, "controlType不能为空");
        log.info("[JT1078] 回放控制: simNumber={}, channelNo={}, controlType={}, speed={}",
                simNumber, channelNo, controlType, speed);
        return gatewayAdapter.sendPlaybackControl(simNumber, channelNo, controlType,
                speed != null ? speed : 0);
    }
}
