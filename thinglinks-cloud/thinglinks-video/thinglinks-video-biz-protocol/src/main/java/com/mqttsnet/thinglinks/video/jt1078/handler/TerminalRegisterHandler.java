package com.mqttsnet.thinglinks.video.jt1078.handler;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageId;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808RegisterBody;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808Session;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/**
 * Description:
 * 终端注册 0x0100 的处理器。
 *
 * <p>注册只做身份确认并下发鉴权码，<b>不置设备在线</b>。
 * 按 JT/T 808 的流程，终端拿到鉴权码后还要发 0x0102 鉴权，
 * 鉴权通过才算真正接入——在注册阶段就置在线会让「注册成功但鉴权失败」的终端
 * 一直挂在线上。
 *
 * <p>平台采用「先建档后接入」：设备必须已存在于平台，未建档的终端一律拒绝，
 * 返回标准的 0x04「数据库中无该终端」。不做自动建档，
 * 否则任何知道手机号格式的连接都能在平台里凭空生成设备。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TerminalRegisterHandler implements Jt808MessageHandler {

    private final VideoDeviceService videoDeviceService;

    @Override
    public int supportedMessageId() {
        return Jt808MessageId.TERMINAL_REGISTER;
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

        Jt808RegisterBody body = Jt808RegisterBody.parse(
                message.getBody(), message.getHeader().isVersion2019());

        VideoDeviceResultVO device = videoDeviceService.getByDeviceIdentification(simNumber);
        if (device == null) {
            log.warn("[JT808] 终端未在平台建档，拒绝注册: sim={}, 制造商={}, 型号={}, remote={}",
                    simNumber, body.manufacturer(), body.model(), session.remoteAddress());
            session.send(Jt808Replies.registerReply(session, message,
                    Jt808Replies.REGISTER_TERMINAL_NOT_FOUND, null));
            return;
        }
        String authCode = resolveAuthCode(device, simNumber);
        log.info("[JT808] 终端注册成功: sim={}, 制造商={}, 型号={}, 终端ID={}, 车牌={}, remote={}",
                simNumber, body.manufacturer(), body.model(), body.terminalId(),
                body.plateNumber(), session.remoteAddress());
        session.send(Jt808Replies.registerReply(session, message,
                Jt808Replies.REGISTER_SUCCESS, authCode));
    }

    /**
     * 取设备的鉴权码。
     *
     * <p>未配置 {@code authSecret} 时回落为手机号本身。回落的意义是让设备开箱即用，
     * 代价是鉴权退化为「知道手机号即可接入」，因此生产环境应当为每台设备配置独立密钥。
     *
     * @param device    设备档案
     * @param simNumber 终端手机号
     * @return 鉴权码
     */
    static String resolveAuthCode(VideoDeviceResultVO device, String simNumber) {
        String secret = device.getAuthSecret();
        return (secret == null || secret.isBlank()) ? simNumber : secret;
    }
}
