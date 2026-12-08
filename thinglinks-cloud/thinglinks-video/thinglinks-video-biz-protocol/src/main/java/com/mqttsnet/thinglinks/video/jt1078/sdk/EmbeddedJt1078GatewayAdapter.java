package com.mqttsnet.thinglinks.video.jt1078.sdk;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078AvCommands;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078PtzCommands;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageId;
import com.mqttsnet.thinglinks.video.jt1078.config.Jt1078Config;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808Session;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808SessionRegistry;
import lombok.RequiredArgsConstructor;
import com.mqttsnet.thinglinks.video.dto.jt1078.Jt1078ConnectionInfo;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078ConnectionManager;
import com.mqttsnet.thinglinks.video.manager.jt1078.VideoInstanceIdentity;
import com.mqttsnet.thinglinks.video.dto.jt1078.Jt1078FileUploadRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.OptionalInt;
import java.util.Optional;

/**
 * Description:
 * 基于平台内置 JT808 信令服务端的网关适配器。
 *
 * <p>平台自身就是网关，指令直接经终端的在线连接下发，不依赖外部网关进程。
 * 通过 {@code thinglinks.video.jt1078.mock-gateway=false} 激活，
 * 与 {@link MockJt1078GatewayAdapter} 互斥。
 *
 * <p>所有下发方法在终端不在线时返回 false 而不是抛异常：
 * 终端离线是常态而非故障，上层据此给出「设备不在线」的提示即可。
 *
 * <p><b>返回 true 只表示指令已写入链路</b>，不表示终端已执行。
 * 终端的执行结果经 0x0001 通用应答返回，而实时音视频是否真正建立
 * 最终以媒体端口是否收到流为准。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EmbeddedJt1078GatewayAdapter implements Jt1078GatewayAdapter {

    /** JT/T 808 的时间字段统一为 BCD[6]，格式 yyMMddHHmmss。 */
    private static final DateTimeFormatter BCD_TIME = DateTimeFormatter.ofPattern("yyMMddHHmmss");

    private final Jt808SessionRegistry sessionRegistry;
    private final Jt1078ConnectionManager connectionManager;
    private final VideoInstanceIdentity instanceIdentity;

    private volatile Jt1078DeviceCallback callback;

    @Override
    public boolean init(Jt1078Config config) {
        log.info("[JT1078] 已启用内置网关适配器，指令经平台自身的 JT808 信令端口下发: signalPort={}",
                config.getSignalPort());
        return true;
    }

    @Override
    public void destroy() {
        log.info("[JT1078] 内置网关适配器已销毁");
    }

    @Override
    public boolean sendRealPlayRequest(String simNumber, Integer channelNo, String streamType,
                                       String mediaServerIp, Integer mediaServerPort) {
        byte[] body = Jt1078AvCommands.liveRequest(
                mediaServerIp, mediaServerPort, channelNo,
                Jt1078AvCommands.DATA_TYPE_AV, resolveStreamType(streamType));
        return send(simNumber, Jt808MessageId.PLATFORM_LIVE_REQUEST, body, "实时音视频请求");
    }

    @Override
    public boolean sendRealPlayControl(String simNumber, Integer channelNo, Integer controlType) {
        byte control = controlType == null
                ? Jt1078AvCommands.CONTROL_CLOSE : controlType.byteValue();
        // 关闭时同时关闭音频与视频（关闭类型 0），切换码流时默认切到子码流。
        byte[] body = Jt1078AvCommands.liveControl(channelNo, control, (byte) 0,
                Jt1078AvCommands.STREAM_TYPE_SUB);
        return send(simNumber, Jt808MessageId.PLATFORM_LIVE_CONTROL, body, "实时传输控制");
    }

    @Override
    public boolean sendPlaybackRequest(String simNumber, Integer channelNo,
                                       LocalDateTime startTime, LocalDateTime endTime,
                                       String mediaServerIp, Integer mediaServerPort) {
        byte[] body = Jt1078AvCommands.playbackRequest(
                mediaServerIp, mediaServerPort, channelNo,
                Jt1078AvCommands.DATA_TYPE_AV, Jt1078AvCommands.STREAM_TYPE_MAIN,
                (byte) 0, (byte) 0, (byte) 0,
                startTime.format(BCD_TIME), endTime.format(BCD_TIME));
        return send(simNumber, Jt808MessageId.PLATFORM_PLAYBACK_REQUEST, body, "录像回放请求");
    }

    @Override
    public boolean sendPlaybackControl(String simNumber, Integer channelNo,
                                       Integer controlType, Integer speed) {
        byte[] body = Jt1078AvCommands.playbackControl(channelNo,
                controlType == null ? 0 : controlType.byteValue(),
                speed == null ? 0 : speed.byteValue(), null);
        return send(simNumber, Jt808MessageId.PLATFORM_PLAYBACK_CONTROL, body, "录像回放控制");
    }

    @Override
    public boolean sendTalkRequest(String simNumber, Integer channelNo,
                                   String mediaServerIp, Integer mediaServerPort) {
        // 对讲复用 0x9101，仅数据类型改为「双向对讲」，码流类型对音频无意义固定填主码流。
        byte[] body = Jt1078AvCommands.liveRequest(
                mediaServerIp, mediaServerPort, channelNo,
                Jt1078AvCommands.DATA_TYPE_TALK, Jt1078AvCommands.STREAM_TYPE_MAIN);
        return send(simNumber, Jt808MessageId.PLATFORM_LIVE_REQUEST, body, "双向对讲请求");
    }

    @Override
    public boolean sendListenRequest(String simNumber, Integer channelNo,
                                     String mediaServerIp, Integer mediaServerPort) {
        // 监听同样复用 0x9101，数据类型改为「监听」；码流类型对纯音频无意义，固定填主码流。
        byte[] body = Jt1078AvCommands.liveRequest(
                mediaServerIp, mediaServerPort, channelNo,
                Jt1078AvCommands.DATA_TYPE_LISTEN, Jt1078AvCommands.STREAM_TYPE_MAIN);
        return send(simNumber, Jt808MessageId.PLATFORM_LIVE_REQUEST, body, "车内监听请求");
    }

    @Override
    public boolean sendPtzRotate(String simNumber, Integer channelNo, byte direction, int speed) {
        return send(simNumber, Jt808MessageId.PLATFORM_PTZ_ROTATE,
                Jt1078PtzCommands.rotate(channelNo, direction, speed), "云台旋转");
    }

    @Override
    public boolean sendPtzFocus(String simNumber, Integer channelNo, byte adjustType) {
        return send(simNumber, Jt808MessageId.PLATFORM_PTZ_FOCUS,
                Jt1078PtzCommands.singleParameter(channelNo, adjustType), "云台调焦");
    }

    @Override
    public boolean sendPtzIris(String simNumber, Integer channelNo, byte adjustType) {
        return send(simNumber, Jt808MessageId.PLATFORM_PTZ_IRIS,
                Jt1078PtzCommands.singleParameter(channelNo, adjustType), "云台光圈");
    }

    @Override
    public boolean sendPtzWiper(String simNumber, Integer channelNo, boolean on) {
        return send(simNumber, Jt808MessageId.PLATFORM_PTZ_WIPER,
                Jt1078PtzCommands.singleParameter(channelNo,
                        on ? Jt1078PtzCommands.SWITCH_ON : Jt1078PtzCommands.SWITCH_OFF), "云台雨刷");
    }

    @Override
    public boolean sendPtzInfrared(String simNumber, Integer channelNo, boolean on) {
        return send(simNumber, Jt808MessageId.PLATFORM_PTZ_INFRARED,
                Jt1078PtzCommands.singleParameter(channelNo,
                        on ? Jt1078PtzCommands.SWITCH_ON : Jt1078PtzCommands.SWITCH_OFF), "红外补光");
    }

    @Override
    public boolean sendPtzZoom(String simNumber, Integer channelNo, byte adjustType) {
        return send(simNumber, Jt808MessageId.PLATFORM_PTZ_ZOOM,
                Jt1078PtzCommands.singleParameter(channelNo, adjustType), "云台变倍");
    }

    @Override
    public boolean sendCaptureRequest(String simNumber, Integer channelNo, Integer count) {
        ByteArrayOutputStream body = new ByteArrayOutputStream(12);
        body.write(channelNo & 0xff);
        int shots = count == null || count <= 0 ? 1 : count;
        body.write((shots >> 8) & 0xff);
        body.write(shots & 0xff);
        // 拍照间隔 1 秒；保存标志 0 表示实时上传；其余画质参数取中间值交由终端自行决定。
        body.write(0x00);
        body.write(0x01);
        body.write(0x00);
        body.write(0x00);
        body.write(0x00);
        body.write(0x00);
        body.write(0x00);
        body.write(0x00);
        body.write(0x00);
        return send(simNumber, Jt808MessageId.PLATFORM_CAPTURE, body.toByteArray(), "远程抓拍");
    }

    @Override
    public OptionalInt queryResourceList(String simNumber, int channelNo,
                                         String startTime, String endTime,
                                         byte dataType, byte streamType, byte storageType) {
        byte[] body = Jt1078AvCommands.queryResourceList(channelNo, startTime, endTime,
                dataType, streamType, storageType);
        return sendForSerial(simNumber, Jt808MessageId.PLATFORM_QUERY_AV_RESOURCE, body, "查询资源列表");
    }

    @Override
    public void setDeviceCallback(Jt1078DeviceCallback callback) {
        this.callback = callback;
    }

    /**
     * 取已设置的设备事件回调。
     *
     * @return 回调，未设置时为空
     */
    public Optional<Jt1078DeviceCallback> deviceCallback() {
        return Optional.ofNullable(callback);
    }

    /**
     * 经终端在线连接下发一条指令。
     *
     * @param simNumber 终端手机号
     * @param messageId 消息 ID
     * @param body      消息体
     * @param action    指令名称，仅用于日志
     * @return 已写入链路返回 true；终端不在线返回 false
     */
    private boolean send(String simNumber, int messageId, byte[] body, String action) {
        return sendForSerial(simNumber, messageId, body, action).isPresent();
    }

    /**
     * 同 {@link #send}，但把本条指令的流水号交出来。
     *
     * <p>有应答的指令（如 0x9205 → 0x1205）靠流水号把应答认回请求，
     * 只回一个布尔值的话，并发查两次就再也分不清哪份应答对应哪次查询。
     */
    private OptionalInt sendForSerial(String simNumber, int messageId, byte[] body, String action) {
        Optional<Jt808Session> session = sessionRegistry.find(simNumber);
        if (session.isEmpty() || !session.get().isActive()) {
            reportUndeliverable(simNumber, action);
            return OptionalInt.empty();
        }
        Jt808Session target = session.get();
        Jt808Message message = target.buildDownlink(messageId, body);
        target.send(message);
        int serialNo = message.getHeader().getSerialNo();
        log.info("[JT1078] {}已下发: sim={}, 指令=0x{}, 流水号={}",
                action, simNumber, String.format("%04x", messageId), serialNo);
        return OptionalInt.of(serialNo);
    }

    @Override
    public boolean sendFileUploadRequest(String simNumber, Jt1078FileUploadRequest request) {
        byte[] body = Jt1078AvCommands.fileUploadRequest(
                request.getFtpHost(), request.getFtpPort(), request.getUsername(),
                request.getPassword(), request.getUploadPath(), request.getChannelNo(),
                request.getStartTime(), request.getEndTime(), request.getAlarmFlag(),
                request.getDataType(), request.getStreamType(), request.getStorageType(),
                request.getCondition());
        return send(simNumber, Jt808MessageId.PLATFORM_FILE_UPLOAD, body, "文件上传指令");
    }

    @Override
    public boolean sendFileUploadControl(String simNumber, int replySerialNo, byte control) {
        byte[] body = Jt1078AvCommands.fileUploadControl(replySerialNo, control);
        return send(simNumber, Jt808MessageId.PLATFORM_FILE_UPLOAD_CONTROL, body, "文件上传控制");
    }

    /**
     * 本副本没有这条连接时，说清楚到底是哪种情况。
     *
     * <p>JT1078 的连接是 Netty Channel，只活在某一个 JVM 里，而在线状态写在共享 Redis。
     * 多副本部署下，设备连在 A 副本、点播请求打到 B 副本是常态。
     * 若这里一律报「终端不在线」，而界面上那台设备明明显示在线，
     * 运维会去查设备和网络，真正的原因却是请求落错了副本。</p>
     *
     * <p>三种情况要分开说：</p>
     * <ul>
     *   <li>Redis 里也没有 → 设备确实不在线</li>
     *   <li>Redis 说在本副本 → 连接已断但记录没清掉，是陈旧记录，顺手清掉</li>
     *   <li>Redis 说在别的副本 → 路由问题，报出持有者，别让人去查设备</li>
     * </ul>
     *
     * @param simNumber 终端手机号
     * @param action    指令名称，仅用于日志
     */
    private void reportUndeliverable(String simNumber, String action) {
        Optional<Jt1078ConnectionInfo> registered = connectionManager.getConnection(simNumber);
        if (registered.isEmpty()) {
            log.warn("[JT1078] 终端不在线，{}未下发: sim={}", action, simNumber);
            return;
        }
        String owner = registered.get().instanceId();
        if (owner == null || instanceIdentity.isSelf(owner)) {
            log.warn("[JT1078] 连接已断但在线记录未清理，{}未下发: sim={}, 已清理该记录", action, simNumber);
            connectionManager.offline(simNumber);
            return;
        }
        log.warn("[JT1078] 终端连接在另一个副本，{}未下发: sim={}, 持有副本={}, 本副本={}；"
                        + "这是请求路由问题不是设备问题，多副本部署需要把命令转发到持有副本",
                action, simNumber, owner, instanceIdentity.nodeId());
    }

    /**
     * 把上层的码流类型标识翻译为标准取值。
     *
     * <p>上层用字符串表达码流（与 GB28181 的命名习惯一致），标准用字节。
     * 无法识别的取值一律按主码流处理——子码流并非所有终端都提供。
     *
     * @param streamType 上层码流标识
     * @return 标准码流类型
     */
    static byte resolveStreamType(String streamType) {
        if (streamType == null) {
            return Jt1078AvCommands.STREAM_TYPE_MAIN;
        }
        String normalized = streamType.trim().toLowerCase();
        return switch (normalized) {
            case "sub", "1", "secondary" -> Jt1078AvCommands.STREAM_TYPE_SUB;
            default -> Jt1078AvCommands.STREAM_TYPE_MAIN;
        };
    }
}
