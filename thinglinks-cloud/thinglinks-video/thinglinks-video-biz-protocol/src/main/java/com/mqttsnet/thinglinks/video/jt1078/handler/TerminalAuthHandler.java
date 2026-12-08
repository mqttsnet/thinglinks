package com.mqttsnet.thinglinks.video.jt1078.handler;

import cn.hutool.core.date.DateUtil;

import java.time.LocalDateTime;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageId;
import com.mqttsnet.thinglinks.video.jt1078.event.publisher.Jt1078EventPublisher;
import com.mqttsnet.thinglinks.video.jt1078.event.source.Jt1078DeviceOnlineEventSource;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808Session;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808SessionRegistry;
import com.mqttsnet.thinglinks.video.dto.jt1078.Jt1078ConnectionInfo;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078ConnectionManager;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.utils.clock.VideoStatusEventClock;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/**
 * Description:
 * 终端鉴权 0x0102 的处理器。
 *
 * <p>鉴权通过才把终端登记为在线：登记会话、经 HLC CAS 置在线、发布上线事件。
 * 在线状态与 GB28181 走同一个写入口 {@code updateDeviceLiveness}，
 * 由事件时钟而非写库顺序定序。
 *
 * <p>鉴权失败会主动断链。JT/T 808 没有为鉴权失败定义专门的应答码，
 * 只能用通用应答的「失败」。若不断链，终端多半会持续重发鉴权，
 * 在平台侧堆积无效连接。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TerminalAuthHandler implements Jt808MessageHandler {

    private final VideoDeviceService videoDeviceService;
    private final Jt808SessionRegistry sessionRegistry;
    private final Jt1078EventPublisher eventPublisher;
    private final Jt1078ConnectionManager connectionManager;

    @Override
    public int supportedMessageId() {
        return Jt808MessageId.TERMINAL_AUTH;
    }

    @Override
    public boolean allowBeforeAuthentication() {
        return true;
    }

    @Override
    public void handle(Jt808Session session, Jt808Message message) {
        String simNumber = message.simNumber();
        session.bindSimNumber(simNumber);
        session.recordProtocolVersion(message.getHeader().isVersion2019());

        String presented = parseAuthCode(message.getBody(), message.getHeader().isVersion2019());
        VideoDeviceResultVO device = videoDeviceService.getByDeviceIdentification(simNumber);
        if (device == null) {
            log.warn("[JT808] 鉴权时未找到设备档案，断开连接: sim={}, remote={}",
                    simNumber, session.remoteAddress());
            session.send(Jt808Replies.commonReply(session, message, Jt808Replies.RESULT_FAILURE));
            session.getChannel().close();
            return;
        }
        String expected = TerminalRegisterHandler.resolveAuthCode(device, simNumber);
        if (!expected.equals(presented)) {
            log.warn("[JT808] 鉴权码不匹配，断开连接: sim={}, remote={}",
                    simNumber, session.remoteAddress());
            session.send(Jt808Replies.commonReply(session, message, Jt808Replies.RESULT_FAILURE));
            session.getChannel().close();
            return;
        }

        session.markAuthenticated();
        sessionRegistry.register(simNumber, session);
        session.send(Jt808Replies.commonReply(session, message, Jt808Replies.RESULT_SUCCESS));

        videoDeviceService.updateDeviceLiveness(
                simNumber, DateUtil.now(), true, VideoStatusEventClock.next());
        // 连接登记表是「能不能给这台终端下发指令」的判据（Jt1078PlayCommander 起播前要查）。
        // 只写 device.online_status 不够：那张表记的是设备状态，而下发要的是「此刻有没有活着的信令连接」。
        connectionManager.online(new Jt1078ConnectionInfo(
                simNumber, device.getDeviceName(), device.getChannelCount(),
                session.remoteHost(), session.remotePort(), LocalDateTime.now(),
                // 持有者由 Jt1078ConnectionManager 在写入时填本实例，这里不猜
                null));
        eventPublisher.publishDeviceOnlineEvent(Jt1078DeviceOnlineEventSource.builder()
                .simNumber(simNumber)
                .plateNumber(device.getDeviceName())
                .host(device.getHost())
                .port(device.getPort())
                .channelCount(device.getChannelCount())
                .build());
        log.info("[JT808] 终端鉴权通过，已上线: sim={}, remote={}, 在线终端数={}",
                simNumber, session.remoteAddress(), sessionRegistry.onlineCount());
    }

    /**
     * 解析鉴权消息体中的鉴权码。
     *
     * <p>两版消息体结构不同：2019 版首字节是鉴权码长度，其后才是鉴权码，
     * 再之后是 IMEI 与软件版本号；2013 版整个消息体就是鉴权码。
     * 按 2013 版去解 2019 版报文会把长度字节当成鉴权码首字符，鉴权必然失败。
     *
     * @param body        消息体
     * @param version2019 是否 2019 版
     * @return 鉴权码，消息体为空时返回空串
     */
    static String parseAuthCode(byte[] body, boolean version2019) {
        if (body == null || body.length == 0) {
            return "";
        }
        if (!version2019) {
            return new String(body, Jt808Message.CHARSET).trim();
        }
        int length = body[0] & 0xff;
        if (length == 0 || length > body.length - 1) {
            // 长度字段不可信时退回到「整体去掉首字节」，好过直接判失败。
            return new String(body, 1, body.length - 1, Jt808Message.CHARSET).trim();
        }
        return new String(body, 1, length, Jt808Message.CHARSET).trim();
    }
}
