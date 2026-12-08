package com.mqttsnet.thinglinks.video.service.device;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.enumeration.device.PtzCommandEnum;
import com.mqttsnet.thinglinks.video.enumeration.device.PtzDirectionEnum;
import com.mqttsnet.thinglinks.video.vo.save.device.PtzControlSaveVO;
import com.mqttsnet.thinglinks.video.gb28181.cmd.PTZCommander;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.DeviceControlEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.source.PtzCommandExecutedEventSource;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import org.springframework.stereotype.Service;

/**
 * Description:
 * PTZ 云台控制业务服务。
 * 封装 PTZ 方向控制、变倍控制、预置位操作、巡航控制、扫描控制、辅助开关等功能。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Service
@RequiredArgsConstructor
@DS(DsConstant.BASE_TENANT)
public class PtzService {

    private final VideoDeviceService videoDeviceService;
    private final PTZCommander ptzCommander;
    private final DeviceControlEventPublisher deviceControlEventPublisher;
    private final GbProtocolVersionResolver gbProtocolVersionResolver;

    private static final int DEFAULT_SPEED = 128;
    /** 巡航速度缺省值 */
    private static final int DEFAULT_CRUISE_SPEED = 50;
    /** 巡航停留时间缺省值，单位秒 */
    private static final int DEFAULT_CRUISE_STAY_TIME = 10;
    /** 扫描速度缺省值 */
    private static final int DEFAULT_SCAN_SPEED = 50;

    /**
     * 统一 PTZ 命令分发
     *
     * @param saveVO PTZ 控制请求参数
     */
    public void executeCommand(PtzControlSaveVO saveVO) {
        PtzCommandEnum command = PtzCommandEnum.fromValue(saveVO.getCommand())
                .orElseThrow(() -> BizException.wrap("不支持的PTZ命令: " + saveVO.getCommand()));
        String deviceIdentification = saveVO.getDeviceIdentification();
        String channelIdentification = saveVO.getChannelIdentification();

        switch (command) {
            case DIRECTION -> directionControl(deviceIdentification, channelIdentification,
                    saveVO.getDirection(), saveVO.getMoveSpeed());
            case ZOOM -> zoomControl(deviceIdentification, channelIdentification,
                    requireInRangeOrDefault(saveVO.getZoomDirection(), "变倍方向", 0, 2, 0),
                    saveVO.getZoomSpeed());
            case STOP -> stopPtz(deviceIdentification, channelIdentification);
            case PRESET_SET -> presetSet(deviceIdentification, channelIdentification,
                    requirePresetId(saveVO.getPresetId()));
            case PRESET_CALL -> presetCall(deviceIdentification, channelIdentification,
                    requirePresetId(saveVO.getPresetId()));
            case PRESET_DELETE -> presetDelete(deviceIdentification, channelIdentification,
                    requirePresetId(saveVO.getPresetId()));
            case CRUISE_START -> cruiseStart(deviceIdentification, channelIdentification,
                    requireCruiseId(saveVO.getCruiseId()));
            case CRUISE_STOP -> cruiseStop(deviceIdentification, channelIdentification,
                    requireCruiseId(saveVO.getCruiseId()));
            case CRUISE_ADD_POINT -> cruiseAddPoint(deviceIdentification, channelIdentification,
                    requireCruiseId(saveVO.getCruiseId()),
                    requirePresetId(saveVO.getPresetId()),
                    requireInRangeOrDefault(saveVO.getCruiseSpeed(), "巡航速度", 0, 255, DEFAULT_CRUISE_SPEED),
                    requireInRangeOrDefault(saveVO.getCruiseStayTime(), "巡航停留时间", 0, 255, DEFAULT_CRUISE_STAY_TIME));
            case CRUISE_DELETE_POINT -> cruiseDeletePoint(deviceIdentification, channelIdentification,
                    requireCruiseId(saveVO.getCruiseId()),
                    requirePresetId(saveVO.getPresetId()));
            case SCAN_START -> scanStart(deviceIdentification, channelIdentification,
                    requireScanId(saveVO.getScanId()),
                    requireInRangeOrDefault(saveVO.getScanSpeed(), "扫描速度", 0, 255, DEFAULT_SCAN_SPEED));
            case SCAN_STOP -> scanStop(deviceIdentification, channelIdentification,
                    requireScanId(saveVO.getScanId()));
            case SCAN_SET_LEFT -> scanSetLeftBorder(deviceIdentification, channelIdentification,
                    requireScanId(saveVO.getScanId()));
            case SCAN_SET_RIGHT -> scanSetRightBorder(deviceIdentification, channelIdentification,
                    requireScanId(saveVO.getScanId()));
            case AUX_SWITCH -> auxiliarySwitch(deviceIdentification, channelIdentification,
                    requireInRange(saveVO.getSwitchId(), "辅助开关编号", 1, 255),
                    Boolean.TRUE.equals(saveVO.getSwitchOn()));
            case COMBINED -> combinedControl(deviceIdentification, channelIdentification,
                    saveVO.getDirection(), saveVO.getMoveSpeed(),
                    saveVO.getZoomDirection(), saveVO.getZoomSpeed());
            // GB/T 28181 的 A50F 指令集里没有定位类命令。走 ONVIF 的设备由
            // OnvifAccessProtocol 覆写 ptzAbsoluteMove / ptzRelativeMove 处理，不经过本类。
            case ABSOLUTE_MOVE, RELATIVE_MOVE, FOCUS, IRIS ->
                    throw BizException.wrap("PTZ命令暂未实现: " + command.getDesc());
        }
    }

    /**
     * 校验一个必填的整型参数并拆箱。
     *
     * <p>这些参数在 VO 里都是 {@code Integer}，而服务方法收 {@code int}。
     * 直接在分派处拆箱的话，前端漏传就是 {@code NullPointerException} 加一个 500，
     * 而不是「参数没填」——排查方向会被带到服务端故障上去。</p>
     *
     * <p>上限一律是 255：这些值最终各占 A50F 指令里的一个字节，
     * 超了会被 {@code & 0xFF} 静默截断（256 变成 0），发出去的是一条语义完全不同的指令。</p>
     *
     * @param value 待校验的值
     * @param name  参数名，用于错误提示
     * @param min   下限，含
     * @param max   上限，含
     * @return 拆箱后的值
     */
    private static int requireInRange(Integer value, String name, int min, int max) {
        ArgumentAssert.notNull(value, name + "不能为空");
        ArgumentAssert.isTrue(value >= min && value <= max, name + "范围: " + min + "-" + max + "，实际: " + value);
        return value;
    }

    /**
     * 校验一个可选的整型参数，缺省时回落。
     *
     * <p>缺省是允许的，但**给了就必须合法**——给一个越界值再悄悄回落成默认值，
     * 等于把用户的输入吞掉。</p>
     *
     * @param value        待校验的值，可为 null
     * @param name         参数名，用于错误提示
     * @param min          下限，含
     * @param max          上限，含
     * @param defaultValue 缺省取值
     * @return 拆箱后的值或缺省值
     */
    private static int requireInRangeOrDefault(Integer value, String name, int min, int max, int defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        ArgumentAssert.isTrue(value >= min && value <= max, name + "范围: " + min + "-" + max + "，实际: " + value);
        return value;
    }

    /**
     * 断言一个已拆箱的参数落在字节可表达的范围内。
     *
     * <p>专用端点走 {@code @RequestParam} 直接进服务方法，绕过了 VO 上的校验注解，
     * 所以范围判定必须落在这一层，不能只靠 VO。</p>
     *
     * @param value 取值
     * @param name  参数名
     * @param min   下限，含
     * @param max   上限，含
     */
    private static void assertRange(int value, String name, int min, int max) {
        ArgumentAssert.isTrue(value >= min && value <= max, name + "范围: " + min + "-" + max + "，实际: " + value);
    }

    /**
     * 同 {@link #assertRange}，但允许缺省。
     *
     * @param value 取值，可为 null
     * @param name  参数名
     * @param min   下限，含
     * @param max   上限，含
     */
    private static void assertOptionalRange(Integer value, String name, int min, int max) {
        if (value != null) {
            assertRange(value, name, min, max);
        }
    }

    private static int requirePresetId(Integer presetId) {
        return requireInRange(presetId, "预置位编号", 1, 255);
    }

    private static int requireCruiseId(Integer cruiseId) {
        return requireInRange(cruiseId, "巡航组编号", 1, 255);
    }

    private static int requireScanId(Integer scanId) {
        return requireInRange(scanId, "扫描组编号", 1, 255);
    }

    /**
     * 方向控制
     */
    public void directionControl(String deviceIdentification, String channelIdentification, String direction, Integer moveSpeed) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        assertOptionalRange(moveSpeed, "移动速度", 0, 255);

        PtzDirectionEnum dirEnum = PtzDirectionEnum.fromValue(direction)
                .orElseThrow(() -> BizException.wrap("无效的方向: " + direction));

        VideoDeviceResultVO device = getOnlineDevice(deviceIdentification);
        int speed = (moveSpeed != null && moveSpeed > 0) ? moveSpeed : DEFAULT_SPEED;
        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";

        ptzCommander.directionControl(deviceIdentification, channelIdentification, device.getHost(), device.getPort(),
                transport, dirEnum.getLeftRight(), dirEnum.getUpDown(), speed, gbProtocolVersionResolver.resolveAdapter(device));

        publishPtzEvent(deviceIdentification, channelIdentification, PtzCommandEnum.DIRECTION.getValue(), direction, speed, null);
    }

    /**
     * 变倍控制
     */
    public void zoomControl(String deviceIdentification, String channelIdentification, int inOut, Integer zoomSpeed) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        assertRange(inOut, "变倍方向", 0, 2);
        assertOptionalRange(zoomSpeed, "变倍速度", 0, 255);

        VideoDeviceResultVO device = getOnlineDevice(deviceIdentification);
        int speed = (zoomSpeed != null && zoomSpeed > 0) ? zoomSpeed : DEFAULT_SPEED;
        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";

        ptzCommander.zoomControl(deviceIdentification, channelIdentification, device.getHost(), device.getPort(),
                transport, inOut, speed, gbProtocolVersionResolver.resolveAdapter(device));

        publishPtzEvent(deviceIdentification, channelIdentification, PtzCommandEnum.ZOOM.getValue(), null, speed, null);
    }

    /**
     * 停止 PTZ 控制
     */
    public void stopPtz(String deviceIdentification, String channelIdentification) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");

        VideoDeviceResultVO device = getOnlineDevice(deviceIdentification);
        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";

        ptzCommander.stopPtz(deviceIdentification, channelIdentification, device.getHost(), device.getPort(), transport, gbProtocolVersionResolver.resolveAdapter(device));

        publishPtzEvent(deviceIdentification, channelIdentification, PtzCommandEnum.STOP.getValue(), null, null, null);
    }

    /**
     * 预置位 - 设置
     */
    public void presetSet(String deviceIdentification, String channelIdentification, int presetId) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        ArgumentAssert.isTrue(presetId >= 1 && presetId <= 255, "预置位编号范围: 1-255");

        VideoDeviceResultVO device = getOnlineDevice(deviceIdentification);
        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";

        ptzCommander.presetSet(deviceIdentification, channelIdentification, device.getHost(), device.getPort(), transport, presetId, gbProtocolVersionResolver.resolveAdapter(device));

        publishPtzEvent(deviceIdentification, channelIdentification, PtzCommandEnum.PRESET_SET.getValue(), null, null, presetId);
    }

    /**
     * 预置位 - 调用
     */
    public void presetCall(String deviceIdentification, String channelIdentification, int presetId) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        ArgumentAssert.isTrue(presetId >= 1 && presetId <= 255, "预置位编号范围: 1-255");

        VideoDeviceResultVO device = getOnlineDevice(deviceIdentification);
        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";

        ptzCommander.presetCall(deviceIdentification, channelIdentification, device.getHost(), device.getPort(), transport, presetId, gbProtocolVersionResolver.resolveAdapter(device));

        publishPtzEvent(deviceIdentification, channelIdentification, PtzCommandEnum.PRESET_CALL.getValue(), null, null, presetId);
    }

    /**
     * 预置位 - 删除
     */
    public void presetDelete(String deviceIdentification, String channelIdentification, int presetId) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        ArgumentAssert.isTrue(presetId >= 1 && presetId <= 255, "预置位编号范围: 1-255");

        VideoDeviceResultVO device = getOnlineDevice(deviceIdentification);
        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";

        ptzCommander.presetDelete(deviceIdentification, channelIdentification, device.getHost(), device.getPort(), transport, presetId, gbProtocolVersionResolver.resolveAdapter(device));

        publishPtzEvent(deviceIdentification, channelIdentification, PtzCommandEnum.PRESET_DELETE.getValue(), null, null, presetId);
    }

    /**
     * 巡航 - 开始
     */
    public void cruiseStart(String deviceIdentification, String channelIdentification, int cruiseId) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        assertRange(cruiseId, "巡航组编号", 1, 255);

        VideoDeviceResultVO device = getOnlineDevice(deviceIdentification);
        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";

        ptzCommander.cruiseStart(deviceIdentification, channelIdentification, device.getHost(), device.getPort(), transport, cruiseId, gbProtocolVersionResolver.resolveAdapter(device));

        publishPtzEvent(deviceIdentification, channelIdentification, PtzCommandEnum.CRUISE_START.getValue(), null, null, null);
    }

    /**
     * 巡航 - 停止
     */
    public void cruiseStop(String deviceIdentification, String channelIdentification, int cruiseId) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        assertRange(cruiseId, "巡航组编号", 1, 255);

        VideoDeviceResultVO device = getOnlineDevice(deviceIdentification);
        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";

        ptzCommander.cruiseStop(deviceIdentification, channelIdentification, device.getHost(), device.getPort(), transport, cruiseId, gbProtocolVersionResolver.resolveAdapter(device));

        publishPtzEvent(deviceIdentification, channelIdentification, PtzCommandEnum.CRUISE_STOP.getValue(), null, null, null);
    }

    /**
     * 巡航 - 添加巡航点
     */
    public void cruiseAddPoint(String deviceIdentification, String channelIdentification, int cruiseId,
                                int presetId, int speed, int stayTime) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        assertRange(cruiseId, "巡航组编号", 1, 255);
        assertRange(presetId, "预置位编号", 1, 255);
        assertRange(speed, "巡航速度", 0, 255);
        assertRange(stayTime, "巡航停留时间", 0, 255);

        VideoDeviceResultVO device = getOnlineDevice(deviceIdentification);
        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";

        ptzCommander.cruiseAddPoint(deviceIdentification, channelIdentification, device.getHost(), device.getPort(),
                transport, cruiseId, presetId, speed, stayTime, gbProtocolVersionResolver.resolveAdapter(device));

        publishPtzEvent(deviceIdentification, channelIdentification, PtzCommandEnum.CRUISE_ADD_POINT.getValue(), null, speed, presetId);
    }

    /**
     * 巡航 - 删除巡航点
     */
    public void cruiseDeletePoint(String deviceIdentification, String channelIdentification, int cruiseId, int presetId) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        assertRange(cruiseId, "巡航组编号", 1, 255);
        assertRange(presetId, "预置位编号", 1, 255);

        VideoDeviceResultVO device = getOnlineDevice(deviceIdentification);
        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";

        ptzCommander.cruiseDeletePoint(deviceIdentification, channelIdentification, device.getHost(), device.getPort(),
                transport, cruiseId, presetId, gbProtocolVersionResolver.resolveAdapter(device));

        publishPtzEvent(deviceIdentification, channelIdentification, PtzCommandEnum.CRUISE_DELETE_POINT.getValue(), null, null, presetId);
    }

    /**
     * 扫描 - 开始
     */
    public void scanStart(String deviceIdentification, String channelIdentification, int scanId, int speed) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        assertRange(scanId, "扫描组编号", 1, 255);
        assertRange(speed, "扫描速度", 0, 255);

        VideoDeviceResultVO device = getOnlineDevice(deviceIdentification);
        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";

        ptzCommander.scanStart(deviceIdentification, channelIdentification, device.getHost(), device.getPort(), transport, scanId, speed, gbProtocolVersionResolver.resolveAdapter(device));

        publishPtzEvent(deviceIdentification, channelIdentification, PtzCommandEnum.SCAN_START.getValue(), null, speed, null);
    }

    /**
     * 扫描 - 停止
     */
    public void scanStop(String deviceIdentification, String channelIdentification, int scanId) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        assertRange(scanId, "扫描组编号", 1, 255);

        VideoDeviceResultVO device = getOnlineDevice(deviceIdentification);
        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";

        ptzCommander.scanStop(deviceIdentification, channelIdentification, device.getHost(), device.getPort(), transport, scanId, gbProtocolVersionResolver.resolveAdapter(device));

        publishPtzEvent(deviceIdentification, channelIdentification, PtzCommandEnum.SCAN_STOP.getValue(), null, null, null);
    }

    /**
     * 设置自动扫描左边界
     *
     * @param deviceIdentification  设备编号
     * @param channelIdentification 通道编号
     * @param scanId                扫描组号
     */
    public void scanSetLeftBorder(String deviceIdentification, String channelIdentification, int scanId) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        assertRange(scanId, "扫描组编号", 1, 255);

        VideoDeviceResultVO device = getOnlineDevice(deviceIdentification);
        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";

        ptzCommander.scanSetLeftBorder(deviceIdentification, channelIdentification, device.getHost(), device.getPort(),
                transport, scanId, gbProtocolVersionResolver.resolveAdapter(device));

        publishPtzEvent(deviceIdentification, channelIdentification, PtzCommandEnum.SCAN_SET_LEFT.getValue(), null, null, null);
    }

    /**
     * 设置自动扫描右边界
     *
     * @param deviceIdentification  设备编号
     * @param channelIdentification 通道编号
     * @param scanId                扫描组号
     */
    public void scanSetRightBorder(String deviceIdentification, String channelIdentification, int scanId) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        assertRange(scanId, "扫描组编号", 1, 255);

        VideoDeviceResultVO device = getOnlineDevice(deviceIdentification);
        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";

        ptzCommander.scanSetRightBorder(deviceIdentification, channelIdentification, device.getHost(), device.getPort(),
                transport, scanId, gbProtocolVersionResolver.resolveAdapter(device));

        publishPtzEvent(deviceIdentification, channelIdentification, PtzCommandEnum.SCAN_SET_RIGHT.getValue(), null, null, null);
    }

    /**
     * 组合控制：方向与变倍在同一条指令里下发
     *
     * <p>方向与变倍至少要给一个。两者都不给时等同于停止，那应该走 {@code STOP} 而不是本命令，
     * 所以这里直接拒绝，避免调用方以为自己下发了动作。</p>
     *
     * @param deviceIdentification  设备编号
     * @param channelIdentification 通道编号
     * @param direction             方向，可为空表示不转动
     * @param moveSpeed             转动速度
     * @param zoomDirection         变倍方向，1 放大 2 缩小，可为空表示不变倍
     * @param zoomSpeed             变倍速度
     */
    public void combinedControl(String deviceIdentification, String channelIdentification,
                                String direction, Integer moveSpeed,
                                Integer zoomDirection, Integer zoomSpeed) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");

        PtzDirectionEnum dirEnum = StrUtil.isBlank(direction)
                ? PtzDirectionEnum.STOP
                : PtzDirectionEnum.fromValue(direction).orElseThrow(() -> BizException.wrap("无效的方向: " + direction));
        int inOut = requireInRangeOrDefault(zoomDirection, "变倍方向", 0, 2, 0);
        assertOptionalRange(moveSpeed, "移动速度", 0, 255);
        assertOptionalRange(zoomSpeed, "变倍速度", 0, 255);
        if (dirEnum == PtzDirectionEnum.STOP && inOut == 0) {
            throw BizException.wrap("组合控制至少要指定方向或变倍");
        }

        VideoDeviceResultVO device = getOnlineDevice(deviceIdentification);
        int mSpeed = (moveSpeed != null && moveSpeed > 0) ? moveSpeed : DEFAULT_SPEED;
        int zSpeed = (zoomSpeed != null && zoomSpeed > 0) ? zoomSpeed : DEFAULT_SPEED;
        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";

        ptzCommander.combinedControl(deviceIdentification, channelIdentification, device.getHost(), device.getPort(),
                transport, dirEnum.getLeftRight(), dirEnum.getUpDown(), inOut, mSpeed, zSpeed, gbProtocolVersionResolver.resolveAdapter(device));

        publishPtzEvent(deviceIdentification, channelIdentification, PtzCommandEnum.COMBINED.getValue(),
                dirEnum.getValue(), mSpeed, null);
    }

    /**
     * 辅助开关控制
     */
    public void auxiliarySwitch(String deviceIdentification, String channelIdentification, int switchId, boolean on) {
        ArgumentAssert.notBlank(deviceIdentification, "设备编号不能为空");
        ArgumentAssert.notBlank(channelIdentification, "通道编号不能为空");
        ArgumentAssert.isTrue(switchId >= 1 && switchId <= 255, "开关编号范围: 1-255");

        VideoDeviceResultVO device = getOnlineDevice(deviceIdentification);
        String transport = StrUtil.isNotBlank(device.getTransport()) ? device.getTransport() : "UDP";

        ptzCommander.auxiliarySwitch(deviceIdentification, channelIdentification, device.getHost(), device.getPort(),
                transport, switchId, on, gbProtocolVersionResolver.resolveAdapter(device));

        publishPtzEvent(deviceIdentification, channelIdentification, PtzCommandEnum.AUX_SWITCH.getValue(), null, null, null);
    }

    private VideoDeviceResultVO getOnlineDevice(String deviceIdentification) {
        VideoDeviceResultVO device = videoDeviceService.getByDeviceIdentification(deviceIdentification);
        if (device == null) {
            throw BizException.wrap("设备不存在: " + deviceIdentification);
        }
        if (!Boolean.TRUE.equals(device.getOnlineStatus())) {
            throw BizException.wrap("设备离线: " + deviceIdentification);
        }
        return device;
    }

    private void publishPtzEvent(String deviceIdentification, String channelIdentification, String commandType,
                                 String direction, Integer speed, Integer presetId) {
        deviceControlEventPublisher.publishPtzCommandExecutedEvent(
                PtzCommandExecutedEventSource.builder()
                        .deviceIdentification(deviceIdentification)
                        .channelIdentification(channelIdentification)
                        .commandType(commandType)
                        .direction(direction)
                        .speed(speed)
                        .presetId(presetId)
                        .build());
    }
}
