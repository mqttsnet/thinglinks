package com.mqttsnet.thinglinks.video.controller.device;

import com.mqttsnet.basic.annotation.log.WebLog;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.enumeration.device.DeviceControlTypeEnum;
import com.mqttsnet.thinglinks.video.protocol.DeviceAccessProtocol;
import com.mqttsnet.thinglinks.video.protocol.DeviceProtocolResolver;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.vo.save.device.DeviceControlSaveVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Description:
 * 设备远程控制控制器。
 * 提供设备远程启动、录像控制、布防撤防等 REST API。
 * <p>
 *
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@RequiredArgsConstructor
@Validated
@RestController
@RequestMapping("/deviceControl")
@Tag(name = "设备远程控制")
public class DeviceControlController {

    private final DeviceProtocolResolver deviceProtocolResolver;

    private final VideoDeviceAccessGuard videoDeviceAccessGuard;

    /**
     * 统一设备控制入口
     *
     * @param saveVO 设备控制请求参数
     * @return 操作结果
     */
    @PostMapping("/control")
    @WebLog(value = "设备远程控制")
    @Operation(summary = "设备控制", description = "统一设备远程控制入口")
    @ApiResponse(responseCode = "200", description = "控制命令发送成功")
    public R<Boolean> control(@Valid @RequestBody DeviceControlSaveVO saveVO) {
        log.info("设备控制: deviceIdentification={}, type={}, value={}",
                saveVO.getDeviceIdentification(), saveVO.getControlType(), saveVO.getControlValue());
        deviceProtocolResolver.resolve(requireAccessible(saveVO.getDeviceIdentification()))
                .executeDeviceControl(saveVO);
        return R.success(true);
    }

    /**
     * 快捷接口 - 远程启动
     */
    @PostMapping("/teleBoot")
    @WebLog(value = "设备远程重启")
    @Operation(summary = "远程启动", description = "远程重启设备")
    public R<Boolean> teleBoot(
            @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
            @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification) {
        deviceProtocolResolver.resolve(requireAccessible(deviceIdentification))
                .reboot(deviceIdentification, channelIdentification);
        return R.success(true);
    }

    /**
     * 快捷接口 - 开始录像
     */
    @PostMapping("/record/start")
    @WebLog(value = "设备开始录像")
    @Operation(summary = "开始录像", description = "控制设备开始录像")
    public R<Boolean> startRecord(
            @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
            @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification) {
        deviceProtocolResolver.resolve(requireAccessible(deviceIdentification))
                .recordControl(deviceIdentification, channelIdentification, true);
        return R.success(true);
    }

    /**
     * 快捷接口 - 停止录像
     */
    @PostMapping("/record/stop")
    @WebLog(value = "设备停止录像")
    @Operation(summary = "停止录像", description = "控制设备停止录像")
    public R<Boolean> stopRecord(
            @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
            @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification) {
        deviceProtocolResolver.resolve(requireAccessible(deviceIdentification))
                .recordControl(deviceIdentification, channelIdentification, false);
        return R.success(true);
    }

    /**
     * 快捷接口 - 布防
     */
    @PostMapping("/guard/set")
    @WebLog(value = "设备布防")
    @Operation(summary = "布防", description = "设置设备布防")
    public R<Boolean> setGuard(
            @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
            @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification) {
        deviceProtocolResolver.resolve(requireAccessible(deviceIdentification))
                .guard(deviceIdentification, channelIdentification, true);
        return R.success(true);
    }

    /**
     * 快捷接口 - 撤防
     */
    @PostMapping("/guard/reset")
    @WebLog(value = "设备撤防")
    @Operation(summary = "撤防", description = "设置设备撤防")
    public R<Boolean> resetGuard(
            @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
            @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification) {
        deviceProtocolResolver.resolve(requireAccessible(deviceIdentification))
                .guard(deviceIdentification, channelIdentification, false);
        return R.success(true);
    }

    /**
     * 快捷接口 - 强制关键帧
     */
    @PostMapping("/forceKeyFrame")
    @WebLog(value = "请求强制关键帧")
    @Operation(summary = "强制关键帧", description = "请求设备发送关键帧")
    public R<Boolean> forceKeyFrame(
            @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
            @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification) {
        DeviceControlSaveVO saveVO = DeviceControlSaveVO.builder()
                .deviceIdentification(deviceIdentification)
                .channelIdentification(channelIdentification)
                .controlType(DeviceControlTypeEnum.I_FRAME.getValue())
                .build();
        deviceProtocolResolver.resolve(requireAccessible(deviceIdentification)).executeDeviceControl(saveVO);
        return R.success(true);
    }
    /**
     * 控制类接口的统一闸门：先确认这台设备在当前登录人的数据范围内。
     *
     * @param deviceIdentification 设备国标编号
     * @return 当前登录人可见的设备
     */
    private VideoDeviceResultVO requireAccessible(String deviceIdentification) {
        return videoDeviceAccessGuard.requireAccessible(deviceIdentification);
    }

    /**
     * 按需校准设备时间。
     *
     * <p>GB28181 设备会返回明确的「不支持」：国标的对时是设备 REGISTER 时平台在 200 OK 里
     * 回 Date 头、由设备自己校，没有按需触发的机制。这是协议差异不是缺陷。</p>
     */
    @PostMapping("/syncTime")
    @WebLog(value = "设备校时")
    @Operation(summary = "设备校时", description = "把设备时间校到平台当前时间，仅支持按需校时的协议可用")
    public R<Boolean> syncTime(
        @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
        @Parameter(description = "通道国标编号") @RequestParam(required = false) String channelIdentification) {
        deviceProtocolResolver.resolve(requireAccessible(deviceIdentification))
                .syncDeviceTime(deviceIdentification, channelIdentification);
        return R.success(true);
    }
}
