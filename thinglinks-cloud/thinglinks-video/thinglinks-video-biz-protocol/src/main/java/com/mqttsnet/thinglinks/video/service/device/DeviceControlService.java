package com.mqttsnet.thinglinks.video.service.device;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.enumeration.device.DeviceControlTypeEnum;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.ErrorCodeEnum;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.cmd.DeviceControlSnGenerator;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.MessageSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import org.springframework.stereotype.Service;

import javax.sip.header.CallIdHeader;
import javax.sip.message.Request;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Description:
 * 设备远程控制业务服务。
 * 提供设备远程启动、录像控制、布防撤防、告警控制、
 * 强制关键帧、看守位等设备控制功能。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Service
@RequiredArgsConstructor
@DS(DsConstant.BASE_TENANT)
public class DeviceControlService {

    private static final String DEVICE_CONTROL_CMD = "DeviceControl";
    private static final long RESPONSE_TIMEOUT_MS = 5_000L;

    private final VideoDeviceService videoDeviceService;
    private final SipMessageBuilder sipMessageBuilder;
    private final SIPSender sipSender;
    private final TenantSipConfigProvider tenantSipConfigProvider;
    private final MessageSubscribe messageSubscribe;
    private final GbProtocolVersionResolver protocolVersionResolver;
    private final DeviceControlSnGenerator snGenerator;

    /**
     * 执行设备控制命令
     *
     * @param deviceIdentification     设备国标编号
     * @param channelIdentification    通道国标编号
     * @param controlType  控制类型
     * @param controlValue 控制值
     */
    public void deviceControl(String deviceIdentification, String channelIdentification, String controlType, String controlValue) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        ArgumentAssert.notBlank(controlType, "控制类型不能为空");

        DeviceControlTypeEnum typeEnum = DeviceControlTypeEnum.fromValue(controlType)
                .orElseThrow(() -> BizException.wrap("无效的控制类型: " + controlType));

        VideoDeviceResultVO device = videoDeviceService.getByDeviceIdentification(deviceIdentification);
        if (device == null) {
            throw BizException.wrap("设备不存在: " + deviceIdentification);
        }
        if (!Boolean.TRUE.equals(device.getOnlineStatus())) {
            throw BizException.wrap("设备离线: " + deviceIdentification);
        }

        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";
        Long tenantId = ContextUtil.getTenantId();
        String sn = String.valueOf(snGenerator.next());
        boolean expectsResponse = expectsApplicationResponse(typeEnum);
        CompletableFuture<MessageSubscribe.MsgResult> responseFuture = null;
        boolean subscribed = false;

        try {
            if (expectsResponse) {
                responseFuture = messageSubscribe.subscribe(
                        DEVICE_CONTROL_CMD, sn, deviceIdentification, RESPONSE_TIMEOUT_MS);
                subscribed = true;
            }
            GbProtocolAdapter protocolAdapter = protocolVersionResolver.resolveAdapter(device);
            String xml = buildDeviceControlXml(
                    protocolAdapter, sn, channelIdentification, typeEnum, controlValue);
            TenantSipConfig tenantConfig = tenantSipConfigProvider.resolve();
            CallIdHeader callId = sipSender.getNewCallIdHeader(tenantConfig.getEffectiveHost(), transport);
            Request request = sipMessageBuilder.buildMessageRequest(
                    deviceIdentification, device.getHost(), device.getPort(), transport, xml, callId,
                    tenantConfig, protocolAdapter.getEncoding());
            sipSender.transmitRequest(tenantConfig.getEffectiveHost(), request);

            if (expectsResponse) {
                log.info("设备控制已发送，等待设备应答: deviceIdentification={}, channelIdentification={}, type={}",
                        deviceIdentification, channelIdentification, controlType);
            } else {
                log.info("设备控制已发送，该命令无应用层应答，发出即视为成功: deviceIdentification={}, channelIdentification={}, type={}",
                        deviceIdentification, channelIdentification, controlType);
            }
        } catch (Exception failure) {
            if (subscribed) {
                messageSubscribe.cancel(
                        tenantId, deviceIdentification, DEVICE_CONTROL_CMD, sn);
            }
            log.warn("设备控制发送失败: deviceIdentification={}, type={}, reason={}",
                    deviceIdentification, controlType,
                    SensitiveLogSanitizer.sanitize(failure.getMessage()));
            if (failure instanceof BizException bizException
                    && bizException.getCode() == BusinessExceptionCode.VIDEO_DEVICE_CONTROL_FAILED.getCode()) {
                throw bizException;
            }
            throw controlFailure();
        }

        if (!expectsResponse) {
            return;
        }

        MessageSubscribe.MsgResult result = awaitResponse(
                responseFuture, tenantId, deviceIdentification, sn, controlType);
        if (result.getCode() != ErrorCodeEnum.SUCCESS.getCode()
                || !(result.getData() instanceof String responseResult)
                || !"OK".equalsIgnoreCase(responseResult.trim())) {
            log.warn("设备控制收到非成功应答: deviceIdentification={}, type={}, code={}, reason={}",
                    deviceIdentification, controlType, result.getCode(),
                    SensitiveLogSanitizer.sanitize(result.getMsg()));
            throw controlFailure();
        }
    }

    /**
     * 该控制命令在国标里有没有应用层应答。
     *
     * <p>{@code PTZCmd} 没有。GB/T 28181 的云台控制是「发出即结束」，设备不回
     * {@code <Response><CmdType>DeviceControl</CmdType><Result>OK</Result></Response>}。
     * 若通用入口对所有命令一律走「订阅 SN 再等 Result=OK」的同步闭环，
     * 结果是下发 PTZCmd 必然等满 {@value #RESPONSE_TIMEOUT_MS} 毫秒后抛超时——
     * <b>即使指令已经成功送达设备、云台已经转了</b>。
     * 而专用的 {@code /ptz} 入口走 {@code PTZCommander} 直接发、发完就返回成功，
     * 两条路径对同一条命令的成功判据互相矛盾。</p>
     *
     * <p>拉框放大与看守位没有结构化报文构造，按有应答处理。</p>
     *
     * @param typeEnum 控制类型
     * @return 需要等应答返回 true
     */
    private static boolean expectsApplicationResponse(DeviceControlTypeEnum typeEnum) {
        return typeEnum != DeviceControlTypeEnum.PTZ;
    }

    /**
     * 远程启动
     */
    public void teleBoot(String deviceIdentification, String channelIdentification) {
        deviceControl(deviceIdentification, channelIdentification, DeviceControlTypeEnum.TELE_BOOT.getValue(), "Boot");
    }

    /**
     * 录像控制 - 开始录像
     */
    public void startRecord(String deviceIdentification, String channelIdentification) {
        deviceControl(deviceIdentification, channelIdentification, DeviceControlTypeEnum.RECORD.getValue(), "Record");
    }

    /**
     * 录像控制 - 停止录像
     */
    public void stopRecord(String deviceIdentification, String channelIdentification) {
        deviceControl(deviceIdentification, channelIdentification, DeviceControlTypeEnum.RECORD.getValue(), "StopRecord");
    }

    /**
     * 布防
     */
    public void setGuard(String deviceIdentification, String channelIdentification) {
        deviceControl(deviceIdentification, channelIdentification, DeviceControlTypeEnum.GUARD.getValue(), "SetGuard");
    }

    /**
     * 撤防
     */
    public void resetGuard(String deviceIdentification, String channelIdentification) {
        deviceControl(deviceIdentification, channelIdentification, DeviceControlTypeEnum.GUARD.getValue(), "ResetGuard");
    }

    /**
     * 强制关键帧
     */
    public void forceKeyFrame(String deviceIdentification, String channelIdentification) {
        deviceControl(deviceIdentification, channelIdentification, DeviceControlTypeEnum.I_FRAME.getValue(), null);
    }

    /**
     * 构建设备控制 XML
     */
    private String buildDeviceControlXml(GbProtocolAdapter protocolAdapter, String sn,
                                         String channelIdentification,
                                         DeviceControlTypeEnum typeEnum, String controlValue) {
        return switch (typeEnum) {
            case TELE_BOOT -> protocolAdapter.buildTeleBootXml(sn, channelIdentification);
            case GUARD -> protocolAdapter.buildGuardControlXml(sn, channelIdentification, controlValue);
            case RECORD -> protocolAdapter.buildRecordControlXml(sn, channelIdentification, controlValue);
            case I_FRAME -> protocolAdapter.buildIFrameXml(sn, channelIdentification);
            default -> protocolAdapter.buildDeviceControlXml(
                    sn, channelIdentification, typeEnum, controlValue);
        };
    }

    private MessageSubscribe.MsgResult awaitResponse(
            CompletableFuture<MessageSubscribe.MsgResult> responseFuture,
            Long tenantId, String deviceIdentification, String sn, String controlType) {
        if (responseFuture == null) {
            cancelSubscription(tenantId, deviceIdentification, sn);
            throw controlTimeout();
        }
        try {
            MessageSubscribe.MsgResult result = responseFuture.get(RESPONSE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (result == null) {
                cancelSubscription(tenantId, deviceIdentification, sn);
                throw controlTimeout();
            }
            return result;
        } catch (TimeoutException | CancellationException timeout) {
            cancelSubscription(tenantId, deviceIdentification, sn);
            throw controlTimeout();
        } catch (InterruptedException interrupted) {
            cancelSubscription(tenantId, deviceIdentification, sn);
            Thread.currentThread().interrupt();
            throw controlTimeout();
        } catch (ExecutionException failure) {
            cancelSubscription(tenantId, deviceIdentification, sn);
            if (failure.getCause() instanceof TimeoutException) {
                throw controlTimeout();
            }
            String reason = failure.getCause() == null
                    ? failure.getMessage() : failure.getCause().getMessage();
            log.warn("等待设备控制应答失败: deviceIdentification={}, type={}, reason={}",
                    deviceIdentification, controlType, SensitiveLogSanitizer.sanitize(reason));
            throw controlFailure();
        }
    }

    private void cancelSubscription(Long tenantId, String deviceIdentification, String sn) {
        messageSubscribe.cancel(tenantId, deviceIdentification, DEVICE_CONTROL_CMD, sn);
    }

    private BizException controlFailure() {
        return new BizException(BusinessExceptionCode.VIDEO_DEVICE_CONTROL_FAILED.getCode(),
                BusinessExceptionCode.VIDEO_DEVICE_CONTROL_FAILED.getMsg());
    }

    private BizException controlTimeout() {
        return new BizException(BusinessExceptionCode.VIDEO_DEVICE_CONTROL_TIMEOUT.getCode(),
                BusinessExceptionCode.VIDEO_DEVICE_CONTROL_TIMEOUT.getMsg());
    }
}
