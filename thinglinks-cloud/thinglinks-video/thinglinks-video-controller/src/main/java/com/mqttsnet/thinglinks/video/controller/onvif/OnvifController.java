package com.mqttsnet.thinglinks.video.controller.onvif;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.dto.onvif.OnvifDevice;
import com.mqttsnet.thinglinks.video.dto.onvif.OnvifProfile;
import com.mqttsnet.thinglinks.video.onvif.OnvifService;
import com.mqttsnet.thinglinks.video.vo.save.onvif.OnvifDiscoverSaveVO;
import com.mqttsnet.thinglinks.video.vo.save.onvif.OnvifImportSaveVO;
import com.mqttsnet.thinglinks.video.vo.save.onvif.OnvifProfileQuerySaveVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * ONVIF 设备发现与导入。
 * <p>三个端点都收请求体：ONVIF 账号密码放 query 会进访问日志。
 *
 * @author mqttsnet
 * @since 2026-04-25
 */
@Slf4j
@RequiredArgsConstructor
@Validated
@RestController
@RequestMapping("/onvif")
@Tag(name = "ONVIF 设备发现")
public class OnvifController {

    private final OnvifService onvifService;

    /**
     * 局域网扫描 ONVIF 设备。
     */
    @PostMapping("/discover")
    @Operation(summary = "扫描 ONVIF 设备", description = "通过 WS-Discovery 发现局域网内 ONVIF 摄像头")
    @ApiResponse(responseCode = "200", description = "扫描完成（即使没发现设备也返回空列表）")
    public R<List<OnvifDevice>> discover(@Valid @RequestBody OnvifDiscoverSaveVO saveVO) {
        return R.success(onvifService.discover(saveVO.getTimeoutSeconds()));
    }

    /**
     * 取指定设备的 Media Profile 列表（主码流 / 子码流等）。
     */
    @PostMapping("/profiles")
    @Operation(summary = "查询 ONVIF Profile", description = "调用 SOAP GetProfiles，列出设备所有码流")
    @ApiResponse(responseCode = "200", description = "查询成功")
    public R<List<OnvifProfile>> getProfiles(@Valid @RequestBody OnvifProfileQuerySaveVO saveVO) {
        return R.success(onvifService.getProfiles(
                saveVO.getXaddr(), saveVO.getUsername(), saveVO.getPassword()));
    }

    /**
     * 把发现到的 ONVIF 设备 + 选定 Profile 导入为平台 RTSP 设备。
     */
    @PostMapping("/import")
    @Operation(summary = "导入 ONVIF 设备", description = "拉取 RTSP URL，注册为平台设备，后续可走通用 /play/start 点播")
    @ApiResponse(responseCode = "200", description = "导入成功，返回新设备的 deviceIdentification")
    public R<String> importDevice(@Valid @RequestBody OnvifImportSaveVO saveVO) {
        String deviceIdentification = onvifService.importDevice(
                saveVO.getXaddr(), saveVO.getUsername(), saveVO.getPassword(),
                saveVO.getProfileToken(), saveVO.getMediaIdentification(), saveVO.getCustomName());
        return R.success(deviceIdentification);
    }
}
