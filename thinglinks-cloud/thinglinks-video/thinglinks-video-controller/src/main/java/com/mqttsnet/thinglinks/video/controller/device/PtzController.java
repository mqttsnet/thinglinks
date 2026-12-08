package com.mqttsnet.thinglinks.video.controller.device;

import com.mqttsnet.thinglinks.video.vo.save.device.PtzPositionSaveVO;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.annotation.log.WebLog;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.datascope.DataScopeHelper;
import com.mqttsnet.thinglinks.video.protocol.DeviceAccessProtocol;
import com.mqttsnet.thinglinks.video.protocol.DeviceProtocolResolver;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelPresetService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelPresetResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.vo.save.device.PtzControlSaveVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Description:
 * PTZ 云台控制控制器。
 * 提供方向控制、变倍控制、预置位操作、巡航控制、
 * 扫描控制、辅助开关控制等 REST API。
 * <p>
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@RequiredArgsConstructor
@Validated
@RestController
@RequestMapping("/ptz")
@Tag(name = "PTZ云台控制")
public class PtzController {

    private final DeviceProtocolResolver deviceProtocolResolver;

    private final VideoDeviceAccessGuard videoDeviceAccessGuard;

    private final VideoChannelPresetService videoChannelPresetService;

    /**
     * 统一 PTZ 控制入口
     *
     * @param saveVO PTZ 控制请求参数
     * @return 操作结果
     */
    @PostMapping("/control")
    @WebLog(value = "云台控制")
    @Operation(summary = "PTZ控制", description = "统一PTZ控制入口，支持方向、变倍、预置位、巡航、扫描、辅助开关等")
    @ApiResponse(responseCode = "200", description = "控制命令发送成功")
    public R<Boolean> control(@Valid @RequestBody PtzControlSaveVO saveVO) {
        deviceProtocolResolver.resolve(requireAccessible(saveVO.getDeviceIdentification()))
                .executePtzControl(saveVO);
        return R.success(true);
    }

    /**
     * 快捷接口 - 方向控制
     */
    @PostMapping("/direction")
    @WebLog(value = "云台方向控制")
    @Operation(summary = "方向控制", description = "控制云台上下左右移动")
    public R<Boolean> direction(
        @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
        @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification,
        @Parameter(description = "方向(UP/DOWN/LEFT/RIGHT等)", required = true) @RequestParam String direction,
        @Parameter(description = "移动速度(0-255)") @RequestParam(required = false) Integer speed) {
        deviceProtocolResolver.resolve(requireAccessible(deviceIdentification))
                .ptzDirection(deviceIdentification, channelIdentification, direction, speed);
        return R.success(true);
    }

    /**
     * 快捷接口 - 停止控制
     */
    @PostMapping("/stop")
    @WebLog(value = "云台停止")
    @Operation(summary = "停止PTZ", description = "停止云台移动")
    public R<Boolean> stop(
        @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
        @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification) {
        deviceProtocolResolver.resolve(requireAccessible(deviceIdentification))
                .ptzStop(deviceIdentification, channelIdentification);
        return R.success(true);
    }

    /**
     * 快捷接口 - 预置位设置
     */
    @PostMapping("/preset/set")
    @WebLog(value = "设置预置位")
    @Operation(summary = "设置预置位", description = "保存当前云台位置为预置位，并登记到平台预置位表")
    public R<Boolean> presetSet(
        @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
        @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification,
        @Parameter(description = "预置位编号(1-255)，与 presetToken 二选一") @RequestParam(required = false) Integer presetId,
        @Parameter(description = "预置位原生标识，与 presetId 二选一") @RequestParam(required = false) String presetToken,
        @Parameter(description = "预置位名称") @RequestParam(required = false) String presetName) {
        String token = resolvePresetToken(presetId, presetToken);
        DeviceAccessProtocol protocol = deviceProtocolResolver.resolve(requireAccessible(deviceIdentification));
        protocol.ptzPresetByToken(deviceIdentification, channelIdentification, "SET", token);
        // 登记放在命令之后：发送失败会抛异常，登记簿就不会记下这一笔。
        // 注意这只说明"命令发出去了"——国标的 PTZCmd 没有应用层应答，设备到底存没存上
        // 只有同步一次才知道，所以这条记录的来源是"平台设置"而不是"设备同步"。
        videoChannelPresetService.upsertFromPlatform(
                deviceIdentification, channelIdentification, token, presetName);
        return R.success(true);
    }

    /**
     * 快捷接口 - 预置位调用
     */
    @PostMapping("/preset/call")
    @WebLog(value = "调用预置位")
    @Operation(summary = "调用预置位", description = "调用指定预置位")
    public R<Boolean> presetCall(
        @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
        @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification,
        @Parameter(description = "预置位编号(1-255)，与 presetToken 二选一") @RequestParam(required = false) Integer presetId,
        @Parameter(description = "预置位原生标识，与 presetId 二选一") @RequestParam(required = false) String presetToken) {
        DeviceAccessProtocol protocol = deviceProtocolResolver.resolve(requireAccessible(deviceIdentification));
        protocol.ptzPresetByToken(deviceIdentification, channelIdentification,
                "CALL", resolvePresetToken(presetId, presetToken));
        return R.success(true);
    }

    /**
     * 快捷接口 - 预置位删除
     */
    @PostMapping("/preset/delete")
    @WebLog(value = "删除预置位")
    @Operation(summary = "删除预置位", description = "删除指定预置位，并从平台预置位表移除")
    public R<Boolean> presetDelete(
        @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
        @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification,
        @Parameter(description = "预置位编号(1-255)，与 presetToken 二选一") @RequestParam(required = false) Integer presetId,
        @Parameter(description = "预置位原生标识，与 presetId 二选一") @RequestParam(required = false) String presetToken) {
        String token = resolvePresetToken(presetId, presetToken);
        DeviceAccessProtocol protocol = deviceProtocolResolver.resolve(requireAccessible(deviceIdentification));
        protocol.ptzPresetByToken(deviceIdentification, channelIdentification, "DELETE", token);
        videoChannelPresetService.remove(deviceIdentification, channelIdentification, token);
        return R.success(true);
    }

    /**
     * 预置位列表 - 读平台登记簿，不碰设备
     */
    @GetMapping("/preset/list")
    @Operation(summary = "查询预置位列表",
            description = "读取平台登记的预置位，不向设备发命令；要拿设备上的最新状态请先调用同步")
    public R<List<VideoChannelPresetResultVO>> presetList(
        @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
        @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification) {
        // 与 video_record_file 的自定义列表接口同一写法：紧挨着真正那条查询开启，
        // 中间不能夹别的查询——数据范围是一次性的，会被下一条 SQL 吃掉，不管那条是不是这一条。
        DataScopeHelper.startDataScope("video_channel_preset");
        return R.success(videoChannelPresetService.listByChannel(deviceIdentification, channelIdentification));
    }

    /**
     * 预置位同步 - 向设备查询并全量覆盖平台登记簿
     */
    @PostMapping("/preset/sync")
    @WebLog(value = "同步预置位")
    @Operation(summary = "同步预置位",
            description = "向设备查询预置位并全量覆盖平台登记簿；协议不支持查询时直接报错，不返回空列表")
    public R<List<VideoChannelPresetResultVO>> presetSync(
        @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
        @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification) {
        DeviceAccessProtocol protocol = deviceProtocolResolver.resolve(requireAccessible(deviceIdentification));
        if (!protocol.supportsPresetQuery()) {
            // 不能返回空列表：那会被读成"设备上一个预置位都没有"，而事实是根本没查
            throw BizException.wrap("接入协议不支持查询预置位: " + protocol.getProtocolType().getValue());
        }
        List<VideoChannelPresetResultVO> devicePresets =
                protocol.listPresets(deviceIdentification, channelIdentification);
        // 覆盖本身刻意不加数据范围：对齐要看到这个通道的全部行，看漏的会被当成"设备上新出现的位"
        // 再插一条，同一个 token 就有了两行。回给前端的那一份才按组织过滤。
        videoChannelPresetService.replaceFromDevice(
                deviceIdentification, channelIdentification, devicePresets);
        DataScopeHelper.startDataScope("video_channel_preset");
        return R.success(videoChannelPresetService.listByChannel(deviceIdentification, channelIdentification));
    }

    /**
     * 预置位改名 - 只改平台侧的名字
     */
    @PostMapping("/preset/rename")
    @WebLog(value = "预置位改名")
    @Operation(summary = "预置位改名",
            description = "只更新平台登记的名称，不向设备发命令；国标本身不传预置位名称，名字只存在平台侧")
    public R<Boolean> presetRename(
        @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
        @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification,
        @Parameter(description = "预置位编号(1-255)，与 presetToken 二选一") @RequestParam(required = false) Integer presetId,
        @Parameter(description = "预置位原生标识，与 presetId 二选一") @RequestParam(required = false) String presetToken,
        @Parameter(description = "预置位名称", required = true) @RequestParam String presetName) {
        // 改名不下发任何命令，走不到设备闸门；它内部先按 token 读一行，数据范围就加在那一读上，
        // 读不到就当作不存在——既挡住了改别人组织的记录，也不泄露那条记录存在。
        DataScopeHelper.startDataScope("video_channel_preset");
        boolean renamed = videoChannelPresetService.rename(deviceIdentification, channelIdentification,
                resolvePresetToken(presetId, presetToken), presetName);
        if (!renamed) {
            throw BizException.wrap("预置位不存在，请先同步或设置后再改名");
        }
        return R.success(true);
    }

    /**
     * 统一成协议原生标识。
     * <p>历史调用方只会传 {@code presetId}，兼容保留；ONVIF 这类 token 不是数字的协议走
     * {@code presetToken}。两个都给时以 token 为准——它才是协议原生的身份。
     *
     * @param presetId    预置位编号
     * @param presetToken 预置位原生标识
     * @return 预置位原生标识
     */
    private static String resolvePresetToken(Integer presetId, String presetToken) {
        if (StrUtil.isNotBlank(presetToken)) {
            return presetToken.trim();
        }
        if (presetId == null) {
            throw BizException.wrap("presetId 与 presetToken 必须提供其一");
        }
        return String.valueOf(presetId);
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
     * 绝对定位。
     *
     * <p>只有支持定位的协议（当前是 ONVIF）能用。GB28181 设备会返回明确的「不支持」——
     * A50F 指令集里没有定位类命令，这是协议能力差异不是缺陷。</p>
     */
    @PostMapping("/absoluteMove")
    @WebLog(value = "云台绝对定位")
    @Operation(summary = "绝对定位", description = "把云台转到指定坐标，仅支持定位的协议可用")
    public R<Boolean> absoluteMove(@Valid @RequestBody PtzPositionSaveVO saveVO) {
        DeviceAccessProtocol protocol = deviceProtocolResolver.resolve(
                requireAccessible(saveVO.getDeviceIdentification()));
        protocol.ptzAbsoluteMove(saveVO.getDeviceIdentification(), saveVO.getChannelIdentification(),
                saveVO.getPanPosition(), saveVO.getTiltPosition(), saveVO.getZoomPosition(),
                saveVO.getSpeed());
        return R.success(true);
    }

    /**
     * 相对定位：在当前位置上做增量移动。
     */
    @PostMapping("/relativeMove")
    @WebLog(value = "云台相对定位")
    @Operation(summary = "相对定位", description = "在当前位置上做增量移动，仅支持定位的协议可用")
    public R<Boolean> relativeMove(@Valid @RequestBody PtzPositionSaveVO saveVO) {
        DeviceAccessProtocol protocol = deviceProtocolResolver.resolve(
                requireAccessible(saveVO.getDeviceIdentification()));
        protocol.ptzRelativeMove(saveVO.getDeviceIdentification(), saveVO.getChannelIdentification(),
                saveVO.getPanPosition(), saveVO.getTiltPosition(), saveVO.getZoomPosition(),
                saveVO.getSpeed());
        return R.success(true);
    }
}
