package com.mqttsnet.thinglinks.video.jt1078.cmd;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078ConnectionManager;
import com.mqttsnet.thinglinks.video.jt1078.sdk.Jt1078GatewayAdapter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * Description:
 * JT/T 1078 播放指令发送器。
 * 封装实时音视频和历史视频回放的指令发送逻辑，
 * 内部校验终端在线状态后委托给 {@link Jt1078GatewayAdapter} 发送。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Jt1078PlayCommander {

    private final Jt1078GatewayAdapter gatewayAdapter;
    private final Jt1078ConnectionManager connectionManager;

    /**
     * 开始实时播放。
     *
     * @param simNumber      终端SIM卡号
     * @param channelNo      逻辑通道号
     * @param streamType     码流类型（MAIN/SUB）
     * @param mediaServerIp  流媒体服务器IP
     * @param mediaServerPort 流媒体服务器端口
     * @return 是否发送成功
     */
    public boolean startRealPlay(String simNumber, Integer channelNo, String streamType,
                                 String mediaServerIp, Integer mediaServerPort) {
        ArgumentAssert.notBlank(simNumber, "simNumber不能为空");
        ArgumentAssert.notNull(channelNo, "channelNo不能为空");
        checkOnline(simNumber);
        log.info("[JT1078] 发起实时播放: simNumber={}, channelNo={}, streamType={}",
                simNumber, channelNo, streamType);
        return gatewayAdapter.sendRealPlayRequest(simNumber, channelNo, streamType,
                mediaServerIp, mediaServerPort);
    }

    /**
     * 停止实时播放。
     *
     * @param simNumber 终端SIM卡号
     * @param channelNo 逻辑通道号
     * @return 是否发送成功
     */
    public boolean stopRealPlay(String simNumber, Integer channelNo) {
        ArgumentAssert.notBlank(simNumber, "simNumber不能为空");
        ArgumentAssert.notNull(channelNo, "channelNo不能为空");
        log.info("[JT1078] 停止实时播放: simNumber={}, channelNo={}", simNumber, channelNo);
        // controlType=0 表示关闭音视频传输
        return gatewayAdapter.sendRealPlayControl(simNumber, channelNo, 0);
    }

    /**
     * 发起车内监听（0x9101，数据类型=3）。
     *
     * <p>单向：终端把车内声音送到平台，平台不回送。
     *
     * @param simNumber       终端SIM卡号
     * @param channelNo       逻辑通道号
     * @param mediaServerIp   平台媒体入流地址
     * @param mediaServerPort 平台媒体入流端口
     * @return 是否发送成功
     */
    public boolean startListen(String simNumber, Integer channelNo,
                               String mediaServerIp, Integer mediaServerPort) {
        checkOnline(simNumber);
        log.info("[JT1078] 发起车内监听: simNumber={}, channelNo={}", simNumber, channelNo);
        return gatewayAdapter.sendListenRequest(simNumber, channelNo, mediaServerIp, mediaServerPort);
    }

    /**
     * 发起双向对讲（0x9101，数据类型=2）。
     *
     * <p><b>只完成上行半程</b>：这条指令让终端把麦克风音频送到平台，坐席能听到车内。
     * 平台把坐席声音回送给终端的下行半程尚未实现，所以对讲能力位如实报 false——
     * 光下发这条指令，终端会等一路它永远收不到的音频。
     *
     * @param simNumber       终端SIM卡号
     * @param channelNo       逻辑通道号
     * @param mediaServerIp   平台媒体入流地址
     * @param mediaServerPort 平台媒体入流端口
     * @return 是否发送成功
     */
    public boolean startTalk(String simNumber, Integer channelNo,
                             String mediaServerIp, Integer mediaServerPort) {
        checkOnline(simNumber);
        log.info("[JT1078] 发起双向对讲: simNumber={}, channelNo={}", simNumber, channelNo);
        return gatewayAdapter.sendTalkRequest(simNumber, channelNo, mediaServerIp, mediaServerPort);
    }

    /**
     * 停止对讲 / 监听：与实时音视频共用 0x9102 的关闭控制。
     *
     * @param simNumber 终端SIM卡号
     * @param channelNo 逻辑通道号
     * @return 是否发送成功
     */
    public boolean stopTalk(String simNumber, Integer channelNo) {
        ArgumentAssert.notBlank(simNumber, "simNumber不能为空");
        ArgumentAssert.notNull(channelNo, "channelNo不能为空");
        log.info("[JT1078] 停止对讲/监听: simNumber={}, channelNo={}", simNumber, channelNo);
        return gatewayAdapter.sendRealPlayControl(simNumber, channelNo, 0);
    }

    /**
     * 开始历史视频回放。
     *
     * @param simNumber      终端SIM卡号
     * @param channelNo      逻辑通道号
     * @param startTime      回放起始时间
     * @param endTime        回放结束时间
     * @param mediaServerIp  流媒体服务器IP
     * @param mediaServerPort 流媒体服务器端口
     * @return 是否发送成功
     */
    public boolean startPlayback(String simNumber, Integer channelNo,
                                 LocalDateTime startTime, LocalDateTime endTime,
                                 String mediaServerIp, Integer mediaServerPort) {
        ArgumentAssert.notBlank(simNumber, "simNumber不能为空");
        ArgumentAssert.notNull(channelNo, "channelNo不能为空");
        ArgumentAssert.notNull(startTime, "startTime不能为空");
        ArgumentAssert.notNull(endTime, "endTime不能为空");
        checkOnline(simNumber);
        log.info("[JT1078] 发起历史回放: simNumber={}, channelNo={}, startTime={}, endTime={}",
                simNumber, channelNo, startTime, endTime);
        return gatewayAdapter.sendPlaybackRequest(simNumber, channelNo, startTime, endTime,
                mediaServerIp, mediaServerPort);
    }

    /**
     * 停止历史视频回放。
     *
     * @param simNumber 终端SIM卡号
     * @param channelNo 逻辑通道号
     * @return 是否发送成功
     */
    public boolean stopPlayback(String simNumber, Integer channelNo) {
        ArgumentAssert.notBlank(simNumber, "simNumber不能为空");
        ArgumentAssert.notNull(channelNo, "channelNo不能为空");
        log.info("[JT1078] 停止历史回放: simNumber={}, channelNo={}", simNumber, channelNo);
        // controlType=2 表示结束回放
        return gatewayAdapter.sendPlaybackControl(simNumber, channelNo, 2, 0);
    }

    /**
     * 校验终端是否在线。
     *
     * @param simNumber 终端SIM卡号
     */
    private void checkOnline(String simNumber) {
        if (!connectionManager.isOnline(simNumber)) {
            throw BizException.wrap("终端不在线: {}", simNumber);
        }
    }

    /**
     * 实际注入的网关适配器名称，供「接入协议」页面展示到底接的是哪一个。
     *
     * @return 适配器简名
     */
    public String adapterName() {
        return gatewayAdapter.getClass().getSimpleName();
    }
}
