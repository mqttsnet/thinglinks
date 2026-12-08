package com.mqttsnet.thinglinks.video.service.device;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.ErrorCodeEnum;
import com.mqttsnet.thinglinks.video.gb28181.cmd.QueryCommander;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.MessageSubscribe;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelPresetResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Description:
 * 国标预置位查询。
 * <p>
 * 把"发 PresetQuery、等 PresetList 应答"这一对异步动作包成一次同步调用，
 * 使上层的 {@code listPresets} 对国标和 ONVIF 长一个样。
 * <p>
 * 顺序上必须<b>先订阅再发送</b>：应答与请求只靠 SN 关联，设备回得比订阅快时，
 * 应答会因为"没人在等"而被丢掉，调用方一路等到超时。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-08
 */
@Slf4j
@Service
@RequiredArgsConstructor
@DS(DsConstant.BASE_TENANT)
public class PresetQueryService {

    private static final String PRESET_QUERY_CMD = "PresetQuery";
    private static final long RESPONSE_TIMEOUT_MS = 5_000L;
    private static final int DEFAULT_SIP_PORT = 5060;
    private static final String DEFAULT_TRANSPORT = "UDP";

    private final VideoDeviceService videoDeviceService;
    private final QueryCommander queryCommander;
    private final MessageSubscribe messageSubscribe;

    /**
     * 查询通道上的预置位，同步返回。
     *
     * @param deviceIdentification  设备国标编号
     * @param channelIdentification 通道国标编号
     * @return 设备上的预置位；设备上一个都没有时返回空列表
     */
    public List<VideoChannelPresetResultVO> listPresets(String deviceIdentification,
                                                        String channelIdentification) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");

        VideoDeviceResultVO device = videoDeviceService.getByDeviceIdentification(deviceIdentification);
        if (device == null) {
            throw BizException.wrap("设备不存在: " + deviceIdentification);
        }
        if (!Boolean.TRUE.equals(device.getOnlineStatus())) {
            throw BizException.wrap("设备离线: " + deviceIdentification);
        }

        int port = device.getPort() == null ? DEFAULT_SIP_PORT : device.getPort();
        String transport = StrUtil.isBlank(device.getTransport()) ? DEFAULT_TRANSPORT : device.getTransport();
        Long tenantId = ContextUtil.getTenantId();
        String sn = queryCommander.nextQuerySn();

        CompletableFuture<MessageSubscribe.MsgResult> responseFuture =
                messageSubscribe.subscribe(PRESET_QUERY_CMD, sn, deviceIdentification, RESPONSE_TIMEOUT_MS);
        try {
            queryCommander.presetQuery(deviceIdentification, channelIdentification,
                    device.getHost(), port, transport, sn);
        } catch (RuntimeException failure) {
            messageSubscribe.cancel(tenantId, deviceIdentification, PRESET_QUERY_CMD, sn);
            log.warn("预置位查询发送失败: device={}, channel={}, reason={}",
                    SensitiveLogSanitizer.sanitize(deviceIdentification),
                    SensitiveLogSanitizer.sanitize(channelIdentification),
                    SensitiveLogSanitizer.sanitize(failure.getMessage()));
            throw queryFailure();
        }

        MessageSubscribe.MsgResult result = awaitResponse(responseFuture, tenantId, deviceIdentification, sn);
        if (result.getCode() != ErrorCodeEnum.SUCCESS.getCode()) {
            log.warn("预置位查询收到非成功应答: device={}, code={}, reason={}",
                    SensitiveLogSanitizer.sanitize(deviceIdentification), result.getCode(),
                    SensitiveLogSanitizer.sanitize(result.getMsg()));
            throw queryFailure();
        }
        return toPresets(deviceIdentification, channelIdentification, result.getData());
    }

    /**
     * 把应答里的 PresetList 转成平台侧的规范形态。
     * <p>国标的 PresetID 就是 token：它本来就是 1-255 的整数编号，两个字段填同一个值，
     * 不是冗余——上层统一按 token 调用，presetId 只是给沿用编号习惯的界面看的。
     *
     * @param deviceIdentification  设备国标编号
     * @param channelIdentification 通道国标编号
     * @param data                  应答携带的数据
     * @return 预置位列表
     */
    private List<VideoChannelPresetResultVO> toPresets(String deviceIdentification,
                                                       String channelIdentification,
                                                       Object data) {
        List<VideoChannelPresetResultVO> presets = new ArrayList<>();
        if (!(data instanceof JSONArray presetArray)) {
            // 等到的是应答但没有 PresetList，语义就是"这个通道上没有预置位"
            return presets;
        }
        for (int index = 0; index < presetArray.size(); index++) {
            JSONObject item = presetArray.getJSONObject(index);
            if (item == null) {
                continue;
            }
            String presetId = StrUtil.trimToNull(item.getString("PresetID"));
            if (presetId == null) {
                continue;
            }
            Integer numericId;
            try {
                numericId = Integer.valueOf(presetId);
            } catch (NumberFormatException notNumeric) {
                // 国标要求是数字，遇到不规范设备时不编造编号，只保留原值当 token
                numericId = null;
            }
            presets.add(VideoChannelPresetResultVO.builder()
                    .deviceIdentification(deviceIdentification)
                    .channelIdentification(channelIdentification)
                    .presetToken(presetId)
                    .presetId(numericId)
                    .presetName(StrUtil.trimToNull(item.getString("PresetName")))
                    .build());
        }
        return presets;
    }

    private MessageSubscribe.MsgResult awaitResponse(
            CompletableFuture<MessageSubscribe.MsgResult> responseFuture,
            Long tenantId, String deviceIdentification, String sn) {
        if (responseFuture == null) {
            messageSubscribe.cancel(tenantId, deviceIdentification, PRESET_QUERY_CMD, sn);
            throw queryTimeout();
        }
        try {
            MessageSubscribe.MsgResult result =
                    responseFuture.get(RESPONSE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (result == null) {
                messageSubscribe.cancel(tenantId, deviceIdentification, PRESET_QUERY_CMD, sn);
                throw queryTimeout();
            }
            return result;
        } catch (TimeoutException | CancellationException timeout) {
            messageSubscribe.cancel(tenantId, deviceIdentification, PRESET_QUERY_CMD, sn);
            throw queryTimeout();
        } catch (InterruptedException interrupted) {
            messageSubscribe.cancel(tenantId, deviceIdentification, PRESET_QUERY_CMD, sn);
            Thread.currentThread().interrupt();
            throw queryTimeout();
        } catch (ExecutionException failure) {
            messageSubscribe.cancel(tenantId, deviceIdentification, PRESET_QUERY_CMD, sn);
            if (failure.getCause() instanceof TimeoutException) {
                throw queryTimeout();
            }
            String reason = failure.getCause() == null
                    ? failure.getMessage() : failure.getCause().getMessage();
            log.warn("等待预置位查询应答失败: device={}, reason={}",
                    SensitiveLogSanitizer.sanitize(deviceIdentification),
                    SensitiveLogSanitizer.sanitize(reason));
            throw queryFailure();
        }
    }

    private BizException queryFailure() {
        return new BizException(BusinessExceptionCode.VIDEO_PRESET_QUERY_FAILED.getCode(),
                BusinessExceptionCode.VIDEO_PRESET_QUERY_FAILED.getMsg());
    }

    private BizException queryTimeout() {
        return new BizException(BusinessExceptionCode.VIDEO_PRESET_QUERY_TIMEOUT.getCode(),
                BusinessExceptionCode.VIDEO_PRESET_QUERY_TIMEOUT.getMsg());
    }
}
