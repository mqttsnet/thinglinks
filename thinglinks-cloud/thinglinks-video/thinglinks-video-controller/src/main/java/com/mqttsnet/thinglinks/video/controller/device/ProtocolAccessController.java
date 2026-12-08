package com.mqttsnet.thinglinks.video.controller.device;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.protocol.DeviceAccessProtocol;
import com.mqttsnet.thinglinks.video.vo.result.device.ProtocolAccessResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.List;

/**
 * Description:
 * 接入协议状态。
 * <p>让用户能看到平台监听在哪些端口、协议起没起来、设备该怎么接，而不必翻日志或问开发。
 * 这个接口把这些摊开，供「服务配置 → 接入协议」页面只读展示。
 * <p>端口不做成页面可改：改端口要重启进程才生效，页面能改却不立即生效比只读更让人困惑。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@RequiredArgsConstructor
@RestController
@RequestMapping("/protocolAccess")
@Tag(name = "接入协议状态")
public class ProtocolAccessController {

    private final List<DeviceAccessProtocol> protocols;

    /**
     * 列出全部接入协议在本实例上的状态与接入方式。
     *
     * @return 协议状态列表，可用的排在前面
     */
    @GetMapping("/list")
    @Operation(summary = "接入协议状态", description = "本实例支持的协议、监听端口、生效的适配器、能力位与接入指引")
    @ApiResponse(responseCode = "200", description = "查询成功")
    public R<List<ProtocolAccessResultVO>> list() {
        List<ProtocolAccessResultVO> result = protocols.stream()
                .map(DeviceAccessProtocol::accessInfo)
                // 可用的排前面，其次按协议名，避免每次刷新顺序都不一样
                .sorted(Comparator
                        .comparing((ProtocolAccessResultVO vo) -> !Boolean.TRUE.equals(vo.getAvailable()))
                        .thenComparing(ProtocolAccessResultVO::getProtocol))
                .toList();
        return R.success(result);
    }
}
