package com.mqttsnet.thinglinks.video.jt1078.handler;

import cn.hutool.core.date.DateUtil;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageId;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808Session;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078ConnectionManager;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.utils.clock.VideoStatusEventClock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/**
 * Description:
 * 终端心跳 0x0002 的处理器。
 *
 * <p>心跳只做两件事：刷新存活时间、回通用应答。
 * 存活写入走与 GB28181 相同的 HLC CAS 入口，
 * 超时置离线由独立的定时任务负责，心跳链路本身不做任何超时判断。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TerminalHeartbeatHandler implements Jt808MessageHandler {

    private final VideoDeviceService videoDeviceService;
    private final Jt1078ConnectionManager connectionManager;

    @Override
    public int supportedMessageId() {
        return Jt808MessageId.TERMINAL_HEARTBEAT;
    }

    @Override
    public void handle(Jt808Session session, Jt808Message message) {
        String simNumber = message.simNumber();
        videoDeviceService.updateDeviceLiveness(
                simNumber, DateUtil.now(), true, VideoStatusEventClock.next());
        connectionManager.refresh(simNumber);
        session.send(Jt808Replies.commonReply(session, message, Jt808Replies.RESULT_SUCCESS));
        log.debug("[JT808] 收到心跳: sim={}, remote={}", simNumber, session.remoteAddress());
    }
}
