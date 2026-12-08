package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.vo.result.record.DeviceRecordResultVO;
import com.mqttsnet.thinglinks.video.jt1078.service.Jt1078RecordSearchService;
import cn.hutool.core.util.NumberUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.constants.VideoDeviceDefaults;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.enumeration.device.PtzCommandEnum;
import com.mqttsnet.thinglinks.video.vo.save.device.PtzControlSaveVO;
import com.mqttsnet.thinglinks.video.enumeration.device.PtzDirectionEnum;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.jt1078.cmd.Jt1078ControlCommander;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078PtzCommands;
import com.mqttsnet.thinglinks.video.jt1078.cmd.Jt1078PlayCommander;
import com.mqttsnet.thinglinks.video.jt1078.config.Jt1078Config;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamPreparer;
import com.mqttsnet.thinglinks.video.enumeration.stream.SsrcPrefixEnum;
import com.mqttsnet.thinglinks.video.service.stream.PlaybackRequestGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Optional;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078MediaServer;
import com.mqttsnet.thinglinks.video.vo.result.device.ProtocolAccessResultVO;
import com.mqttsnet.thinglinks.video.jt1078.server.Jt808SignalServer;
import java.util.List;

/**
 * Description:
 * JT/T 1078 协议接入实现。
 *
 * <p>实现 {@link DeviceAccessProtocol} 统一接入接口，
 * 内部委托给 {@link Jt1078PlayCommander} 和 {@link Jt1078ControlCommander} 完成指令发送。
 *
 * <p>JT/T 1078 协议特点：
 * <ul>
 *     <li>支持实时音视频（supportsRealPlay = true）</li>
 *     <li>支持历史视频回放（supportsPlayback = true）</li>
 *     <li>支持云台控制（0x9301–0x9306：旋转/调焦/光圈/雨刷/红外补光/变倍），无预置位与巡航</li>
 *     <li>不支持语音广播（supportsBroadcast = false）</li>
 * </ul>
 *
 * <p>设备标识使用 SIM 卡号，通道标识使用逻辑通道号的字符串形式。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 * @see DeviceAccessProtocol
 * @see AccessProtocolEnum#JT1078
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Jt1078AccessProtocol implements DeviceAccessProtocol {


    /**
     * 取设备配置的流媒体节点标识。
     *
     * <p>设备不存在时回落为占位值 auto，让选节点环节自行挑一个在线节点。
     * 这里不抛异常：设备档案的存在性在更上层已经校验过，
     * 此处再抛一次只会把「节点选择」的问题伪装成「设备不存在」。
     *
     * @param deviceIdentification 终端手机号
     * @return 流媒体节点标识
     */
    private String resolveMediaIdentification(String deviceIdentification) {
        var device = videoDeviceService.getByDeviceIdentification(deviceIdentification);
        return device == null ? VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO
                : device.getMediaIdentification();
    }

    /**
     * 协议标签，用于日志与异常文案。
     */
    private static final String PROTOCOL_TAG = "JT1078";

    /**
     * 实时预览默认请求主码流。
     */
    private static final String JT1078_MAIN_STREAM = "MAIN";

    /** 逻辑通道号下界，JT/T 1078 的通道号从 1 开始。 */
    private static final int MIN_CHANNEL_NO = 1;

    /** 逻辑通道号上界，报文里只有一个字节。 */
    private static final int MAX_CHANNEL_NO = 255;

    /** 辅助开关编号：雨刷。 */
    private static final int AUX_SWITCH_WIPER = 1;

    /** 辅助开关编号：红外补光。 */
    private static final int AUX_SWITCH_INFRARED = 2;

    /**
     * 未配置时的取流等待超时（毫秒）。
     */
    private static final long DEFAULT_STREAM_READY_TIMEOUT_MILLIS = 15_000L;

    private final Jt1078PlayCommander playCommander;
    private final Jt1078ControlCommander controlCommander;
    private final Jt1078Config jt1078Config;
    private final SipConfig sipConfig;
    private final Jt1078MediaServer jt1078MediaServer;
    private final Jt808SignalServer jt808SignalServer;
    private final StreamInfoManager streamInfoManager;
    private final StreamReadyAwaiter streamReadyAwaiter;
    private final Jt1078StreamPreparer streamPreparer;
    private final VideoDeviceService videoDeviceService;
    private final Jt1078RecordSearchService recordSearchService;

    @Override
    public AccessProtocolEnum getProtocolType() {
        return AccessProtocolEnum.JT1078;
    }

    @Override
    public StreamInfo startRealPlay(String deviceIdentification, String channelIdentification) {
        requireStreamPathReady();
        Integer channelNo = parseChannelNo(channelIdentification);
        MediaEndpoint endpoint = requireMediaEndpoint();
        String mediaIdentification = resolveMediaIdentification(deviceIdentification);

        // 起播必然新开一路流（下面 prepare 会重新分配 SSRC 与端口），所以缓存里那条一定是上一轮的。
        // 不先清掉，等待方会立刻命中旧记录并把旧地址返回——那路流早已销毁，调用方一拉就是 401。
        // 只在停止时清不够：超时和进程崩溃都会留下旧记录，它会一直被返回到自己过期为止。
        evictStreamInfo(deviceIdentification, channelNo, InviteSessionTypeEnum.PLAY.getValue());
        // 先备好流媒体侧资源再下发指令：终端收到指令后立刻推流，
        // 若此时转推会话尚未登记，最初若干帧会因找不到目的地而丢弃。
        streamPreparer.prepare(deviceIdentification, channelNo, mediaIdentification,
                SsrcPrefixEnum.PLAY, InviteSessionTypeEnum.PLAY.getValue());
        try {
            log.info("[JT1078] startRealPlay: simNumber={}, channelNo={}, mediaIp={}, mediaPort={}",
                    deviceIdentification, channelNo, endpoint.ip(), endpoint.port());
            // 下发给终端的是平台自己的媒体接入端口，不是流媒体节点的端口——
            // 1078 裸流必须先经平台转封装。
            boolean sent = playCommander.startRealPlay(deviceIdentification, channelNo,
                    JT1078_MAIN_STREAM, endpoint.ip(), endpoint.port());
            if (!sent) {
                throw BizException.wrap("JT1078 实时预览下发失败: deviceIdentification={}, channelIdentification={}",
                        deviceIdentification, channelIdentification);
            }
            return streamReadyAwaiter.await(PROTOCOL_TAG, deviceIdentification, String.valueOf(channelNo),
                    InviteSessionTypeEnum.PLAY.getValue(), resolveStreamReadyTimeout());
        } catch (RuntimeException e) {
            streamPreparer.release(deviceIdentification, channelNo, mediaIdentification);
            throw e;
        }
    }

    @Override
    public void stopRealPlay(String deviceIdentification, String channelIdentification) {
        log.info("[JT1078] stopRealPlay: simNumber={}, channelNo={}", deviceIdentification, channelIdentification);
        Integer channelNo = parseChannelNo(channelIdentification);
        try {
            playCommander.stopRealPlay(deviceIdentification, channelNo);
        } finally {
            // 指令下发失败也要释放本地资源，否则 SSRC 与节点端口会一直占着。
            streamPreparer.release(deviceIdentification, channelNo,
                    resolveMediaIdentification(deviceIdentification));
            evictStreamInfo(deviceIdentification, channelNo, InviteSessionTypeEnum.PLAY.getValue());
        }
    }

    @Override
    public Optional<StreamInfo> getStreamInfo(String deviceIdentification, String channelIdentification) {
        Integer channelNo = parseChannelNo(channelIdentification);
        return streamInfoManager.get(deviceIdentification, String.valueOf(channelNo),
                InviteSessionTypeEnum.PLAY.getValue());
    }

    @Override
    public StreamInfo startPlayback(String deviceIdentification, String channelIdentification,
                                    LocalDateTime startTime, LocalDateTime endTime) {
        requireStreamPathReady();
        Integer channelNo = parseChannelNo(channelIdentification);
        MediaEndpoint endpoint = requireMediaEndpoint();
        String mediaIdentification = resolveMediaIdentification(deviceIdentification);

        // 与实时预览同理：先备好流媒体侧资源再下发指令。
        // 少了这一步，终端会往一个没人监听的端口推流，等待流就绪必然超时——
        // 而指令下发是成功的，日志上看像终端不配合，实际是平台没准备接收端。
        // SSRC 前缀用 PLAYBACK，与实时流分开，避免历史流占用实时流的号段。
        evictStreamInfo(deviceIdentification, channelNo, InviteSessionTypeEnum.PLAYBACK.getValue());
        streamPreparer.prepare(deviceIdentification, channelNo, mediaIdentification,
                SsrcPrefixEnum.PLAYBACK, InviteSessionTypeEnum.PLAYBACK.getValue());
        try {
            log.info("[JT1078] startPlayback: simNumber={}, channelNo={}, startTime={}, endTime={}",
                    deviceIdentification, channelNo, startTime, endTime);
            boolean sent = playCommander.startPlayback(deviceIdentification, channelNo, startTime, endTime,
                    endpoint.ip(), endpoint.port());
            if (!sent) {
                throw BizException.wrap("JT1078 录像回放下发失败: deviceIdentification={}, channelIdentification={}",
                        deviceIdentification, channelIdentification);
            }
            return streamReadyAwaiter.await(PROTOCOL_TAG, deviceIdentification, String.valueOf(channelNo),
                    InviteSessionTypeEnum.PLAYBACK.getValue(), resolveStreamReadyTimeout());
        } catch (RuntimeException e) {
            streamPreparer.release(deviceIdentification, channelNo, mediaIdentification);
            throw e;
        }
    }

    @Override
    public void stopPlayback(String deviceIdentification, String channelIdentification) {
        log.info("[JT1078] stopPlayback: simNumber={}, channelNo={}", deviceIdentification, channelIdentification);
        Integer channelNo = parseChannelNo(channelIdentification);
        try {
            playCommander.stopPlayback(deviceIdentification, channelNo);
        } finally {
            // 指令下发失败也要释放本地资源，否则 SSRC 与节点端口会一直占着。
            // 每次回放漏一份，攒够了整个号段就分配不出来。
            streamPreparer.release(deviceIdentification, channelNo,
                    resolveMediaIdentification(deviceIdentification));
            evictStreamInfo(deviceIdentification, channelNo, InviteSessionTypeEnum.PLAYBACK.getValue());
        }
    }

    @Override
    public void pausePlayback(String deviceIdentification, String channelIdentification) {
        log.info("[JT1078] pausePlayback: simNumber={}, channelNo={}", deviceIdentification, channelIdentification);
        Integer channelNo = parseChannelNo(channelIdentification);
        // controlType=1 表示暂停
        controlCommander.playbackControl(deviceIdentification, channelNo, 1, 0);
    }

    @Override
    public void resumePlayback(String deviceIdentification, String channelIdentification) {
        log.info("[JT1078] resumePlayback: simNumber={}, channelNo={}", deviceIdentification, channelIdentification);
        Integer channelNo = parseChannelNo(channelIdentification);
        // controlType=0 表示正常播放
        controlCommander.playbackControl(deviceIdentification, channelNo, 0, 0);
    }

    @Override
    public void setPlaybackSpeed(String deviceIdentification, String channelIdentification, Double speed) {
        if (speed == null) {
            throw BizException.wrap("回放倍速不能为空");
        }
        PlaybackRequestGuard.requireSupportedPlaybackSpeed(speed);
        int wireSpeed = speed.intValue();
        if (Double.compare(speed, (double) wireSpeed) != 0) {
            throw BizException.wrap("JT1078 回放倍速必须是可精确表达的整数，仅支持 1、2、4");
        }
        log.info("[JT1078] setPlaybackSpeed: simNumber={}, channelNo={}, speed={}",
                deviceIdentification, channelIdentification, speed);
        Integer channelNo = parseChannelNo(channelIdentification);
        // controlType=3 表示快进
        controlCommander.playbackControl(deviceIdentification, channelNo, 3, wireSpeed);
    }

    @Override
    public boolean supportsRealPlay() {
        return isStreamPathReady();
    }

    @Override
    public boolean supportsPlayback() {
        return isStreamPathReady();
    }

    @Override
    public void executePtzControl(PtzControlSaveVO saveVO) {
        String device = saveVO.getDeviceIdentification();
        String channel = saveVO.getChannelIdentification();
        PtzCommandEnum command = PtzCommandEnum.fromValue(saveVO.getCommand())
                .orElseThrow(() -> BizException.wrap("不支持的PTZ命令: " + saveVO.getCommand()));
        switch (command) {
            case DIRECTION -> ptzDirection(device, channel, saveVO.getDirection(), saveVO.getMoveSpeed());
            case STOP -> ptzStop(device, channel);
            // 变倍方向沿用国标那套编码：1=缩小、2=放大，0 视为停止（1078 没有变倍停止指令，按不动处理）
            case ZOOM -> {
                Integer zoomDirection = saveVO.getZoomDirection();
                if (zoomDirection == null || zoomDirection == 0) {
                    throw BizException.wrap("JT1078 变倍需要指定方向（1=缩小，2=放大）");
                }
                controlCommander.ptzZoom(device, parseChannelNo(channel), zoomDirection == 2);
            }
            // 调焦(0x9302)与光圈(0x9303)：方向沿用与变倍同一套编码，2=调远/调大，1=调近/调小
            case FOCUS -> controlCommander.ptzFocus(device, parseChannelNo(channel),
                    parseAdjustDirection(saveVO.getAdjustDirection(), "调焦"));
            case IRIS -> controlCommander.ptzIris(device, parseChannelNo(channel),
                    parseAdjustDirection(saveVO.getAdjustDirection(), "光圈"));
            // 辅助开关在 1078 里是两条独立指令：雨刷与红外补光，按开关编号区分
            case AUX_SWITCH -> auxiliarySwitch(device, channel, saveVO.getSwitchId(),
                    Boolean.TRUE.equals(saveVO.getSwitchOn()));
            // 1078 没有预置位、巡航、扫描这些概念，标准里压根没有对应指令。
            // 假装成功会让前端以为存下了预置位，下次调用又回不到那个位置。
            default -> throw BizException.wrap(
                    "JT1078 不支持该 PTZ 命令（标准只定义了旋转/调焦/光圈/雨刷/红外/变倍）: " + command.getDesc());
        }
    }

    @Override
    public void ptzDirection(String deviceIdentification, String channelIdentification,
                             String direction, Integer speed) {
        Integer channelNo = parseChannelNo(channelIdentification);
        controlCommander.ptzRotate(deviceIdentification, channelNo, toRotateDirection(direction), speed);
    }

    @Override
    public void ptzStop(String deviceIdentification, String channelIdentification) {
        controlCommander.ptzStop(deviceIdentification, parseChannelNo(channelIdentification));
    }

    @Override
    public void ptzZoom(String deviceIdentification, String channelIdentification,
                        String zoomType, Integer speed) {
        // 1078 的变倍指令只有「放大/缩小」，没有速度字段，speed 传了也无处可放，如实忽略
        boolean zoomIn = switch (zoomType == null ? "" : zoomType) {
            case "ZOOM_IN" -> true;
            case "ZOOM_OUT" -> false;
            default -> throw BizException.wrap("无效的变倍类型: " + zoomType);
        };
        controlCommander.ptzZoom(deviceIdentification, parseChannelNo(channelIdentification), zoomIn);
    }

    /**
     * 把平台的方向取值翻成 1078 的方向字节。
     *
     * <p>1078 只有四个正交方向。国标的斜向是把左右分量与上下分量分开编码的，这里编不出来——
     * 私自丢掉一个分量的话，用户按「左上」镜头只往左走，看着像设备不听话，所以直接拒绝。
     *
     * @param direction 平台方向取值
     * @return 1078 方向字节
     */
    private byte toRotateDirection(String direction) {
        PtzDirectionEnum parsed = PtzDirectionEnum.fromValue(direction)
                .orElseThrow(() -> BizException.wrap("无效的方向: " + direction));
        return switch (parsed) {
            case UP -> Jt1078PtzCommands.ROTATE_UP;
            case DOWN -> Jt1078PtzCommands.ROTATE_DOWN;
            case LEFT -> Jt1078PtzCommands.ROTATE_LEFT;
            case RIGHT -> Jt1078PtzCommands.ROTATE_RIGHT;
            case STOP -> Jt1078PtzCommands.ROTATE_STOP;
            default -> throw BizException.wrap(
                    "JT1078 云台只支持上下左右四个方向，不支持斜向: " + parsed.getDesc());
        };
    }

    /**
     * 解析调焦 / 光圈的方向。
     *
     * <p>与变倍同一套编码：2 表示调远（光圈调大），1 表示调近（光圈调小）。
     * 不给方向就没法编码，默认成任意一边都是在替用户猜，直接拒绝。
     *
     * @param adjustDirection 方向取值
     * @param what            用于错误信息的操作名
     * @return true 表示调远 / 调大
     */
    private boolean parseAdjustDirection(Integer adjustDirection, String what) {
        if (adjustDirection == null || (adjustDirection != 1 && adjustDirection != 2)) {
            throw BizException.wrap("JT1078 " + what + "需要指定方向（1=调近或调小，2=调远或调大）");
        }
        return adjustDirection == 2;
    }

    /**
     * 辅助开关：1078 把它拆成雨刷与红外补光两条独立指令。
     *
     * @param switchId 开关编号，1=雨刷、2=红外补光
     */
    private void auxiliarySwitch(String deviceIdentification, String channelIdentification,
                                 Integer switchId, boolean on) {
        Integer channelNo = parseChannelNo(channelIdentification);
        if (switchId == null) {
            throw BizException.wrap("JT1078 辅助开关需要指定编号（1=雨刷，2=红外补光）");
        }
        switch (switchId) {
            case AUX_SWITCH_WIPER -> controlCommander.ptzWiper(deviceIdentification, channelNo, on);
            case AUX_SWITCH_INFRARED -> controlCommander.ptzInfrared(deviceIdentification, channelNo, on);
            default -> throw BizException.wrap(
                    "JT1078 只有雨刷(1)与红外补光(2)两个辅助开关，收到编号: " + switchId);
        }
    }

    @Override
    public boolean supportsPtz() {
        // 云台是纯信令指令，不经过媒体链路——信令端口起来了、终端能连上就能下发，
        // 不必等 media-ip 配好。用取流那套判据会让「只想转个镜头」的场景被无谓地挡住。
        return jt808SignalServer.isRunning();
    }

    @Override
    public List<DeviceRecordResultVO> listDeviceRecords(String deviceIdentification,
                                                        String channelIdentification,
                                                        LocalDateTime startTime,
                                                        LocalDateTime endTime) {
        return recordSearchService.listRecords(deviceIdentification, channelIdentification,
                parseChannelNo(channelIdentification), startTime, endTime);
    }

    @Override
    public boolean supportsDeviceRecordSearch(String deviceIdentification) {
        // 检索是纯信令来回（0x9205 → 0x1205），与媒体链路无关；
        // 信令端口起来了就报支持，终端到底有没有录像由应答说了算。
        return jt808SignalServer.isRunning();
    }

    @Override
    public boolean supportsPresetQuery() {
        // 1078 标准里没有预置位指令，查询自然也无从谈起
        return false;
    }

    @Override
    public boolean supportsBroadcast() {
        // 这个标志喂给 /videoDevice/capability，决定前端给不给对讲入口。对讲两个方向都压在
        // 媒体链路上：终端按 0x9101 数据类型=2 把麦克风音频推到平台的媒体端口，坐席的声音
        // 由平台在同一条连接上按 1078 音频帧写回去。判据因此与点播一致——媒体端口没绑上、
        // 或者没有终端可达的地址，说支持只会让用户点一个必然超时的按钮。
        return isStreamPathReady();
    }

    /**
     * 解析下发给终端的媒体入流地址。
     *
     * @return 媒体入流地址
     */
    /**
     * 校验取流链路已具备，未具备时给出可执行的处置说明。
     */
    private void requireStreamPathReady() {
        if (!jt1078MediaServer.isRunning()) {
            throw BizException.wrap("JT1078 媒体接入端口未启动，本实例无法接收终端码流；"
                    + "常见原因是端口被占用，详见启动日志中的 [JT1078] 错误");
        }
    }

    /**
     * 解析下发给终端的媒体入流地址。
     *
     * @return 媒体入流地址
     */
    private MediaEndpoint requireMediaEndpoint() {
        String ip = jt1078Config.resolveMediaIp(sipConfig.getPublicHost());
        Integer port = jt1078Config.getMediaPort();
        if (!StringUtils.hasText(ip) || port == null || port <= 0) {
            throw BizException.wrap("JT1078 媒体入流地址未配置，终端无处推流；"
                    + "请配置 sip.public-host（本实例对外可达地址，JT1078 与国标共用），"
                    + "或用 thinglinks.video.jt1078.media-ip 单独覆盖");
        }
        return new MediaEndpoint(ip, port);
    }

    /**
     * 解析等待取流地址的超时时间。
     *
     * @return 超时毫秒数
     */
    private long resolveStreamReadyTimeout() {
        Long timeout = jt1078Config.getStreamReadyTimeoutMillis();
        return (timeout == null || timeout <= 0) ? DEFAULT_STREAM_READY_TIMEOUT_MILLIS : timeout;
    }

    /**
     * 解析逻辑通道号。
     *
     * @param channelIdentification 通道标识
     * @return 逻辑通道号
     */
    /**
     * 清掉缓存的取流地址。
     *
     * <p>取流地址在流就绪时写进缓存，停止时必须一并清掉：不清的话，下一次点播会命中这条旧记录
     * 直接返回，而那路流早已在节点上销毁——调用方拿到地址去拉，得到的是 401（播放鉴权按 SSRC 判，
     * 旧 SSRC 早就还回池子了）。国标与 RTSP 的停止路径都做了这件事，1078 这条一直漏着。
     *
     * @param deviceIdentification 终端手机号
     * @param channelNo            逻辑通道号
     * @param sessionType          会话类型
     */
    private void evictStreamInfo(String deviceIdentification, Integer channelNo, String sessionType) {
        try {
            streamInfoManager.remove(deviceIdentification, String.valueOf(channelNo), sessionType);
        } catch (RuntimeException e) {
            // 清缓存失败不能让停止流程失败：节点侧资源已经释放，缓存最坏是等它自己过期。
            log.warn("[JT1078] 取流地址缓存清理失败: sim={}, ch={}, sessionType={}, 原因={}",
                    deviceIdentification, channelNo, sessionType, e.getMessage());
        }
    }

    private Integer parseChannelNo(String channelIdentification) {
        // 平台生成的通道标识是「手机号_通道号」（通道标识要租户内全局唯一，两台车都用「1」会互相顶掉），
        // 而报文里能带的只有那个通道号。直接整串去 parse 会得到 null，报成「无效的通道号」，
        // 用户从前端选了通道却被告知通道号非法。裸数字也继续放行，方便直接调接口。
        String raw = channelIdentification == null ? null
                : channelIdentification.substring(channelIdentification.lastIndexOf('_') + 1);
        Integer channelNo = NumberUtil.parseInt(raw, null);
        if (channelNo == null) {
            throw BizException.wrap("JT1078 无效的通道号: {}", channelIdentification);
        }
        // 1078 报文里的逻辑通道号只占一个字节。超范围的值不会报错，而是被下发指令截成低 8 位，
        // 平台这边却拿完整值登记转推会话——终端照着截断后的通道号推流，两边的键从此对不上，
        // 媒体包被静默丢弃，最后超时报「设备未推流」。宁可在入口就拒绝。
        if (channelNo < MIN_CHANNEL_NO || channelNo > MAX_CHANNEL_NO) {
            throw BizException.wrap("JT1078 通道号超出范围（应为 {}-{}）: {}",
                    MIN_CHANNEL_NO, MAX_CHANNEL_NO, channelIdentification);
        }
        return channelNo;
    }

    /**
     * 媒体入流地址。
     *
     * @param ip   入流IP
     * @param port 入流端口
     */
    private record MediaEndpoint(String ip, Integer port) {
    }

    /**
     * 取流链路是否具备：接入的是真实网关，且媒体入流地址已配置。
     * Mock 网关只记日志、不会转推码流，此时如实返回 false，避免上层以为点了就能播。
     *
     * @return 取流链路是否可用
     */
    private boolean isStreamPathReady() {
        // 媒体端口没绑上就等于终端无处可推，此时说支持只会让调用方等一个不会到来的流
        if (!jt1078MediaServer.isRunning()) {
            return false;
        }
        Integer port = jt1078Config.getMediaPort();
        return StringUtils.hasText(jt1078Config.resolveMediaIp(sipConfig.getPublicHost()))
                && port != null && port > 0;
    }

    @Override
    public ProtocolAccessResultVO accessInfo() {
        boolean signalUp = jt808SignalServer.isRunning();
        boolean mediaUp = jt1078MediaServer.isRunning();
        String host = jt1078Config.resolveMediaIp(sipConfig.getPublicHost());
        // 端口起来了不等于能用：还要有一个终端可达的媒体地址，
        // 否则下发 0x9101 时不知道该告诉终端往哪推。
        // 这一条与 supportsRealPlay 用的是同一个判据——两处标准不一致的话，
        // 页面会显示「可用」却所有能力都是关的，而且不给任何原因。
        boolean hostReady = StringUtils.hasText(host);
        String reason = null;
        if (!signalUp && !mediaUp) {
            reason = "信令与媒体端口均未启动，常见原因是端口被占用，详见启动日志中的 [JT808] [JT1078] 错误";
        } else if (!signalUp) {
            reason = "信令端口未启动，终端无法注册，详见启动日志中的 [JT808] 错误";
        } else if (!mediaUp) {
            reason = "媒体端口未启动，终端无处推流，详见启动日志中的 [JT1078] 错误";
        } else if (!hostReady) {
            reason = "端口已监听，但未配置终端可达的媒体地址，下发指令时无法告诉终端往哪推流。"
                    + "配置 thinglinks.video.jt1078.media-ip，或复用 sip.public-host";
        }
        return ProtocolAccessResultVO.builder()
                .protocol(getProtocolType().getValue())
                .protocolName(getProtocolType().getDesc())
                .accessMode("LISTEN")
                .available(signalUp && mediaUp && hostReady)
                .unavailableReason(reason)
                .adapter(gatewayAdapterName())
                .endpoints(List.of(
                        new ProtocolAccessResultVO.Endpoint("808 信令", host,
                                jt1078Config.getSignalPort(), "终端注册、鉴权、心跳与指令下发"),
                        new ProtocolAccessResultVO.Endpoint("1078 媒体", host,
                                jt1078Config.getMediaPort(), "终端音视频推流，平台转封装后推给流媒体")))
                .capabilities(new ProtocolAccessResultVO.Capabilities(
                        supportsRealPlay(), supportsPlayback(), supportsPtz(), supportsBroadcast()))
                .guidance("把终端的平台地址指向上面的信令端口；媒体地址由平台在下发指令时自动带上，"
                        + "取值为 sip.public-host，无需在终端上单独配置。")
                .mediaPath("终端推给本服务的媒体端口，由本服务转封装成 PS 再推给流媒体节点")
                .steps(List.of(
                        "先在设备列表按终端手机号建档，未建档的终端注册会被拒绝",
                        "把终端的平台地址与端口指向上面的信令端口",
                        "终端注册并鉴权，通过后才登记为在线",
                        "点播时平台下发 0x9101，其中的媒体地址是本服务自己的媒体端口，终端推流到这里",
                        "本服务重组帧、封装成 PS、打成 RTP，再转推给流媒体节点"))
                .build();
    }

    /**
     * 实际生效的网关适配器名称。
     *
     * @return 适配器简名
     */
    private String gatewayAdapterName() {
        return playCommander.adapterName();
    }
}
