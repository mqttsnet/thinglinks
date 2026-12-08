package com.mqttsnet.thinglinks.video.service.stream;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.dto.gb28181.sip.SsrcTransaction;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.enumeration.stream.SsrcPrefixEnum;
import com.mqttsnet.thinglinks.video.enumeration.stream.StreamModeEnum;
import com.mqttsnet.thinglinks.video.gb28181.cmd.PlayCommander;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.PlaybackEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.StreamEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.source.PlaybackControlEventSource;
import com.mqttsnet.thinglinks.video.gb28181.event.source.PlaybackRequestedEventSource;
import com.mqttsnet.thinglinks.video.gb28181.event.source.StreamClosedEventSource;
import com.mqttsnet.thinglinks.video.gb28181.session.InviteSessionService;
import com.mqttsnet.thinglinks.video.gb28181.session.RtpPortService;
import com.mqttsnet.thinglinks.video.gb28181.session.SsrcNegotiationService;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import com.mqttsnet.thinglinks.video.service.stream.StreamInfoService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import gov.nist.javax.sip.message.SIPResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import org.springframework.stereotype.Service;

import javax.sip.ResponseEvent;
import javax.sip.SipFactory;
import javax.sip.header.CallIdHeader;
import javax.sip.header.HeaderFactory;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Description:
 * 录像回放核心业务服务。
 * 实现设备端录像回放流程，支持倍速/拖拽/暂停/恢复控制。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Service
@RequiredArgsConstructor
@DS(DsConstant.BASE_TENANT)
public class PlaybackService {

    private final VideoDeviceService videoDeviceService;
    private final PlaybackRequestGuard playbackRequestGuard;
    private final VideoMediaServerService videoMediaServerService;
    private final MediaNodeServiceFactory mediaNodeServiceFactory;
    private final SsrcPoolService ssrcPoolService;
    private final RtpPortService rtpPortService;
    private final InviteSessionService inviteSessionService;
    private final StreamInfoService streamInfoService;
    private final SsrcNegotiationService ssrcNegotiationService;
    private final PlayCommander playCommander;
    private final SIPSender sipSender;
    private final TenantSipConfigProvider tenantSipConfigProvider;
    private final StreamEventPublisher streamEventPublisher;
    private final PlaybackEventPublisher playbackEventPublisher;

    private static final String DEFAULT_APP = "rtp";

    /**
     * PLAYBACK INVITE 响应超时（毫秒）。
     * GB28181 回放 INVITE 包含时间区间的录像查询，设备可能需要额外时间检查磁盘，预留到 15s。
     */
    private static final long PLAYBACK_INVITE_TIMEOUT_MS = 15_000L;

    /**
     * 发起录像回放
     *
     * @param deviceIdentification  设备国标编号
     * @param channelIdentification 通道国标编号
     * @param startTime 回放开始时间
     * @param endTime   回放结束时间
     * @return 流信息
     */
    public StreamInfo playback(String deviceIdentification, String channelIdentification,
                                LocalDateTime startTime, LocalDateTime endTime) {
        VideoDeviceResultVO device = playbackRequestGuard.requireGbStart(
                deviceIdentification, channelIdentification, startTime, endTime, "回放");

        // 拦下"设备编号 == 平台 SIP 服务器编号"的自冲突配置（参见 PlayService.doPlay 同处注释）
        tenantSipConfigProvider.assertPlatformIdNotConflictWithDevice(deviceIdentification);

        VideoMediaServerResultDTO mediaServer = getMediaServer(device.getMediaIdentification());
        String mediaIdentification = mediaServer.getMediaIdentification();
        String ssrc = null;
        String streamId = null;
        int rtpPort = -1;
        // 只关闭本次调用亲自创建成功的 RTP server，避免误拆同 streamId 的其他会话。
        boolean rtpServerCreated = false;
        boolean inviteAccepted = false;
        boolean sessionCreated = false;
        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";
        CallIdHeader callId = null;
        String fromTag = null;
        String toTag = null;
        long inviteCseq = 0L;

        try {
            ssrc = ssrcPoolService.allocateSsrc(mediaIdentification, SsrcPrefixEnum.PLAYBACK, deviceIdentification, channelIdentification);
            rtpPort = rtpPortService.allocatePort(mediaIdentification, deviceIdentification, channelIdentification);
            streamId = ssrc;
            StreamModeEnum streamMode = StreamModeEnum.fromValue(
                    StrUtil.isNotBlank(device.getStreamMode()) ? device.getStreamMode() : "UDP"
            ).orElse(StreamModeEnum.UDP);

            MediaNodeService mediaNodeService = mediaNodeServiceFactory.getServiceByType(mediaServer.getType());
            var mediaServerEntity = convertToEntity(mediaServer);
            int tcpMode = switch (streamMode) {
                case TCP_PASSIVE -> 1;
                case TCP_ACTIVE -> 2;
                default -> 0;
            };
            int actualPort = mediaNodeService.createRtpServer(mediaServerEntity, streamId, ssrc, rtpPort, false, false, tcpMode);
            if (actualPort == -1) {
                throw BizException.wrap("创建RTP接收服务器失败");
            }
            rtpServerCreated = true;

            TenantSipConfig tenantConfig = tenantSipConfigProvider.resolve();
            callId = sipSender.getNewCallIdHeader(tenantConfig.getEffectiveHost(), transport);
            String sdpIp = StrUtil.isNotBlank(mediaServer.getSdpHost()) ? mediaServer.getSdpHost() : mediaServer.getHost();

            playbackEventPublisher.publishPlaybackRequestedEvent(PlaybackRequestedEventSource.builder()
                    .deviceIdentification(deviceIdentification).channelIdentification(channelIdentification).mediaIdentification(mediaIdentification)
                    .ssrc(ssrc).startTime(startTime).endTime(endTime).build());

            // 异步 INVITE + 等待设备 200 OK；非 2xx / 超时统一走外层 catch 释放资源
            CompletableFuture<SipSubscribe.EventResult<?>> inviteFuture = playCommander.playbackInvite(
                    deviceIdentification, channelIdentification, device.getHost(), device.getPort(),
                    transport, streamMode, sdpIp, actualPort, ssrc, callId,
                    startTime, endTime, PLAYBACK_INVITE_TIMEOUT_MS);
            SipSubscribe.EventResult<?> inviteResult = awaitInviteResponse(inviteFuture,
                    deviceIdentification, channelIdentification);
            inviteAccepted = true;

            // 提取 Dialog tags + CSeq（BYE/INFO 必须复用）；缺头或非法标识不落事务。
            ResponseEvent responseEvent = (ResponseEvent) inviteResult.event;
            SIPResponse response = (SIPResponse) responseEvent.getResponse();
            if (response.getFromHeader() == null || response.getToHeader() == null
                    || response.getCSeqHeader() == null) {
                throw BizException.wrap("回放 INVITE 2xx Dialog响应头不完整");
            }
            fromTag = response.getFromHeader().getTag();
            toTag = response.getToHeader().getTag();
            inviteCseq = response.getCSeqHeader().getSeqNumber();
            if (StrUtil.isBlank(fromTag) || StrUtil.isBlank(toTag) || inviteCseq <= 0) {
                throw BizException.wrap("回放 INVITE 2xx Dialog标识无效");
            }

            SsrcNegotiationService.InviteAnswer negotiated = ssrcNegotiationService.negotiate(
                    response, mediaServerEntity, streamId, ssrc,
                    SsrcNegotiationService.DeviceSdpProfile.from(device));
            TcpActiveRtpConnector.connectIfRequired(
                    streamMode, mediaNodeService, mediaServerEntity, streamId, negotiated);

            SsrcTransaction transaction = new SsrcTransaction();
            transaction.setDeviceIdentification(deviceIdentification);
            transaction.setChannelIdentification(channelIdentification);
            transaction.setCallId(callId.getCallId());
            transaction.setApp(DEFAULT_APP);
            transaction.setStream(streamId);
            transaction.setMediaIdentification(mediaIdentification);
            transaction.setSsrc(ssrc);
            transaction.setDeviceSsrc(negotiated.deviceSsrc());
            transaction.setRtpPort(rtpPort);
            transaction.setType(InviteSessionTypeEnum.PLAYBACK);
            transaction.setFromTag(fromTag);
            transaction.setToTag(toTag);
            transaction.setCseq(inviteCseq);
            inviteSessionService.createSession(transaction);
            sessionCreated = true;
            StreamInfo streamInfo = streamInfoService.buildAndCacheStreamInfo(
                    mediaServer, deviceIdentification, channelIdentification, InviteSessionTypeEnum.PLAYBACK.getValue(),
                    DEFAULT_APP, streamId, callId.getCallId());
            streamInfo.setStartTime(startTime.toString());
            streamInfo.setEndTime(endTime.toString());

            log.info("录像回放建立成功: deviceIdentification={}, channelIdentification={}, time={} ~ {}", deviceIdentification, channelIdentification, startTime, endTime);
            return streamInfo;

        } catch (Exception e) {
            if (inviteAccepted) {
                if (callId != null && StrUtil.isNotBlank(fromTag)
                        && StrUtil.isNotBlank(toTag) && inviteCseq > 0) {
                    try {
                        playCommander.bye(deviceIdentification, channelIdentification,
                                device.getHost(), device.getPort(), transport, callId,
                                fromTag, toTag, inviteCseq + 1L);
                    } catch (Exception ex) {
                        log.warn("回放建立失败后发送BYE异常（继续本地回收）: deviceIdentification={}, channelIdentification={}, error={}",
                                deviceIdentification, channelIdentification, ex.getMessage());
                    }
                } else {
                    log.warn("回放INVITE已被设备接受但Dialog标识不完整，无法发送BYE，仅执行本地回收: deviceIdentification={}, channelIdentification={}",
                            deviceIdentification, channelIdentification);
                }
            }
            // 只关闭本次调用创建成功的 RTP 服务器。
            if (rtpServerCreated && StrUtil.isNotBlank(streamId)) {
                try {
                    MediaNodeService mediaNodeService = mediaNodeServiceFactory.getServiceByType(mediaServer.getType());
                    mediaNodeService.closeRtpServer(convertToEntity(mediaServer), streamId);
                } catch (Exception ex) {
                    log.error("关闭RTP服务器失败: streamId={}, error={}", streamId, ex.getMessage());
                }
            }
            if (sessionCreated && callId != null) {
                try {
                    inviteSessionService.closeSession(
                            deviceIdentification, callId.getCallId(), "录像回放建立失败");
                } catch (Exception ex) {
                    log.warn("关闭失败回放会话异常: deviceIdentification={}, callId={}, error={}",
                            deviceIdentification, callId.getCallId(), ex.getMessage());
                }
            }
            if (!sessionCreated && StrUtil.isNotBlank(ssrc)) {
                try { ssrcPoolService.releaseSsrc(mediaIdentification, ssrc); }
                catch (Exception ex) { log.warn("释放SSRC失败: ssrc={}, error={}", ssrc, ex.getMessage()); }
            }
            if (!sessionCreated && rtpPort > 0) {
                try { rtpPortService.releasePort(mediaIdentification, rtpPort); }
                catch (Exception ex) { log.warn("释放RTP端口失败: port={}, error={}", rtpPort, ex.getMessage()); }
            }
            if (e instanceof BizException) { throw e; }
            throw BizException.wrap("发起录像回放失败: " + e.getMessage());
        }
    }

    /**
     * 停止回放
     */
    public void stopPlayback(String deviceIdentification, String channelIdentification) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");

        // 按 channelId 过滤，避免多通道/多回放并发时误停
        List<SsrcTransaction> transactions = inviteSessionService.getAllTransactions(deviceIdentification);
        SsrcTransaction pbTransaction = transactions.stream()
                .filter(t -> InviteSessionTypeEnum.PLAYBACK.equals(t.getType()))
                .filter(t -> channelIdentification.equals(t.getChannelIdentification()))
                .findFirst().orElse(null);

        if (pbTransaction == null) {
            streamInfoService.removeStreamInfo(deviceIdentification, channelIdentification, InviteSessionTypeEnum.PLAYBACK.getValue());
            return;
        }

        cleanupPlayback(deviceIdentification, channelIdentification, pbTransaction);
    }

    /**
     * 按快照 Call-ID 精确停止回放。
     * <p>用于异步通知消费：快照对应会话已消失、类型或通道不匹配时直接忽略，
     * 不能退回按通道查找，否则可能误停同通道稍后建立的新会话。</p>
     */
    public void stopPlayback(String deviceIdentification,
                             String channelIdentification,
                             String expectedCallId) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        if (StrUtil.isBlank(expectedCallId)) {
            log.info("忽略缺少Call-ID的精确回放停止: deviceIdentification={}, channelIdentification={}",
                    deviceIdentification, channelIdentification);
            return;
        }

        SsrcTransaction transaction = inviteSessionService
                .getTransaction(deviceIdentification, expectedCallId)
                .orElse(null);
        if (transaction == null
                || !InviteSessionTypeEnum.PLAYBACK.equals(transaction.getType())
                || !channelIdentification.equals(transaction.getChannelIdentification())) {
            log.info("忽略已过期或不匹配的精确回放停止: deviceIdentification={}, channelIdentification={}, callId={}",
                    deviceIdentification, channelIdentification, expectedCallId);
            return;
        }

        cleanupPlayback(deviceIdentification, channelIdentification, transaction);
    }

    private void cleanupPlayback(String deviceIdentification,
                                 String channelIdentification,
                                 SsrcTransaction pbTransaction) {

        try {
            VideoDeviceResultVO device = videoDeviceService.getByDeviceIdentification(deviceIdentification);
            if (device != null) {
                String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";
                CallIdHeader callId = buildCallIdHeader(pbTransaction.getCallId());
                long nextCseq = pbTransaction.getCseq() + 1L;
                playCommander.bye(deviceIdentification, channelIdentification,
                        device.getHost(), device.getPort(), transport, callId,
                        pbTransaction.getFromTag(), pbTransaction.getToTag(), nextCseq);
            }
        } catch (Exception e) {
            log.error("发送BYE失败（本地仍清理资源）: {}", e.getMessage());
        }

        if (StrUtil.isNotBlank(pbTransaction.getMediaIdentification()) && StrUtil.isNotBlank(pbTransaction.getStream())) {
            try {
                VideoMediaServerResultDTO ms = videoMediaServerService.getVideoMediaServerResultDTO(pbTransaction.getMediaIdentification());
                if (ms != null) {
                    mediaNodeServiceFactory.getServiceByType(ms.getType()).closeRtpServer(convertToEntity(ms), pbTransaction.getStream());
                }
            } catch (Exception e) { log.error("关闭RTP服务器失败: {}", e.getMessage()); }
        }

        inviteSessionService.closeSession(deviceIdentification, pbTransaction.getCallId(), "用户停止回放");
        streamInfoService.removeStreamInfo(deviceIdentification, channelIdentification, InviteSessionTypeEnum.PLAYBACK.getValue());

        streamEventPublisher.publishStreamClosedEvent(StreamClosedEventSource.builder()
                .deviceIdentification(deviceIdentification).channelIdentification(channelIdentification).mediaIdentification(pbTransaction.getMediaIdentification())
                .app(pbTransaction.getApp()).stream(pbTransaction.getStream())
                .callId(pbTransaction.getCallId()).closeReason("用户停止回放")
                .userInitiated(true).build());

        log.info("停止回放: deviceIdentification={}, channelIdentification={}", deviceIdentification, channelIdentification);
    }

    /**
     * 回放暂停（in-dialog INFO）
     */
    public void pause(String deviceIdentification, String channelIdentification) {
        doPlaybackControl(deviceIdentification, channelIdentification, "PAUSE", (transaction, ctx) ->
                playCommander.playbackPause(deviceIdentification, channelIdentification,
                        ctx.deviceHost, ctx.devicePort, ctx.transport, ctx.callIdHeader,
                        transaction.getFromTag(), transaction.getToTag(), ctx.nextCseq));
    }

    /**
     * 回放恢复（in-dialog INFO）
     */
    public void resume(String deviceIdentification, String channelIdentification) {
        doPlaybackControl(deviceIdentification, channelIdentification, "RESUME", (transaction, ctx) ->
                playCommander.playbackResume(deviceIdentification, channelIdentification,
                        ctx.deviceHost, ctx.devicePort, ctx.transport, ctx.callIdHeader,
                        transaction.getFromTag(), transaction.getToTag(), ctx.nextCseq));
    }

    /**
     * 回放倍速（in-dialog INFO）
     */
    public void speed(String deviceIdentification, String channelIdentification, double speed) {
        PlaybackRequestGuard.requireSupportedPlaybackSpeed(speed);
        doPlaybackControl(deviceIdentification, channelIdentification, "SPEED", (transaction, ctx) ->
                playCommander.playbackSpeed(deviceIdentification, channelIdentification,
                        ctx.deviceHost, ctx.devicePort, ctx.transport, ctx.callIdHeader, speed,
                        transaction.getFromTag(), transaction.getToTag(), ctx.nextCseq));
    }

    /**
     * 回放拖拽（in-dialog INFO）
     */
    public void seek(String deviceIdentification, String channelIdentification, long seekTime) {
        PlaybackRequestGuard.requireSeekOffset(seekTime);
        doPlaybackControl(deviceIdentification, channelIdentification, "SEEK", (transaction, ctx) ->
                playCommander.playbackSeek(deviceIdentification, channelIdentification,
                        ctx.deviceHost, ctx.devicePort, ctx.transport, ctx.callIdHeader, seekTime,
                        transaction.getFromTag(), transaction.getToTag(), ctx.nextCseq));
    }

    /**
     * 回放控制通用分发：按 channelId 过滤会话，先发送递增 CSeq 的 INFO，成功后再持久化新 CSeq。
     */
    private void doPlaybackControl(String deviceIdentification, String channelIdentification, String controlType, PlaybackAction action) {
        List<SsrcTransaction> transactions = inviteSessionService.getAllTransactions(deviceIdentification);
        SsrcTransaction pbTransaction = transactions.stream()
                .filter(t -> InviteSessionTypeEnum.PLAYBACK.equals(t.getType()))
                .filter(t -> channelIdentification.equals(t.getChannelIdentification()))
                .findFirst()
                .orElseThrow(() -> BizException.wrap("未找到回放会话: deviceIdentification=" + deviceIdentification
                        + ", channelIdentification=" + channelIdentification));

        boolean pause = "PAUSE".equals(controlType);
        boolean mediaControl = pause || "RESUME".equals(controlType);
        try {
            VideoDeviceResultVO device = videoDeviceService.getByDeviceIdentification(deviceIdentification);
            if (device == null) {
                throw BizException.wrap("设备不存在: " + deviceIdentification);
            }
            MediaNodeService mediaNodeService = null;
            VideoMediaServer mediaEntity = null;
            if (mediaControl) {
                if (StrUtil.isBlank(pbTransaction.getMediaIdentification()) || StrUtil.isBlank(pbTransaction.getStream())) {
                    throw BizException.wrap("回放会话缺少媒体接收引用");
                }
                VideoMediaServerResultDTO mediaServer = videoMediaServerService
                        .getVideoMediaServerResultDTO(pbTransaction.getMediaIdentification());
                if (mediaServer == null) {
                    throw BizException.wrap("回放媒体节点不存在: " + pbTransaction.getMediaIdentification());
                }
                mediaNodeService = mediaNodeServiceFactory.getServiceByType(mediaServer.getType());
                mediaEntity = convertToEntity(mediaServer);
                boolean mediaReady = pause
                        ? mediaNodeService.pauseRtpCheck(mediaEntity, pbTransaction.getStream())
                        : mediaNodeService.resumeRtpCheck(mediaEntity, pbTransaction.getStream());
                if (!mediaReady) {
                    throw BizException.wrap("回放媒体接收器不可用: " + pbTransaction.getStream());
                }
            }
            PlaybackContext ctx = new PlaybackContext();
            ctx.deviceHost = device.getHost();
            ctx.devicePort = device.getPort();
            ctx.transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";
            ctx.callIdHeader = buildCallIdHeader(pbTransaction.getCallId());
            ctx.nextCseq = pbTransaction.getCseq() + 1L;

            try {
                action.execute(pbTransaction, ctx);
            } catch (Exception controlFailure) {
                if (mediaControl) {
                    pbTransaction.setCseq(ctx.nextCseq);
                    try {
                        boolean compensated = pause
                                ? mediaNodeService.resumeRtpCheck(mediaEntity, pbTransaction.getStream())
                                : mediaNodeService.pauseRtpCheck(mediaEntity, pbTransaction.getStream());
                        if (!compensated) {
                            throw new IllegalStateException("回放媒体检查补偿返回失败");
                        }
                        inviteSessionService.updateSession(pbTransaction);
                    } catch (Exception compensationFailure) {
                        controlFailure.addSuppressed(compensationFailure);
                        cleanupFailedPlaybackControl(deviceIdentification, channelIdentification,
                                pbTransaction, mediaEntity, mediaNodeService, controlFailure);
                    }
                }
                if (controlFailure instanceof RuntimeException runtimeFailure) {
                    throw runtimeFailure;
                }
                throw BizException.wrap("回放控制(" + controlType + ")失败: " + controlFailure.getMessage());
            }

            // CSeq 自增并持久化，下次控制/BYE 正确递增
            pbTransaction.setCseq(ctx.nextCseq);
            try {
                inviteSessionService.updateSession(pbTransaction);
            } catch (RuntimeException persistenceFailure) {
                if (mediaControl) {
                    cleanupFailedPlaybackControl(deviceIdentification, channelIdentification,
                            pbTransaction, mediaEntity, mediaNodeService, persistenceFailure);
                }
                throw persistenceFailure;
            }

            playbackEventPublisher.publishPlaybackControlEvent(PlaybackControlEventSource.builder()
                    .deviceIdentification(deviceIdentification).channelIdentification(channelIdentification)
                    .callId(pbTransaction.getCallId()).controlType(controlType).build());
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.wrap("回放控制(" + controlType + ")失败: " + e.getMessage());
        }
    }

    /** Cleanup after an INFO was attempted but its CSeq could not be persisted or media compensation failed. */
    private void cleanupFailedPlaybackControl(String deviceIdentification, String channelIdentification,
                                              SsrcTransaction transaction, VideoMediaServer mediaServer,
                                              MediaNodeService mediaNodeService, Exception originalFailure) {
        try {
            VideoDeviceResultVO device = videoDeviceService.getByDeviceIdentification(deviceIdentification);
            if (device != null) {
                playCommander.bye(deviceIdentification, channelIdentification, device.getHost(), device.getPort(),
                        StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP",
                        buildCallIdHeader(transaction.getCallId()), transaction.getFromTag(), transaction.getToTag(),
                        transaction.getCseq() + 1L);
            }
        } catch (Exception cleanupFailure) {
            originalFailure.addSuppressed(cleanupFailure);
        }
        try {
            if (mediaNodeService != null && mediaServer != null) {
                mediaNodeService.closeRtpServer(mediaServer, transaction.getStream());
            }
        } catch (Exception cleanupFailure) {
            originalFailure.addSuppressed(cleanupFailure);
        }
        try {
            inviteSessionService.closeSession(deviceIdentification, transaction.getCallId(), "回放控制失败，清理会话");
            streamInfoService.removeStreamInfo(deviceIdentification, channelIdentification,
                    InviteSessionTypeEnum.PLAYBACK.getValue());
        } catch (Exception cleanupFailure) {
            originalFailure.addSuppressed(cleanupFailure);
        }
    }

    private static class PlaybackContext {
        String deviceHost;
        int devicePort;
        String transport;
        CallIdHeader callIdHeader;
        long nextCseq;
    }

    @FunctionalInterface
    private interface PlaybackAction {
        void execute(SsrcTransaction transaction, PlaybackContext ctx) throws Exception;
    }

    private CallIdHeader buildCallIdHeader(String callIdStr) throws Exception {
        HeaderFactory headerFactory = SipFactory.getInstance().createHeaderFactory();
        return headerFactory.createCallIdHeader(callIdStr);
    }

    /**
     * 同步等待 INVITE 响应（与 PlayService.awaitInviteResponse 逻辑一致，单独定义避免跨 Service 依赖）。
     */
    private SipSubscribe.EventResult<?> awaitInviteResponse(CompletableFuture<SipSubscribe.EventResult<?>> inviteFuture,
                                                            String deviceIdentification, String channelIdentification) {
        SipSubscribe.EventResult<?> result;
        try {
            result = inviteFuture.get(PLAYBACK_INVITE_TIMEOUT_MS + 1_000L, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw BizException.wrap("设备未应答回放 INVITE（超时 " + PLAYBACK_INVITE_TIMEOUT_MS + "ms）");
        } catch (ExecutionException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw BizException.wrap("等待回放 INVITE 响应异常: " + e.getMessage());
        }
        if (result == null) throw BizException.wrap("设备未应答回放 INVITE");
        if (result.type == SipSubscribe.EventResultType.timeout) {
            throw BizException.wrap("设备未应答回放 INVITE（SIP 层超时）");
        }
        if (result.type != SipSubscribe.EventResultType.response) {
            throw BizException.wrap("回放 INVITE 返回非响应事件: type=" + result.type);
        }
        int statusCode = result.statusCode;
        if (statusCode >= 200 && statusCode < 300) {
            if (!(result.event instanceof ResponseEvent responseEvent)
                    || !(responseEvent.getResponse() instanceof SIPResponse)) {
                throw BizException.wrap("回放 INVITE 2xx 缺少有效 ResponseEvent");
            }
            log.info("[回放INVITE响应] 设备: {}, 通道: {}, 状态码: {} (成功)",
                    deviceIdentification, channelIdentification, statusCode);
            return result;
        }
        String msg = StrUtil.isNotBlank(result.msg) ? result.msg : "无响应描述";
        throw BizException.wrap("设备拒绝回放 INVITE: statusCode=" + statusCode + ", reason=" + msg);
    }

    private VideoMediaServerResultDTO getMediaServer(String mediaIdentification) {
        return videoMediaServerService.resolveForStreaming(mediaIdentification);
    }

    private com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer convertToEntity(VideoMediaServerResultDTO dto) {
        return VideoMediaServerConverter.toEntity(dto);
    }
}
