package com.mqttsnet.thinglinks.video.controller.stream;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.protocol.DeviceAccessProtocol;
import com.mqttsnet.thinglinks.video.protocol.DeviceProtocolResolver;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.controller.device.VideoDeviceAccessGuard;
import com.mqttsnet.thinglinks.video.service.stream.PlaybackRequestGuard;
import com.mqttsnet.thinglinks.video.vo.result.stream.PlaybackResultVO;
import com.mqttsnet.thinglinks.video.vo.save.stream.PlaybackSaveVO;
import com.mqttsnet.thinglinks.video.vo.result.record.DeviceRecordResultVO;
import com.mqttsnet.thinglinks.video.vo.save.stream.RecordQuerySaveVO;

import java.util.List;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Description:
 * 录像回放控制器。
 * 提供录像回放发起、停止、暂停、恢复、倍速、拖拽及设备端录像查询等 REST API。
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
@RequestMapping("/playback")
@Tag(name = "录像回放")
public class PlaybackController {

    private final DeviceProtocolResolver deviceProtocolResolver;
    private final PlaybackRequestGuard playbackRequestGuard;

    private final VideoDeviceAccessGuard videoDeviceAccessGuard;

    /**
     * 发起录像回放
     *
     * @param saveVO 回放请求参数
     * @return 回放结果（多协议流地址）
     */
    @PostMapping("/start")
    @Operation(summary = "发起录像回放", description = "向指定设备通道发起录像回放，返回多协议流地址")
    @ApiResponse(responseCode = "200", description = "回放发起成功")
    public R<PlaybackResultVO> playback(@Valid @RequestBody PlaybackSaveVO saveVO) {
        PlaybackRequestGuard.requireTimeRange(
                saveVO.getDeviceIdentification(), saveVO.getChannelIdentification(),
                saveVO.getStartTime(), saveVO.getEndTime());
        playbackRequestGuard.requireOnlineOwnedChannel(
                saveVO.getDeviceIdentification(), saveVO.getChannelIdentification(), "回放");
        log.info("发起录像回放: deviceIdentification={}, channelIdentification={}, time={} ~ {}",
                saveVO.getDeviceIdentification(), saveVO.getChannelIdentification(), saveVO.getStartTime(), saveVO.getEndTime());
        DeviceAccessProtocol protocol = deviceProtocolResolver.resolve(requireAccessible(saveVO.getDeviceIdentification()));
        StreamInfo streamInfo = protocol.startPlayback(
                saveVO.getDeviceIdentification(), saveVO.getChannelIdentification(),
                saveVO.getStartTime(), saveVO.getEndTime());
        return R.success(convertToResultVO(streamInfo));
    }

    /**
     * 停止回放
     *
     * @param deviceIdentification  设备国标编号
     * @param channelIdentification 通道国标编号
     * @return 操作结果
     */
    @DeleteMapping("/stop")
    @Operation(summary = "停止回放", description = "停止指定设备通道的录像回放")
    @ApiResponse(responseCode = "200", description = "停止成功")
    public R<Boolean> stop(
            @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
            @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification) {
        log.info("停止回放: deviceIdentification={}, channelIdentification={}", deviceIdentification, channelIdentification);
        deviceProtocolResolver.resolve(requireAccessible(deviceIdentification))
                .stopPlayback(deviceIdentification, channelIdentification);
        return R.success(true);
    }

    /**
     * 回放暂停
     *
     * @param deviceIdentification  设备国标编号
     * @param channelIdentification 通道国标编号
     * @return 操作结果
     */
    @PostMapping("/pause")
    @Operation(summary = "回放暂停", description = "暂停指定设备通道的录像回放")
    @ApiResponse(responseCode = "200", description = "暂停成功")
    public R<Boolean> pause(
            @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
            @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification) {
        log.info("回放暂停: deviceIdentification={}, channelIdentification={}", deviceIdentification, channelIdentification);
        deviceProtocolResolver.resolve(requireAccessible(deviceIdentification))
                .pausePlayback(deviceIdentification, channelIdentification);
        return R.success(true);
    }

    /**
     * 回放恢复
     *
     * @param deviceIdentification  设备国标编号
     * @param channelIdentification 通道国标编号
     * @return 操作结果
     */
    @PostMapping("/resume")
    @Operation(summary = "回放恢复", description = "恢复指定设备通道的录像回放")
    @ApiResponse(responseCode = "200", description = "恢复成功")
    public R<Boolean> resume(
            @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
            @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification) {
        log.info("回放恢复: deviceIdentification={}, channelIdentification={}", deviceIdentification, channelIdentification);
        deviceProtocolResolver.resolve(requireAccessible(deviceIdentification))
                .resumePlayback(deviceIdentification, channelIdentification);
        return R.success(true);
    }

    /**
     * 回放倍速控制
     *
     * @param deviceIdentification  设备国标编号
     * @param channelIdentification 通道国标编号
     * @param speed     公共倍速（0.25/0.5/1/2/4），JT1078 只支持可精确表达的 1/2/4
     * @return 操作结果
     */
    @PostMapping("/speed")
    @Operation(summary = "回放倍速", description = "公共允许值为 0.25/0.5/1/2/4；"
            + "GB28181 支持全部五档，JT1078 仅支持可精确表达的 1/2/4")
    @ApiResponse(responseCode = "200", description = "倍速设置成功")
    public R<Boolean> speed(
            @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
            @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification,
            @Parameter(description = "公共倍速(0.25/0.5/1/2/4)；JT1078 仅支持 1/2/4", required = true,
                    schema = @Schema(type = "number", format = "double",
                            allowableValues = {"0.25", "0.5", "1", "2", "4"}))
            @RequestParam double speed) {
        PlaybackRequestGuard.requireSupportedPlaybackSpeed(speed);
        log.info("回放倍速: deviceIdentification={}, channelIdentification={}, speed={}x", deviceIdentification, channelIdentification, speed);
        deviceProtocolResolver.resolve(requireAccessible(deviceIdentification))
                .setPlaybackSpeed(deviceIdentification, channelIdentification, speed);
        return R.success(true);
    }

    /**
     * 回放拖拽（按相对偏移跳转）
     *
     * @param deviceIdentification  设备国标编号
     * @param channelIdentification 通道国标编号
     * @param seekTime  相对回放开始时间的偏移秒数（非负）
     * @return 操作结果
     */
    @PostMapping("/seek")
    @Operation(summary = "回放拖拽", description = "按相对回放开始时间的秒数偏移跳转，偏移必须大于等于 0")
    @ApiResponse(responseCode = "200", description = "拖拽成功")
    public R<Boolean> seek(
            @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
            @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification,
            @Parameter(description = "相对回放开始时间的偏移秒数（非负）", required = true,
                    schema = @Schema(type = "integer", format = "int64", minimum = "0"))
            @PositiveOrZero(message = "回放偏移秒数不能小于 0") @RequestParam long seekTime) {
        PlaybackRequestGuard.requireSeekOffset(seekTime);
        log.info("回放拖拽: deviceIdentification={}, channelIdentification={}, seekTime={}", deviceIdentification, channelIdentification, seekTime);
        deviceProtocolResolver.resolve(requireAccessible(deviceIdentification))
                .seekPlayback(deviceIdentification, channelIdentification, seekTime);
        return R.success(true);
    }

    /**
     * 查询设备端录像
     *
     * @param saveVO 录像查询请求参数
     * @return 操作结果（录像信息通过设备异步回复返回）
     */
    @PostMapping("/recordQuery")
    @Operation(summary = "查询设备端录像", description = "向设备发起录像查询，结果通过设备异步回复")
    @ApiResponse(responseCode = "200", description = "查询请求发送成功")
    public R<Boolean> queryRecordInfo(@Valid @RequestBody RecordQuerySaveVO saveVO) {
        PlaybackRequestGuard.requireTimeRange(
                saveVO.getDeviceIdentification(), saveVO.getChannelIdentification(),
                saveVO.getStartTime(), saveVO.getEndTime());
        playbackRequestGuard.requireOnlineOwnedChannel(
                saveVO.getDeviceIdentification(), saveVO.getChannelIdentification(), "查询录像");
        log.info("查询设备端录像: deviceIdentification={}, channelIdentification={}, time={} ~ {}",
                saveVO.getDeviceIdentification(), saveVO.getChannelIdentification(), saveVO.getStartTime(), saveVO.getEndTime());
        DeviceAccessProtocol protocol = deviceProtocolResolver.resolve(requireAccessible(saveVO.getDeviceIdentification()));
        protocol.queryRecordInfo(
                saveVO.getDeviceIdentification(), saveVO.getChannelIdentification(),
                saveVO.getStartTime(), saveVO.getEndTime(), saveVO.getType());
        return R.success(true);
    }

    /**
     * 列出设备端录像时段
     *
     * @param saveVO 录像查询请求参数
     * @return 设备上的录像时段
     */
    @PostMapping("/deviceRecordList")
    @Operation(summary = "列出设备端录像时段", description = "同步返回设备上的录像时段，支持请求-响应协议以及已完成本地分包聚合的 GB28181")
    @ApiResponse(responseCode = "200", description = "查询成功")
    public R<List<DeviceRecordResultVO>> listDeviceRecords(@Valid @RequestBody RecordQuerySaveVO saveVO) {
        PlaybackRequestGuard.requireTimeRange(
                saveVO.getDeviceIdentification(), saveVO.getChannelIdentification(),
                saveVO.getStartTime(), saveVO.getEndTime());
        playbackRequestGuard.requireOnlineOwnedChannel(
                saveVO.getDeviceIdentification(), saveVO.getChannelIdentification(), "查询录像");
        log.info("列出设备端录像: deviceIdentification={}, channelIdentification={}, time={} ~ {}",
                saveVO.getDeviceIdentification(), saveVO.getChannelIdentification(),
                saveVO.getStartTime(), saveVO.getEndTime());
        DeviceAccessProtocol protocol = deviceProtocolResolver.resolve(requireAccessible(saveVO.getDeviceIdentification()));
        return R.success(protocol.listDeviceRecords(
                saveVO.getDeviceIdentification(), saveVO.getChannelIdentification(),
                saveVO.getStartTime(), saveVO.getEndTime()));
    }

    /**
     * StreamInfo → PlaybackResultVO 转换
     */
    private PlaybackResultVO convertToResultVO(StreamInfo streamInfo) {
        return PlaybackResultVO.builder()
                .deviceIdentification(streamInfo.getDeviceIdentification())
                .channelIdentification(streamInfo.getChannelIdentification())
                .app(streamInfo.getApp())
                .stream(streamInfo.getStream())
                .mediaServerIp(streamInfo.getHost())
                .startTime(streamInfo.getStartTime())
                .endTime(streamInfo.getEndTime())
                .flv(streamInfo.getFlv())
                .httpsFlv(streamInfo.getHttps_flv())
                .wsFlv(streamInfo.getWs_flv())
                .wssFlv(streamInfo.getWss_flv())
                .hls(streamInfo.getHls())
                .httpsHls(streamInfo.getHttps_hls())
                .rtmp(streamInfo.getRtmp())
                .rtsp(streamInfo.getRtsp())
                .fmp4(streamInfo.getFmp4())
                .ts(streamInfo.getTs())
                .rtc(streamInfo.getRtc())
                .rtcs(streamInfo.getRtcs())
                .callId(streamInfo.getCallId())
                .build();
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
}
