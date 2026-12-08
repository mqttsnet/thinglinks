package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.vo.save.device.DeviceControlSaveVO;
import com.mqttsnet.thinglinks.video.vo.save.device.PtzControlSaveVO;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import com.mqttsnet.thinglinks.video.vo.result.device.ProtocolAccessResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelPresetResultVO;
import com.mqttsnet.thinglinks.video.vo.result.record.DeviceRecordResultVO;

/**
 * Description:
 * 统一设备接入协议抽象接口。
 *
 * <p>所有视频设备接入协议（GB28181、JT/T 1078、ONVIF）必须实现此接口，
 * 业务层（PlayService 等）仅依赖此接口，不直接依赖具体协议实现，
 * 实现协议间完全隔离。
 *
 * <p>设计原则：
 * <ul>
 *     <li>每种协议一个独立实现，放在独立的包中（gb28181/、jt1078/、onvif/）</li>
 *     <li>修改任何一种协议的实现不影响其他协议</li>
 *     <li>新增协议只需新增实现类并注册到 {@link DeviceAccessProtocolFactory}</li>
 *     <li>不支持的操作抛出 {@link UnsupportedOperationException}</li>
 * </ul>
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 * @see DeviceAccessProtocolFactory
 * @see AccessProtocolEnum
 * @see Gb28181AccessProtocol
 */
public interface DeviceAccessProtocol {

    /**
     * 该设备能否从设备侧起播录像。
     * <p>与无参的 {@link #supportsPlayback()} 分工不同：无参那个回答「本协议实现了设备侧回放没有」，
     * 用于协议接入说明；这个回答「这台设备支持不支持」——同协议下逐台可能不同，
     * 比如 ONVIF 的 Profile G 回放是可选功能，设备不报 Replay 服务就没有。
     *
     * @param deviceIdentification 设备标识
     * @return 支持返回 true
     */
    default boolean supportsPlayback(String deviceIdentification) {
        return supportsPlayback();
    }

    /**
     * 该设备是否支持检索设备端录像时段。
     * 与 {@link #supportsPlayback()} 是两件事：能列出录像不代表能起播。
     * 带设备标识是因为这个能力逐台不同——ONVIF 的 Profile G 是可选功能，
     * 同一协议下有的相机报了检索服务、有的没有；GB28181 还需要本地完成 RecordInfo
     * 多包聚合后才能开放同步列表。
     *
     * @param deviceIdentification 设备标识
     * @return 支持返回 true
     */
    default boolean supportsDeviceRecordSearch(String deviceIdentification) {
        return false;
    }

    /**
     * 获取协议类型。
     *
     * @return 当前实现对应的协议枚举值
     */
    AccessProtocolEnum getProtocolType();

    // ========== 实时预览 ==========

    /**
     * 发起实时视频播放。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @return 流信息（包含多协议 URL），流尚未就绪时仅包含基本信息
     */
    StreamInfo startRealPlay(String deviceIdentification, String channelIdentification);

    /**
     * 停止实时播放。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     */
    void stopRealPlay(String deviceIdentification, String channelIdentification);

    /**
     * 获取当前流信息。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @return 流信息，不存在时返回 {@link Optional#empty()}
     */
    Optional<StreamInfo> getStreamInfo(String deviceIdentification, String channelIdentification);

    // ========== 录像回放 ==========

    /**
     * 发起录像回放。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param startTime 回放起始时间
     * @param endTime   回放结束时间
     * @return 流信息
     */
    StreamInfo startPlayback(String deviceIdentification, String channelIdentification, LocalDateTime startTime, LocalDateTime endTime);

    /**
     * 停止录像回放。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     */
    void stopPlayback(String deviceIdentification, String channelIdentification);

    /**
     * 回放暂停。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     */
    default void pausePlayback(String deviceIdentification, String channelIdentification) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support pausePlayback");
    }

    /**
     * 回放恢复。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     */
    default void resumePlayback(String deviceIdentification, String channelIdentification) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support resumePlayback");
    }

    /**
     * 设置回放倍速。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param speed     倍速值（如 0.5、1.0、2.0、4.0）
     */
    default void setPlaybackSpeed(String deviceIdentification, String channelIdentification, Double speed) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support setPlaybackSpeed");
    }

    /**
     * 回放拖拽定位。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification    设备标识
     * @param channelIdentification   通道标识
     * @param seekSeconds 相对起始时间的秒数偏移
     */
    default void seekPlayback(String deviceIdentification, String channelIdentification, Long seekSeconds) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support seekPlayback");
    }

    // ========== PTZ 控制 ==========

    /**
     * 执行完整 PTZ 控制命令。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param saveVO PTZ 控制命令
     */
    default void executePtzControl(PtzControlSaveVO saveVO) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support executePtzControl");
    }

    /**
     * PTZ 方向控制。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param direction 方向（UP / DOWN / LEFT / RIGHT / LEFT_UP / RIGHT_UP / LEFT_DOWN / RIGHT_DOWN）
     * @param speed     速度（1-255）
     */
    default void ptzDirection(String deviceIdentification, String channelIdentification, String direction, Integer speed) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support ptzDirection");
    }

    /**
     * PTZ 停止。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     */
    /**
     * 按需校准设备时间。
     *
     * <p><b>GB28181 设备落到这个默认实现是正确行为，不是缺口。</b>
     * 国标的对时走的是「设备 REGISTER 时平台在 200 OK 里回 {@code Date} 头，设备据此校时」，
     * 由平台被动应答完成，没有按需触发的机制——想强制校时只能等它下一次注册。
     * 抛出并说明这一点，比静默无操作诚实。</p>
     *
     * @param deviceIdentification  设备编号
     * @param channelIdentification 通道编号，设备级操作时可为空
     */
    default void syncDeviceTime(String deviceIdentification, String channelIdentification) {
        throw new UnsupportedOperationException(
                getProtocolType().getValue() + " does not support on-demand syncDeviceTime");
    }

    /**
     * 绝对定位：把云台转到指定坐标。
     *
     * <p>GB/T 28181 的 A50F 前端控制指令集里<b>没有</b>绝对定位，所以国标设备会落到这个
     * 默认实现抛出不支持——这是协议能力差异，不是缺口。前端应当按能力位置灰而不是让用户点了才失败。</p>
     *
     * @param deviceIdentification  设备编号
     * @param channelIdentification 通道编号
     * @param pan                   水平坐标，-1~1
     * @param tilt                  垂直坐标，-1~1
     * @param zoom                  变倍坐标，0~1
     * @param speed                 转动速度，null 表示交给设备默认
     */
    default void ptzAbsoluteMove(String deviceIdentification, String channelIdentification,
                                 double pan, double tilt, double zoom, Double speed) {
        throw new UnsupportedOperationException(
                getProtocolType().getValue() + " does not support ptzAbsoluteMove");
    }

    /**
     * 相对定位：在当前位置上做增量移动。
     *
     * @param deviceIdentification  设备编号
     * @param channelIdentification 通道编号
     * @param pan                   水平位移
     * @param tilt                  垂直位移
     * @param zoom                  变倍位移
     * @param speed                 转动速度，null 表示交给设备默认
     */
    default void ptzRelativeMove(String deviceIdentification, String channelIdentification,
                                 double pan, double tilt, double zoom, Double speed) {
        throw new UnsupportedOperationException(
                getProtocolType().getValue() + " does not support ptzRelativeMove");
    }

    default void ptzStop(String deviceIdentification, String channelIdentification) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support ptzStop");
    }

    /**
     * PTZ 变倍控制。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param zoomType  变倍类型（ZOOM_IN / ZOOM_OUT）
     * @param speed     速度（1-255）
     */
    default void ptzZoom(String deviceIdentification, String channelIdentification, String zoomType, Integer speed) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support ptzZoom");
    }

    /**
     * 预置位操作。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param command   操作指令（SET / CALL / DELETE）
     * @param presetId  预置位编号
     */
    default void ptzPreset(String deviceIdentification, String channelIdentification, String command, Integer presetId) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support ptzPreset");
    }

    /**
     * 按协议原生标识做预置位操作。
     * <p>各协议的预置位身份不是一回事：国标是 1-255 的整数编号，ONVIF 是设备自己给的
     * 不透明字符串 token。上层统一按 token 调用，由各实现自己翻译。
     * <p>默认实现把 token 当十进制整数解析后委托给 {@link #ptzPreset}——整数编号型的协议
     * （国标及以后同类协议）因此零改动；token 不是数字的协议必须覆盖本方法。
     *
     * @param deviceIdentification  设备编号
     * @param channelIdentification 通道编号
     * @param command               SET 设置 / CALL 调用 / DELETE 删除
     * @param presetToken           预置位原生标识
     */
    default void ptzPresetByToken(String deviceIdentification, String channelIdentification,
                                  String command, String presetToken) {
        int presetId;
        try {
            presetId = Integer.parseInt(presetToken == null ? "" : presetToken.trim());
        } catch (NumberFormatException notNumeric) {
            // 这里不是"协议不支持这个操作"，而是"传进来的标识形状不对"——是一个用户改得了的输入错误。
            // 抛 UnsupportedOperationException 的话全局异常处理会把它归到未知异常，
            // 前端拿到的 msg 是"系统繁忙~请稍后再试~"，真正的原因只留在 errorMsg 里没人看。
            throw BizException.wrap(
                    getProtocolType().getValue() + " 只认整数预置位编号，收到: " + presetToken);
        }
        ptzPreset(deviceIdentification, channelIdentification, command, presetId);
    }

    /**
     * 是否支持从设备查询预置位列表。
     * <p>与"能不能调用预置位"是两件事：几乎所有协议都能调用，能把设备上已有的位<b>列出来</b>
     * 的却是少数。列不出来时页面只能让人盲填编号，所以这个能力位要单独回答。
     *
     * @return 默认返回 {@code false}
     */
    default boolean supportsPresetQuery() {
        return false;
    }

    /**
     * 从设备查询预置位列表，<b>同步</b>返回。
     * <p>国标的预置位目录靠 SIP 应答异步回来，实现里自己把它等成同步；ONVIF 这类
     * 请求-响应协议一次调用就能拿到。调用方不必知道其中差别。
     * <p>默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification  设备编号
     * @param channelIdentification 通道编号
     * @return 设备上的预置位；设备上一个都没有时返回空列表
     */
    default List<VideoChannelPresetResultVO> listPresets(String deviceIdentification,
                                                         String channelIdentification) {
        throw new UnsupportedOperationException(
                getProtocolType().getValue() + " does not support listPresets");
    }

    // ========== 设备控制 ==========

    /**
     * 远程重启设备。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification 设备标识
     */
    @Deprecated
    default void reboot(String deviceIdentification) {
        throw new UnsupportedOperationException("reboot requires channelIdentification");
    }

    /**
     * 远程重启设备。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     */
    default void reboot(String deviceIdentification, String channelIdentification) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support reboot");
    }

    /**
     * 布防 / 撤防。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification 设备标识
     * @param enable   {@code true} 布防，{@code false} 撤防
     */
    @Deprecated
    default void guard(String deviceIdentification, Boolean enable) {
        throw new UnsupportedOperationException("guard requires channelIdentification");
    }

    /**
     * 布防 / 撤防。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param enable                {@code true} 布防，{@code false} 撤防
     */
    default void guard(String deviceIdentification, String channelIdentification, Boolean enable) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support guard");
    }

    /**
     * 开始 / 停止录像。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param start     {@code true} 开始录像，{@code false} 停止录像
     */
    default void recordControl(String deviceIdentification, String channelIdentification, Boolean start) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support recordControl");
    }

    /**
     * 执行完整设备控制命令。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param saveVO 设备控制命令
     */
    default void executeDeviceControl(DeviceControlSaveVO saveVO) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support executeDeviceControl");
    }

    // ========== 设备查询 ==========

    /**
     * 查询设备目录（通道列表）。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification 设备标识
     */
    default void queryCatalog(String deviceIdentification) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support queryCatalog");
    }

    /**
     * 查询设备信息。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification 设备标识
     */
    default void queryDeviceInfo(String deviceIdentification) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support queryDeviceInfo");
    }

    /**
     * 查询设备端录像。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param startTime             查询起始时间
     * @param endTime               查询结束时间
     * @param type                  录像类型
     */
    default void queryRecordInfo(String deviceIdentification, String channelIdentification,
                                 LocalDateTime startTime, LocalDateTime endTime, String type) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support queryRecordInfo");
    }

    /**
     * 同步列出设备端录像时段。
     * 与 {@link #queryRecordInfo} 的区别是当场返回结果：请求-响应协议一次调用就能拿到，
     * GB28181 则由协议层先收齐异步 SIP 分包再返回。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @param startTime             查询起始时间
     * @param endTime               查询结束时间
     * @return 录像时段，无录像时为空列表
     */
    default List<DeviceRecordResultVO> listDeviceRecords(
            String deviceIdentification, String channelIdentification,
            LocalDateTime startTime, LocalDateTime endTime) {
        throw new UnsupportedOperationException(
                getProtocolType().getValue() + " does not support listDeviceRecords");
    }

    // ========== 告警 ==========

    /**
     * 订阅设备告警。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification 设备标识
     */
    default void subscribeAlarm(String deviceIdentification) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support subscribeAlarm");
    }

    // ========== 语音广播 ==========

    /**
     * 发起语音广播。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     * @return 语音广播流信息
     */
    default StreamInfo startBroadcast(String deviceIdentification, String channelIdentification) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support startBroadcast");
    }

    /**
     * 停止语音广播。
     * 默认抛出 {@link UnsupportedOperationException}，子类按需覆盖。
     *
     * @param deviceIdentification  设备标识
     * @param channelIdentification 通道标识
     */
    default void stopBroadcast(String deviceIdentification, String channelIdentification) {
        throw new UnsupportedOperationException(getProtocolType().getValue() + " does not support stopBroadcast");
    }

    // ========== 能力查询 ==========

    /**
     * 是否支持实时播放。
     *
     * @return 默认返回 {@code true}
     */
    default boolean supportsRealPlay() {
        return true;
    }

    /**
     * 是否支持录像回放。
     *
     * @return 默认返回 {@code true}
     */
    default boolean supportsPlayback() {
        return true;
    }

    /**
     * 是否支持 PTZ 控制。
     *
     * @return 默认返回 {@code false}
     */
    default boolean supportsPtz() {
        return false;
    }

    /**
     * 是否支持语音广播。
     *
     * @return 默认返回 {@code false}
     */
    default boolean supportsBroadcast() {
        return false;
    }

    /**
     * 是否支持下发设备端录像开关。
     * <p>与「平台把流录到自己磁盘」是两回事：这里问的是能不能命令设备用自己的存储录像。
     * 录像计划的设备录像类型只有在这个能力为真时才有意义，因此计划保存与激活都以它为准，
     * 挡在前面，不留到调度时静默跳过。
     *
     * @return 默认返回 {@code false}
     */
    default boolean supportsDeviceRecordControl() {
        return false;
    }

    /**
     * 描述本协议在当前实例上的接入方式，供「服务配置 → 接入协议」页面展示。
     * <p>协议自己最清楚监听在哪、需要什么适配器、设备该怎么连，所以由各实现提供；
     * 调用方只负责汇总，不必知道任何协议细节。
     * <p>默认按「平台主动拉流、无监听端口」描述——RTSP/ONVIF 就是这一类。
     *
     * @return 接入协议状态
     */
    default ProtocolAccessResultVO accessInfo() {
        return ProtocolAccessResultVO.builder()
                .protocol(getProtocolType().getValue())
                .protocolName(getProtocolType().getDesc())
                .accessMode("PULL")
                .available(Boolean.TRUE)
                .endpoints(java.util.List.of())
                .capabilities(new ProtocolAccessResultVO.Capabilities(
                        supportsRealPlay(), supportsPlayback(), supportsPtz(), supportsBroadcast()))
                .guidance("平台主动向设备拉流，无需设备回连；在「设备列表」新增设备并填写拉流地址即可。")
                .mediaPath("流媒体节点直接去设备拉流，码流不经过本服务")
                .steps(List.of(
                        "在设备列表新增设备，填写拉流地址与账号密码",
                        "点播时平台让流媒体节点去拉这个地址",
                        "无人观看时平台通知流媒体节点断开，避免空占资源"))
                .build();
    }
}
