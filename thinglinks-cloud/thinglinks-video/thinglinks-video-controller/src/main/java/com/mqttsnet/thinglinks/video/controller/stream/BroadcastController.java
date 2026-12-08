package com.mqttsnet.thinglinks.video.controller.stream;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.service.stream.BroadcastService;
import com.mqttsnet.thinglinks.video.vo.save.stream.BroadcastSaveVO;
import com.mqttsnet.thinglinks.video.vo.result.stream.BroadcastStartResultVO;
import com.mqttsnet.thinglinks.video.vo.result.stream.BroadcastStatusResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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

/**
 * Description:
 * 语音广播控制器。
 * 提供语音广播/对讲的发起和停止 REST API。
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
@RequestMapping("/broadcast")
@Tag(name = "语音广播")
public class BroadcastController {

    private final BroadcastService broadcastService;

    /**
     * 发起语音广播
     */
    @PostMapping("/start")
    @Operation(summary = "发起广播", description = "向指定设备通道发起语音广播")
    @ApiResponse(responseCode = "200", description = "广播发起成功")
    public R<BroadcastStartResultVO> start(@Valid @RequestBody BroadcastSaveVO saveVO) {
        log.info("发起语音广播: deviceIdentification={}, channelIdentification={}",
                SensitiveLogSanitizer.sanitize(saveVO.getDeviceIdentification()),
                SensitiveLogSanitizer.sanitize(saveVO.getChannelIdentification()));
        return R.success(broadcastService.startBroadcast(
                saveVO.getDeviceIdentification(), saveVO.getChannelIdentification()));
    }

    /**
     * 停止语音广播
     */
    @DeleteMapping("/stop")
    @Operation(summary = "停止广播", description = "停止指定设备通道的语音广播")
    @ApiResponse(responseCode = "200", description = "停止成功")
    public R<Boolean> stop(
            @Parameter(description = "会话标识", required = true)
            @RequestParam @NotBlank(message = "会话标识不能为空") String sessionId,
            @Parameter(description = "设备国标编号", required = true)
            @RequestParam @NotBlank(message = "设备国标编号不能为空") String deviceIdentification,
            @Parameter(description = "通道国标编号", required = true)
            @RequestParam @NotBlank(message = "通道国标编号不能为空") String channelIdentification) {
        log.info("停止语音广播: sessionId={}, deviceIdentification={}, channelIdentification={}",
                SensitiveLogSanitizer.sanitize(sessionId),
                SensitiveLogSanitizer.sanitize(deviceIdentification),
                SensitiveLogSanitizer.sanitize(channelIdentification));
        return R.success(broadcastService.stopBroadcast(
                sessionId, deviceIdentification, channelIdentification));
    }

    /**
     * 查询语音广播会话状态。
     */
    @GetMapping("/status")
    @Operation(summary = "查询广播状态", description = "按精确会话标识查询语音广播状态")
    @ApiResponse(responseCode = "200", description = "查询成功")
    public R<BroadcastStatusResultVO> status(
            @Parameter(description = "会话标识", required = true)
            @RequestParam @NotBlank(message = "会话标识不能为空") String sessionId) {
        return R.success(broadcastService.getBroadcastStatus(sessionId));
    }
}
