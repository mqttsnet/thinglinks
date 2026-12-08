package com.mqttsnet.thinglinks.video.gb28181.cmd;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.enumeration.stream.StreamModeEnum;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SipCommandEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.source.SipCommandSentEventSource;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.session.SipDialogRegistry;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.sip.Dialog;
import javax.sip.header.CSeqHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.message.Request;
import java.time.LocalDateTime;
import java.util.concurrent.CompletableFuture;

/**
 * Description:
 * 播放命令发送器。
 * 负责构建和发送实时点播（Play）、录像回放（Playback）、
 * 录像下载（Download）相关的 SIP INVITE/BYE/INFO 命令。
 * <p>
 * 所有命令发送后通过 Event 通知结果。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PlayCommander {

    private final SipMessageBuilder sipMessageBuilder;
    private final SdpBuilder sdpBuilder;
    private final SIPSender sipSender;
    private final TenantSipConfigProvider tenantSipConfigProvider;
    private final SipCommandEventPublisher sipCommandEventPublisher;
    private final SipDialogRegistry sipDialogRegistry;

    /**
     * 发起实时点播 INVITE
     *
     * @param deviceIdentification    设备国标编号
     * @param channelIdentification   通道国标编号
     * @param deviceIp    设备 IP
     * @param devicePort  设备 SIP 端口
     * @param transport   传输协议（UDP/TCP）
     * @param streamMode  流传输模式
     * @param mediaIp     流媒体服务器 IP
     * @param rtpPort     RTP 接收端口
     * @param ssrc        SSRC 值
     * @param callId      CallIdHeader
     * @return SIP INVITE 请求
     */
    /**
     * 发送实时点播 INVITE（异步，等待设备 200 OK 响应）。
     * <p>
     * 相比同步版本，这里用 {@link SIPSender#transmitRequestAsync} 在发送前就订阅响应，
     * 调用方通过返回的 {@link CompletableFuture} 阻塞等待 200 OK 或超时。这样能避免
     * "INVITE 发出即返回成功" 导致前端看到 URL 却拉不到流的问题（Phase 2-1）。
     *
     * @param timeoutMs 等待响应的超时毫秒数（null 使用 {@code sip.timeout} 配置）
     * @return 一个 Future，收到 2xx/4xx/5xx 响应或超时时 complete
     */
    public CompletableFuture<SipSubscribe.EventResult<?>> playInvite(String deviceIdentification, String channelIdentification,
                                                                    String deviceIp, int devicePort,
                                                                    String transport, StreamModeEnum streamMode,
                                                                    String mediaIp, int rtpPort, String ssrc,
                                                                    CallIdHeader callId, Long timeoutMs) {
        try {
            TenantSipConfig tenantConfig = tenantSipConfigProvider.resolve();

            // [诊断] 打印出口地址，定位 Via/Contact/CallId 的 IP 与端口是怎么来的。
            // host/port 由 TenantSipConfigProvider 解析：sip.public-host/public-port 优先，
            // 留空才回落到 SipLayer 扫到的网卡地址与监听端口。
            log.info("[SIP出口诊断] deviceIdentification={}, tenantConfig.host(对外地址)={}, "
                            + "tenantConfig.port(对外端口)={}, tenantConfig.sipId={}, tenantConfig.domain={}",
                    deviceIdentification, tenantConfig.getHost(), tenantConfig.getPort(),
                    tenantConfig.getSipId(), tenantConfig.getDomain());

            String sdp = sdpBuilder.buildPlaySdp("Play", mediaIp, rtpPort, ssrc,
                    streamMode, deviceIdentification, channelIdentification);

            Request request = sipMessageBuilder.buildInviteRequest(
                    deviceIdentification, channelIdentification, deviceIp, devicePort,
                    sdp, transport, ssrc, callId, tenantConfig);

            // transmitRequestAsync 内部会：先 sipSubscribe.subscribe(callId+cseq) 再 doSend，
            // 避免响应到达快于订阅注册的竞态。
            CompletableFuture<SipSubscribe.EventResult<?>> future =
                    sipSender.transmitRequestAsync(tenantConfig.getEffectiveHost(), request, timeoutMs);

            log.info("发送实时点播INVITE(异步): deviceIdentification={}, channelIdentification={}, ssrc={}, callId={}, timeoutMs={}",
                    deviceIdentification, channelIdentification, ssrc, callId.getCallId(), timeoutMs);

            sipCommandEventPublisher.publishSipCommandSentEvent(
                    SipCommandSentEventSource.builder()
                            .commandType("PLAY")
                            .deviceIdentification(deviceIdentification)
                            .channelIdentification(channelIdentification)
                            .callId(callId.getCallId())
                            .sipMethod("INVITE")
                            .build());

            return future;
        } catch (Exception e) {
            log.error("发送实时点播INVITE失败: deviceIdentification={}, channelIdentification={}", deviceIdentification, channelIdentification, e);
            throw BizException.wrap("发送实时点播INVITE失败: " + e.getMessage());
        }
    }

    /**
     * 发起录像回放 INVITE
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param streamMode 流传输模式
     * @param mediaIp    流媒体服务器 IP
     * @param rtpPort    RTP 接收端口
     * @param ssrc       SSRC 值
     * @param callId     CallIdHeader
     * @param startTime  回放开始时间
     * @param endTime    回放结束时间
     * @return SIP INVITE 请求
     */
    public CompletableFuture<SipSubscribe.EventResult<?>> playbackInvite(
            String deviceIdentification, String channelIdentification,
            String deviceIp, int devicePort,
            String transport, StreamModeEnum streamMode,
            String mediaIp, int rtpPort, String ssrc,
            CallIdHeader callId,
            LocalDateTime startTime, LocalDateTime endTime,
            Long timeoutMs) {
        try {
            TenantSipConfig tenantConfig = tenantSipConfigProvider.resolve();

            String sdp = sdpBuilder.buildPlaybackSdp(mediaIp, rtpPort, ssrc,
                    streamMode, deviceIdentification, channelIdentification, startTime, endTime);

            Request request = sipMessageBuilder.buildInviteRequest(
                    deviceIdentification, channelIdentification, deviceIp, devicePort,
                    sdp, transport, ssrc, callId, tenantConfig);

            // 异步：等待 200 OK 后上层从 response 取 To-tag 存进 SsrcTransaction
            CompletableFuture<SipSubscribe.EventResult<?>> future =
                    sipSender.transmitRequestAsync(tenantConfig.getEffectiveHost(), request, timeoutMs);

            log.info("发送录像回放INVITE(异步): deviceIdentification={}, channelIdentification={}, ssrc={}, time={} ~ {}, timeoutMs={}",
                    deviceIdentification, channelIdentification, ssrc, startTime, endTime, timeoutMs);

            sipCommandEventPublisher.publishSipCommandSentEvent(
                    SipCommandSentEventSource.builder()
                            .commandType("PLAYBACK")
                            .deviceIdentification(deviceIdentification)
                            .channelIdentification(channelIdentification)
                            .callId(callId.getCallId())
                            .sipMethod("INVITE")
                            .build());

            return future;
        } catch (Exception e) {
            log.error("发送录像回放INVITE失败: deviceIdentification={}, channelIdentification={}", deviceIdentification, channelIdentification, e);
            throw BizException.wrap("发送录像回放INVITE失败: " + e.getMessage());
        }
    }

    /**
     * 发起录像下载 INVITE
     *
     * @param deviceIdentification    设备国标编号
     * @param channelIdentification   通道国标编号
     * @param deviceIp    设备 IP
     * @param devicePort  设备 SIP 端口
     * @param transport   传输协议
     * @param streamMode  流传输模式
     * @param mediaIp     流媒体服务器 IP
     * @param rtpPort     RTP 接收端口
     * @param ssrc        SSRC 值
     * @param callId      CallIdHeader
     * @param startTime   下载开始时间
     * @param endTime     下载结束时间
     * @param downloadSpeed 下载倍速
     * @return SIP INVITE 请求
     */
    public CompletableFuture<SipSubscribe.EventResult<?>> downloadInvite(
            String deviceIdentification, String channelIdentification,
            String deviceIp, int devicePort,
            String transport, StreamModeEnum streamMode,
            String mediaIp, int rtpPort, String ssrc,
            CallIdHeader callId,
            LocalDateTime startTime, LocalDateTime endTime,
            int downloadSpeed,
            Long timeoutMs) {
        try {
            TenantSipConfig tenantConfig = tenantSipConfigProvider.resolve();

            String sdp = sdpBuilder.buildDownloadSdp(mediaIp, rtpPort, ssrc,
                    streamMode, deviceIdentification, channelIdentification, startTime, endTime, downloadSpeed);

            Request request = sipMessageBuilder.buildInviteRequest(
                    deviceIdentification, channelIdentification, deviceIp, devicePort,
                    sdp, transport, ssrc, callId, tenantConfig);

            CompletableFuture<SipSubscribe.EventResult<?>> future =
                    sipSender.transmitRequestAsync(tenantConfig.getEffectiveHost(), request, timeoutMs);

            log.info("发送录像下载INVITE(异步): deviceIdentification={}, channelIdentification={}, ssrc={}, speed={}x, timeoutMs={}",
                    deviceIdentification, channelIdentification, ssrc, downloadSpeed, timeoutMs);

            sipCommandEventPublisher.publishSipCommandSentEvent(
                    SipCommandSentEventSource.builder()
                            .commandType("DOWNLOAD")
                            .deviceIdentification(deviceIdentification)
                            .channelIdentification(channelIdentification)
                            .callId(callId.getCallId())
                            .sipMethod("INVITE")
                            .build());

            return future;
        } catch (Exception e) {
            log.error("发送录像下载INVITE失败: deviceIdentification={}, channelIdentification={}", deviceIdentification, channelIdentification, e);
            throw BizException.wrap("发送录像下载INVITE失败: " + e.getMessage());
        }
    }

    /**
     * 发送 BYE 终止会话
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param callId     CallIdHeader
     */
    /**
     * 发送 BYE 终止会话（in-dialog）。
     *
     * <p>优先用 INVITE 建立的 dialog 发送：JAIN-SIP 开启了 AutomaticDialogSupport，
     * dialog 存在时自建 ClientTransaction 会被栈拒绝，BYE 根本发不出去，设备会一直推流。
     *
     * @param fromTag 仅退回手工拼装时使用；INVITE 请求的 From-tag（UAC 生成，dialog 内不变）
     * @param toTag   仅退回手工拼装时使用；INVITE 2xx 响应中的 To-tag（设备填入，dialog 内不变）
     * @param cseq    持久化会话的下一个序号；必须大于已发送的 INVITE 和 INFO 序号
     */
    public void bye(String deviceIdentification, String channelIdentification,
                    String deviceIp, int devicePort,
                    String transport, CallIdHeader callId,
                    String fromTag, String toTag, long cseq) {
        try {
            Dialog dialog = sipDialogRegistry.find(callId.getCallId());
            if (dialog != null) {
                Request request = dialog.createRequest(Request.BYE);
                // INFO 经独立事务发送，序号保存在业务会话中，Dialog 不会随之递增。
                // BYE 同时参考两个序号来源，避免落后于最后一次回放控制或 Dialog 自身。
                CSeqHeader sequence = (CSeqHeader) request.getHeader(CSeqHeader.NAME);
                sequence.setSeqNumber(Math.max(sequence.getSeqNumber(), cseq));
                sipSender.transmitInDialog(dialog, request);
                sipDialogRegistry.remove(callId.getCallId());
            } else {
                // dialog 只活在发出 INVITE 的那个进程里：平台重启过、或 2xx 当时没带 dialog，
                // 这里就找不到。此时栈里同样没有 dialog，手工拼装可以发出去，属于尽力而为。
                log.warn("[BYE] 未找到 dialog，退回手工拼装发送: deviceIdentification={}, callId={}",
                        deviceIdentification, callId.getCallId());
                TenantSipConfig tenantConfig = tenantSipConfigProvider.resolve();
                Request request = sipMessageBuilder.buildByeRequest(
                        deviceIdentification, channelIdentification, deviceIp, devicePort,
                        transport, callId, tenantConfig, fromTag, toTag, cseq);
                sipSender.transmitRequest(tenantConfig.getEffectiveHost(), request);
            }

            log.info("发送BYE: deviceIdentification={}, channelIdentification={}, callId={}, viaDialog={}",
                    deviceIdentification, channelIdentification, callId.getCallId(), dialog != null);

            sipCommandEventPublisher.publishSipCommandSentEvent(
                    SipCommandSentEventSource.builder()
                            .commandType("BYE")
                            .deviceIdentification(deviceIdentification)
                            .channelIdentification(channelIdentification)
                            .callId(callId.getCallId())
                            .sipMethod("BYE")
                            .build());
        } catch (Exception e) {
            log.error("发送BYE失败: deviceIdentification={}, channelIdentification={}", deviceIdentification, channelIdentification, e);
            throw BizException.wrap("发送BYE失败: " + e.getMessage());
        }
    }

    /**
     * 发送回放暂停 INFO
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param callId     CallIdHeader
     */
    public void playbackPause(String deviceIdentification, String channelIdentification,
                              String deviceIp, int devicePort,
                              String transport, CallIdHeader callId,
                              String fromTag, String toTag, long cseq) {
        sendPlaybackInfo(deviceIdentification, channelIdentification, deviceIp, devicePort,
                transport, callId, sipMessageBuilder.buildMansrtspPause(), "PAUSE", fromTag, toTag, cseq);
    }

    /**
     * 发送回放恢复 INFO
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param callId     CallIdHeader
     */
    public void playbackResume(String deviceIdentification, String channelIdentification,
                               String deviceIp, int devicePort,
                               String transport, CallIdHeader callId,
                               String fromTag, String toTag, long cseq) {
        sendPlaybackInfo(deviceIdentification, channelIdentification, deviceIp, devicePort,
                transport, callId, sipMessageBuilder.buildMansrtspResume(), "RESUME", fromTag, toTag, cseq);
    }

    /**
     * 发送回放倍速控制 INFO
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param callId     CallIdHeader
     * @param speed      播放倍速（0.25/0.5/1/2/4，以 double 原值下发）
     */
    public void playbackSpeed(String deviceIdentification, String channelIdentification,
                              String deviceIp, int devicePort,
                              String transport, CallIdHeader callId,
                              double speed,
                              String fromTag, String toTag, long cseq) {
        sendPlaybackInfo(deviceIdentification, channelIdentification, deviceIp, devicePort,
                transport, callId, sipMessageBuilder.buildMansrtspSpeed(speed), "SPEED:" + speed, fromTag, toTag, cseq);
    }

    /**
     * 发送回放拖拽 INFO
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param callId     CallIdHeader
     * @param seekTime   相对回放开始时间的偏移秒数（非负）
     */
    public void playbackSeek(String deviceIdentification, String channelIdentification,
                             String deviceIp, int devicePort,
                             String transport, CallIdHeader callId,
                             long seekTime,
                             String fromTag, String toTag, long cseq) {
        sendPlaybackInfo(deviceIdentification, channelIdentification, deviceIp, devicePort,
                transport, callId, sipMessageBuilder.buildMansrtspSeek(seekTime), "SEEK:" + seekTime, fromTag, toTag, cseq);
    }

    /**
     * 发送强制关键帧 INFO（GB/T 28181-2022）
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param callId     CallIdHeader
     */
    public void forceKeyFrame(String deviceIdentification, String channelIdentification,
                              String deviceIp, int devicePort,
                              String transport, CallIdHeader callId,
                              String fromTag, String toTag, long cseq) {
        sendPlaybackInfo(deviceIdentification, channelIdentification, deviceIp, devicePort,
                transport, callId, sipMessageBuilder.buildMansrtspForceKeyFrame(), "FORCE_KEY_FRAME", fromTag, toTag, cseq);
    }

    /**
     * 发送回放控制 INFO（通用方法，in-dialog）。
     *
     * @param fromTag 原 INVITE 的 From-tag
     * @param toTag   原 INVITE 2xx 响应的 To-tag
     * @param cseq    Dialog 内递增的 CSeq
     */
    private void sendPlaybackInfo(String deviceIdentification, String channelIdentification,
                                  String deviceIp, int devicePort,
                                  String transport, CallIdHeader callId,
                                  String mansrtspContent, String operation,
                                  String fromTag, String toTag, long cseq) {
        try {
            TenantSipConfig tenantConfig = tenantSipConfigProvider.resolve();

            Request request = sipMessageBuilder.buildInfoRequest(
                    deviceIdentification, channelIdentification, deviceIp, devicePort,
                    transport, callId, mansrtspContent, tenantConfig, fromTag, toTag, cseq);

            sipSender.transmitRequest(tenantConfig.getEffectiveHost(), request);

            log.info("发送回放控制INFO({}): deviceIdentification={}, channelIdentification={}, callId={}, fromTag={}, toTag={}, cseq={}",
                    operation, deviceIdentification, channelIdentification, callId.getCallId(), fromTag, toTag, cseq);

            sipCommandEventPublisher.publishSipCommandSentEvent(
                    SipCommandSentEventSource.builder()
                            .commandType("PLAYBACK_CONTROL")
                            .deviceIdentification(deviceIdentification)
                            .channelIdentification(channelIdentification)
                            .callId(callId.getCallId())
                            .sipMethod("INFO")
                            .build());
        } catch (Exception e) {
            log.error("发送回放控制INFO({})失败: deviceIdentification={}, channelIdentification={}",
                    operation, deviceIdentification, channelIdentification, e);
            throw BizException.wrap("发送回放控制INFO失败: " + e.getMessage());
        }
    }
}
