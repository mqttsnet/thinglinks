package com.mqttsnet.thinglinks.video.controller.stream;

import com.mqttsnet.basic.annotation.log.WebLog;
import com.mqttsnet.thinglinks.video.service.stream.SnapshotService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.protocol.DeviceAccessProtocol;
import com.mqttsnet.thinglinks.video.protocol.DeviceProtocolResolver;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.controller.device.VideoDeviceAccessGuard;
import com.mqttsnet.thinglinks.video.vo.result.stream.PlayResultVO;
import com.mqttsnet.thinglinks.video.vo.save.stream.PlaySaveVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

/**
 * Description:
 * 实时视频播放控制器。
 * 提供实时点播发起、停止、流信息查询等 REST API。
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
@RequestMapping("/play")
@Tag(name = "实时视频播放")
public class PlayController {

    private final DeviceProtocolResolver deviceProtocolResolver;

    private final VideoDeviceAccessGuard videoDeviceAccessGuard;
    private final SnapshotService snapshotService;

    /**
     * 发起实时点播
     *
     * @param saveVO 播放请求参数
     * @return 播放结果（多协议流地址）
     */
    @PostMapping("/start")
    @Operation(summary = "发起实时点播", description = "向指定设备通道发起实时视频点播，按设备接入协议路由，返回多协议流地址")
    @ApiResponse(responseCode = "200", description = "点播发起成功")
    public R<PlayResultVO> play(@Valid @RequestBody PlaySaveVO saveVO) {
        log.info("发起实时点播: deviceIdentification={}, channelIdentification={}",
                saveVO.getDeviceIdentification(), saveVO.getChannelIdentification());
        DeviceAccessProtocol protocol = deviceProtocolResolver.resolve(requireAccessible(saveVO.getDeviceIdentification()));
        StreamInfo streamInfo = protocol.startRealPlay(saveVO.getDeviceIdentification(), saveVO.getChannelIdentification());
        return R.success(convertToResultVO(streamInfo));
    }

    /**
     * 停止播放
     *
     * @param deviceIdentification  设备编号
     * @param channelIdentification 通道编号
     * @return 操作结果
     */
    @DeleteMapping("/stop")
    @Operation(summary = "停止播放", description = "停止指定设备通道的实时视频播放")
    @ApiResponse(responseCode = "200", description = "停止成功")
    public R<Boolean> stop(
            @Parameter(description = "设备编号", required = true) @RequestParam String deviceIdentification,
            @Parameter(description = "通道编号", required = true) @RequestParam String channelIdentification) {
        log.info("停止播放: deviceIdentification={}, channelIdentification={}", deviceIdentification, channelIdentification);
        DeviceAccessProtocol protocol = deviceProtocolResolver.resolve(requireAccessible(deviceIdentification));
        protocol.stopRealPlay(deviceIdentification, channelIdentification);
        return R.success(true);
    }

    /**
     * 查询流信息
     *
     * @param deviceIdentification  设备编号
     * @param channelIdentification 通道编号
     * @return 流信息
     */
    @GetMapping("/streamInfo")
    @Operation(summary = "查询流信息", description = "查询指定设备通道的当前播放流信息（多协议地址）")
    @ApiResponse(responseCode = "200", description = "查询成功")
    public R<PlayResultVO> getStreamInfo(
            @Parameter(description = "设备编号", required = true) @RequestParam String deviceIdentification,
            @Parameter(description = "通道编号", required = true) @RequestParam String channelIdentification) {
        DeviceAccessProtocol protocol = deviceProtocolResolver.resolve(requireAccessible(deviceIdentification));
        Optional<StreamInfo> streamInfo = protocol.getStreamInfo(deviceIdentification, channelIdentification);
        return streamInfo.map(info -> R.success(convertToResultVO(info)))
                .orElse(R.success(null));
    }

    /**
     * StreamInfo → PlayResultVO 转换
     */
    private PlayResultVO convertToResultVO(StreamInfo streamInfo) {
        return PlayResultVO.builder()
                .deviceIdentification(streamInfo.getDeviceIdentification())
                .channelIdentification(streamInfo.getChannelIdentification())
                .app(streamInfo.getApp())
                .stream(streamInfo.getStream())
                .mediaServerIp(streamInfo.getHost())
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

    /**
     * 通道截图。
     *
     * <p>只对正在推的流截图，不做按需拉流：那会把一次截图变成一次完整点播，
     * 代价与副作用都不透明。流不在推时直接报错。</p>
     */
    @GetMapping(value = "/snapshot", produces = MediaType.IMAGE_JPEG_VALUE)
    @WebLog(value = "通道截图", response = false)
    @Operation(summary = "通道截图", description = "取该通道当前画面的截图，要求该通道正在推流")
    public ResponseEntity<byte[]> snapshot(
        @Parameter(description = "设备国标编号", required = true) @RequestParam String deviceIdentification,
        @Parameter(description = "通道国标编号", required = true) @RequestParam String channelIdentification) {
        // 走一遍准入闸门：不能因为「只是取张图」就绕开设备可达性与数据范围校验
        VideoDeviceResultVO device = requireAccessible(deviceIdentification);
        byte[] image = snapshotService.snapshot(
                device.getDeviceIdentification(), channelIdentification);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .body(image);
    }
}
