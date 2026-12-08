package com.mqttsnet.thinglinks.video.gb28181.cmd;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SipCommandEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.source.SipCommandSentEventSource;
import com.mqttsnet.thinglinks.video.enumeration.device.DeviceControlTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.utils.gb28181.SipUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.sip.header.CallIdHeader;
import javax.sip.message.Request;

/**
 * Description:
 * PTZ 云台控制命令发送器。
 * 负责构建和发送 PTZ 相关的 SIP MESSAGE 命令，包括：
 * - 方向控制（上/下/左/右/左上/右上/左下/右下）
 * - 变倍控制（放大/缩小）
 * - 预置位操作（设置/调用/删除）
 * - 巡航控制（开始/停止/添加巡航点/删除巡航点）
 * - 自动扫描（开始/停止/设置左右边界）
 * - 看守位控制（设置/调用/删除）（GB/T 28181-2022）
 * - 拉框放大/缩小（GB/T 28181-2022）
 * - 辅助开关控制
 * <p>
 * PTZ 指令编码遵循 A50F 协议格式（GB/T 28181 附录 A）。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PTZCommander {

    /*
     * GB/T 28181 附录 A 表 A.3 前端设备控制指令码（字节 3）。
     *
     * 这里集中定义，避免各调用点各写各的魔数而撞码，例如：
     * 0x80 同时是巡航开始与扫描开始，0x81 同时是预置位设置、巡航加点与扫描左边界，
     * 0x82 同时是预置位调用、巡航设速度与扫描右边界，0x88/0x89 同时是巡航起停与辅助开关。
     * 设备按字节 3 解码时无从区分，实际行为不可靠。
     *
     * 取值按标准的连续分配：预置位 0x81-0x83，巡航 0x84-0x89，扫描 0x8A-0x8D，辅助开关 0x8E-0x8F。
     * PtzCommandCodeTest 钉住取值两两不重复——撞码是可证伪的，这条测试永久有效。
     */

    /** 预置位 设置 */
    private static final int CMD_PRESET_SET = 0x81;
    /** 预置位 调用 */
    private static final int CMD_PRESET_CALL = 0x82;
    /** 预置位 删除 */
    private static final int CMD_PRESET_DELETE = 0x83;
    /** 巡航 增加巡航点 */
    private static final int CMD_CRUISE_ADD_POINT = 0x84;
    /** 巡航 删除巡航点 */
    private static final int CMD_CRUISE_DELETE_POINT = 0x85;
    /** 巡航 设置巡航速度 */
    private static final int CMD_CRUISE_SET_SPEED = 0x86;
    /** 巡航 设置停留时间 */
    private static final int CMD_CRUISE_SET_STAY_TIME = 0x87;
    /** 巡航 开始 */
    private static final int CMD_CRUISE_START = 0x88;
    /** 巡航 停止 */
    private static final int CMD_CRUISE_STOP = 0x89;
    /** 自动扫描 开始 */
    private static final int CMD_SCAN_START = 0x8A;
    /** 自动扫描 停止 */
    private static final int CMD_SCAN_STOP = 0x8B;
    /** 自动扫描 设置左边界 */
    private static final int CMD_SCAN_SET_LEFT = 0x8C;
    /** 自动扫描 设置右边界 */
    private static final int CMD_SCAN_SET_RIGHT = 0x8D;
    /** 辅助开关 开 */
    private static final int CMD_AUX_SWITCH_ON = 0x8E;
    /** 辅助开关 关 */
    private static final int CMD_AUX_SWITCH_OFF = 0x8F;


    private final SipMessageBuilder sipMessageBuilder;
    private final SIPSender sipSender;
    private final TenantSipConfigProvider tenantSipConfigProvider;
    private final SipCommandEventPublisher sipCommandEventPublisher;
    private final DeviceControlSnGenerator snGenerator;

    /**
     * 发送方向控制命令
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param leftRight  左右方向（0=停止，1=左移，2=右移）
     * @param upDown     上下方向（0=停止，1=上移，2=下移）
     * @param moveSpeed  移动速度（0-255）
     */
    public void directionControl(String deviceIdentification, String channelIdentification,
                                 String deviceIp, int devicePort,
                                 String transport,
                                 int leftRight, int upDown, int moveSpeed,
                                GbProtocolAdapter adapter) {
        String cmdStr = SipUtils.cmdString(leftRight, upDown, 0, moveSpeed, 0);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, cmdStr, "DIRECTION", adapter);
    }

    /**
     * 发送变倍控制命令
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param inOut      变倍方向（0=停止，1=缩小，2=放大）
     * @param zoomSpeed  变倍速度（0-255）
     */
    public void zoomControl(String deviceIdentification, String channelIdentification,
                            String deviceIp, int devicePort,
                            String transport,
                            int inOut, int zoomSpeed,
                                GbProtocolAdapter adapter) {
        String cmdStr = SipUtils.cmdString(0, 0, inOut, 0, zoomSpeed);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, cmdStr, "ZOOM", adapter);
    }

    /**
     * 发送组合控制命令（方向 + 变倍同时控制）
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param leftRight  左右方向
     * @param upDown     上下方向
     * @param inOut      变倍方向
     * @param moveSpeed  移动速度
     * @param zoomSpeed  变倍速度
     */
    public void combinedControl(String deviceIdentification, String channelIdentification,
                                String deviceIp, int devicePort,
                                String transport,
                                int leftRight, int upDown, int inOut,
                                int moveSpeed, int zoomSpeed,
                                GbProtocolAdapter adapter) {
        String cmdStr = SipUtils.cmdString(leftRight, upDown, inOut, moveSpeed, zoomSpeed);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, cmdStr, "COMBINED", adapter);
    }

    /**
     * 停止 PTZ 控制
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     */
    public void stopPtz(String deviceIdentification, String channelIdentification,
                        String deviceIp, int devicePort,
                        String transport,
                                GbProtocolAdapter adapter) {
        String cmdStr = SipUtils.cmdString(0, 0, 0, 0, 0);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, cmdStr, "STOP", adapter);
    }

    /**
     * 预置位 - 设置
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param presetId   预置位编号（1-255）
     */
    public void presetSet(String deviceIdentification, String channelIdentification,
                          String deviceIp, int devicePort,
                          String transport, int presetId,
                                GbProtocolAdapter adapter) {
        String cmdStr = buildPresetCommand(CMD_PRESET_SET, presetId);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, cmdStr, "PRESET_SET:" + presetId, adapter);
    }

    /**
     * 预置位 - 调用
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param presetId   预置位编号
     */
    public void presetCall(String deviceIdentification, String channelIdentification,
                           String deviceIp, int devicePort,
                           String transport, int presetId,
                                GbProtocolAdapter adapter) {
        String cmdStr = buildPresetCommand(CMD_PRESET_CALL, presetId);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, cmdStr, "PRESET_CALL:" + presetId, adapter);
    }

    /**
     * 预置位 - 删除
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param presetId   预置位编号
     */
    public void presetDelete(String deviceIdentification, String channelIdentification,
                             String deviceIp, int devicePort,
                             String transport, int presetId,
                                GbProtocolAdapter adapter) {
        String cmdStr = buildPresetCommand(CMD_PRESET_DELETE, presetId);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, cmdStr, "PRESET_DELETE:" + presetId, adapter);
    }

    /**
     * 巡航 - 开始巡航
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param cruiseId   巡航组编号
     */
    public void cruiseStart(String deviceIdentification, String channelIdentification,
                            String deviceIp, int devicePort,
                            String transport, int cruiseId,
                                GbProtocolAdapter adapter) {
        String cmdStr = buildCruiseCommand(CMD_CRUISE_START, cruiseId, 0);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, cmdStr, "CRUISE_START:" + cruiseId, adapter);
    }

    /**
     * 巡航 - 停止巡航
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param cruiseId   巡航组编号
     */
    public void cruiseStop(String deviceIdentification, String channelIdentification,
                           String deviceIp, int devicePort,
                           String transport, int cruiseId,
                                GbProtocolAdapter adapter) {
        String cmdStr = buildCruiseCommand(CMD_CRUISE_STOP, cruiseId, 0);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, cmdStr, "CRUISE_STOP:" + cruiseId, adapter);
    }

    /**
     * 巡航 - 添加巡航点
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param cruiseId   巡航组编号
     * @param presetId   预置位编号
     * @param speed      巡航速度
     * @param stayTime   停留时间（秒）
     */
    public void cruiseAddPoint(String deviceIdentification, String channelIdentification,
                               String deviceIp, int devicePort,
                               String transport,
                               int cruiseId, int presetId, int speed, int stayTime,
                                GbProtocolAdapter adapter) {
        // 添加预置位到巡航组
        String cmdStr = buildCruiseCommand(CMD_CRUISE_ADD_POINT, cruiseId, presetId);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, cmdStr, "CRUISE_ADD_POINT", adapter);

        // 设置巡航速度
        String speedCmd = buildCruiseCommand(CMD_CRUISE_SET_SPEED, cruiseId, speed);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, speedCmd, "CRUISE_SET_SPEED", adapter);

        // 设置停留时间
        String stayCmd = buildCruiseCommand(CMD_CRUISE_SET_STAY_TIME, cruiseId, stayTime);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, stayCmd, "CRUISE_SET_STAY", adapter);
    }

    /**
     * 巡航 - 删除巡航点
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param cruiseId   巡航组编号
     * @param presetId   预置位编号
     */
    public void cruiseDeletePoint(String deviceIdentification, String channelIdentification,
                                  String deviceIp, int devicePort,
                                  String transport,
                                  int cruiseId, int presetId,
                                GbProtocolAdapter adapter) {
        String cmdStr = buildCruiseCommand(CMD_CRUISE_DELETE_POINT, cruiseId, presetId);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, cmdStr, "CRUISE_DELETE_POINT", adapter);
    }

    /**
     * 自动扫描 - 开始
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param scanId     扫描组编号
     * @param speed      扫描速度
     */
    public void scanStart(String deviceIdentification, String channelIdentification,
                          String deviceIp, int devicePort,
                          String transport, int scanId, int speed,
                                GbProtocolAdapter adapter) {
        String cmdStr = buildScanCommand(CMD_SCAN_START, scanId, speed);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, cmdStr, "SCAN_START:" + scanId, adapter);
    }

    /**
     * 自动扫描 - 停止
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param scanId     扫描组编号
     */
    public void scanStop(String deviceIdentification, String channelIdentification,
                         String deviceIp, int devicePort,
                         String transport, int scanId,
                                GbProtocolAdapter adapter) {
        String cmdStr = buildScanCommand(CMD_SCAN_STOP, scanId, 0);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, cmdStr, "SCAN_STOP:" + scanId, adapter);
    }

    /**
     * 自动扫描 - 设置左边界
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param scanId     扫描组编号
     */
    public void scanSetLeftBorder(String deviceIdentification, String channelIdentification,
                                  String deviceIp, int devicePort,
                                  String transport, int scanId,
                                GbProtocolAdapter adapter) {
        String cmdStr = buildScanCommand(CMD_SCAN_SET_LEFT, scanId, 0);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, cmdStr, "SCAN_LEFT_BORDER:" + scanId, adapter);
    }

    /**
     * 自动扫描 - 设置右边界
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param scanId     扫描组编号
     */
    public void scanSetRightBorder(String deviceIdentification, String channelIdentification,
                                   String deviceIp, int devicePort,
                                   String transport, int scanId,
                                GbProtocolAdapter adapter) {
        String cmdStr = buildScanCommand(CMD_SCAN_SET_RIGHT, scanId, 0);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, cmdStr, "SCAN_RIGHT_BORDER:" + scanId, adapter);
    }

    /**
     * 辅助开关控制
     *
     * @param deviceIdentification   设备国标编号
     * @param channelIdentification  通道国标编号
     * @param deviceIp   设备 IP
     * @param devicePort 设备 SIP 端口
     * @param transport  传输协议
     * @param switchId   开关编号（1-255）
     * @param on         true=开启，false=关闭
     */
    public void auxiliarySwitch(String deviceIdentification, String channelIdentification,
                                String deviceIp, int devicePort,
                                String transport, int switchId, boolean on,
                                GbProtocolAdapter adapter) {
        String cmdStr = buildAuxSwitchCommand(switchId, on);
        sendPtzCommand(deviceIdentification, channelIdentification, deviceIp, devicePort, transport, cmdStr,
                "AUX_SWITCH:" + switchId + "=" + (on ? "ON" : "OFF"), adapter);
    }

    /**
     * 发送 PTZ 控制命令（通过 SIP MESSAGE + DeviceControl XML）
     */
    private void sendPtzCommand(String deviceIdentification, String channelIdentification,
                                String deviceIp, int devicePort,
                                String transport, String ptzCmd, String operation,
                                GbProtocolAdapter adapter) {
        try {
            TenantSipConfig tenantConfig = tenantSipConfigProvider.resolve();

            String sn = String.valueOf(snGenerator.next());
            // 复用适配器的通用设备控制构造：XML 声明的编码由 adapter.getEncoding() 决定，
            // PTZ 因此和其余控制命令走同一条版本适配路径，不再自己写死 GB2312。
            String xml = adapter.buildDeviceControlXml(
                    sn, channelIdentification, DeviceControlTypeEnum.PTZ, ptzCmd);

            CallIdHeader callId = sipSender.getNewCallIdHeader(tenantConfig.getEffectiveHost(), transport);
            Request request = sipMessageBuilder.buildMessageRequest(
                    deviceIdentification, deviceIp, devicePort, transport, xml, callId, tenantConfig,
                    adapter.getEncoding());

            sipSender.transmitRequest(tenantConfig.getEffectiveHost(), request);

            log.debug("发送PTZ控制({}): deviceIdentification={}, channelIdentification={}, cmd={}",
                    operation, deviceIdentification, channelIdentification, ptzCmd);

            sipCommandEventPublisher.publishSipCommandSentEvent(
                    SipCommandSentEventSource.builder()
                            .commandType("PTZ_" + operation)
                            .deviceIdentification(deviceIdentification)
                            .channelIdentification(channelIdentification)
                            .callId(callId.getCallId())
                            .sipMethod("MESSAGE")
                            .build());
        } catch (Exception e) {
            log.error("发送PTZ控制({})失败: deviceIdentification={}, channelIdentification={}",
                    operation, deviceIdentification, channelIdentification, e);
            throw BizException.wrap("发送PTZ控制失败: " + e.getMessage());
        }
    }

    /**
     * 构建设备控制 XML（PTZ 命令）
     */

    /**
     * 构建 A50F 前端控制指令。
     *
     * <p>字节布局按 GB/T 28181 附录 A：
     * 字节0 {@code A5}、字节1 {@code 0F}（组合码高 4 位固定 0）、字节2 地址低 8 位、
     * 字节3 指令码、字节4 数据1、字节5 数据2、
     * 字节6 数据3（高 4 位是变倍速度，<b>低 4 位是地址高 4 位</b>）、
     * 字节7 校验码 = 前 7 字节之和 mod 256。</p>
     *
     * <p>速度与停留时间一律写进<b>数据2</b>这个完整字节，字节6 恒为 0。
     * 若把参数写满整个字节6，会把地址高 4 位污染成非 0
     * （speed=50 → 0x32 → 地址从 0x001 变成 0x201），设备按错误地址解码后静默丢弃指令。</p>
     *
     * @param cmdCode 指令码，取值见本类顶部的常量表
     * @param data1   数据1，通常是巡航组号或扫描组号，没有就传 0
     * @param data2   数据2，通常是预置位号、速度或停留时间，没有就传 0
     * @return 16 位十六进制指令字符串
     */
    private String buildFrontEndCommand(int cmdCode, int data1, int data2) {
        int b0 = 0xA5;
        int b1 = 0x0F;
        int b2 = 0x01;
        int d1 = data1 & 0xFF;
        int d2 = data2 & 0xFF;
        int d3 = 0x00;
        int checkCode = (b0 + b1 + b2 + cmdCode + d1 + d2 + d3) % 0x100;
        return String.format("%02X%02X%02X%02X%02X%02X%02X%02X",
                b0, b1, b2, cmdCode, d1, d2, d3, checkCode);
    }

    /**
     * 构建预置位指令码
     *
     * @param cmdCode  指令码
     * @param presetId 预置位编号
     * @return A50F 指令字符串
     */
    private String buildPresetCommand(int cmdCode, int presetId) {
        return buildFrontEndCommand(cmdCode, 0, presetId);
    }

    /**
     * 构建巡航指令码
     *
     * @param cmdCode  巡航子命令
     * @param cruiseId 巡航组编号，落数据1
     * @param data2    预置位号、速度或停留时间，落数据2；开始与停止传 0
     * @return A50F 指令字符串
     */
    private String buildCruiseCommand(int cmdCode, int cruiseId, int data2) {
        return buildFrontEndCommand(cmdCode, cruiseId, data2);
    }

    /**
     * 构建扫描指令码
     *
     * @param cmdCode 扫描子命令
     * @param scanId  扫描组编号，落数据1
     * @param speed   扫描速度，落数据2；停止与设边界传 0
     * @return A50F 指令字符串
     */
    private String buildScanCommand(int cmdCode, int scanId, int speed) {
        return buildFrontEndCommand(cmdCode, scanId, speed);
    }

    /**
     * 构建辅助开关指令码
     *
     * @param switchId 开关编号
     * @param on       是否开启
     * @return A50F 指令字符串
     */
    private String buildAuxSwitchCommand(int switchId, boolean on) {
        return buildFrontEndCommand(on ? CMD_AUX_SWITCH_ON : CMD_AUX_SWITCH_OFF, 0, switchId);
    }
}
