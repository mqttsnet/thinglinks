package com.mqttsnet.thinglinks.video.service.stream.talk;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Description:
 * 按设备的接入协议挑对讲策略。
 *
 * <p>策略由 Spring 注入后建表，加一种协议只要再写一个实现并声明为 Bean——
 * 既不用改这里，也碰不到别的协议的实现。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
@Slf4j
@Component
public class TalkProtocolStrategyRegistry {

    private final VideoDeviceService videoDeviceService;

    private final Map<String, TalkProtocolStrategy> strategies;

    /**
     * @param videoDeviceService 用于读设备的接入协议
     * @param strategyList       Spring 注入的全部策略
     */
    public TalkProtocolStrategyRegistry(VideoDeviceService videoDeviceService,
                                        List<TalkProtocolStrategy> strategyList) {
        this.videoDeviceService = videoDeviceService;
        this.strategies = strategyList.stream()
                .collect(Collectors.toUnmodifiableMap(
                        strategy -> strategy.accessProtocol().toUpperCase(Locale.ROOT),
                        Function.identity()));
        log.info("[对讲] 注册协议策略 {} 种: {}", strategies.size(), strategies.keySet());
    }

    /**
     * 按会话记录的协议挑策略。
     *
     * @param session 对讲会话
     * @return 对应协议的策略
     */
    public TalkProtocolStrategy resolve(AudioBroadcastSession session) {
        // 会话里记着建立时的协议，用它而不是回查设备：设备的接入协议中途被改过，
        // 收尾也必须按会话当初那一套来，否则会拿国标的方式去收车载终端的资源。
        String protocol = session == null ? AccessProtocolEnum.GB28181.getValue()
                : session.resolvedAccessProtocol();
        TalkProtocolStrategy strategy = strategies.get(protocol.toUpperCase(Locale.ROOT));
        if (strategy == null) {
            throw BizException.wrap(
                    BusinessExceptionCode.VIDEO_TALK_CHANNEL_UNSUPPORTED.getCode(),
                    "该接入协议不支持对讲: " + protocol);
        }
        return strategy;
    }

    /**
     * 按设备编号挑策略。
     *
     * @param deviceIdentification 设备编号
     * @return 对应协议的策略
     */
    public TalkProtocolStrategy resolve(String deviceIdentification) {
        VideoDeviceResultVO device = videoDeviceService.getByDeviceIdentification(deviceIdentification);
        // 设备读不到、或没记录接入协议，一律按国标处理：拆分之前对讲本来就只有国标一条路。
        // 在这里提前抛错会把「设备不存在 / 通道不支持」这些更准确的错误码顶掉——
        // 那些判断在策略里，必须让它跑到。
        String protocol = (device == null || device.getAccessProtocol() == null
                || device.getAccessProtocol().isBlank())
                ? AccessProtocolEnum.GB28181.getValue()
                : device.getAccessProtocol();
        TalkProtocolStrategy strategy = strategies.get(protocol.toUpperCase(Locale.ROOT));
        if (strategy == null) {
            throw BizException.wrap(
                    BusinessExceptionCode.VIDEO_TALK_CHANNEL_UNSUPPORTED.getCode(),
                    "该接入协议不支持对讲: " + protocol);
        }
        return strategy;
    }
}
