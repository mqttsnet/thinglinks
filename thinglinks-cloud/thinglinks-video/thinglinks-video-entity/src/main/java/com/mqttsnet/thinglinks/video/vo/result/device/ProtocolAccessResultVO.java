package com.mqttsnet.thinglinks.video.vo.result.device;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * Description:
 * 接入协议的运行状态与接入方式。
 * <p>回答的是「本平台实例支持哪些协议、各自监听在哪、现在起没起来、设备该怎么接」。
 * 与 {@link DeviceCapabilityResultVO} 的区别：那个按设备回答，这个按平台实例回答。
 * <p>端口与地址在页面上只读展示——改端口要重启进程才生效，
 * 页面能改却不立即生效比只读更让人困惑。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "接入协议状态")
public class ProtocolAccessResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "协议标识")
    private String protocol;

    @Schema(description = "协议名称")
    private String protocolName;

    @Schema(description = "接入方式：LISTEN 平台监听设备来连，PULL 平台主动去拉")
    private String accessMode;

    @Schema(description = "本实例是否可用。监听型协议指端口是否绑上，拉流型协议恒为可用")
    private Boolean available;

    @Schema(description = "不可用的原因，可用时为空")
    private String unavailableReason;

    @Schema(description = "实际生效的适配器；接入需要外部实现的协议才有值")
    private String adapter;

    @Schema(description = "监听端点，按顺序展示")
    private List<Endpoint> endpoints;

    @Schema(description = "能力位")
    private Capabilities capabilities;

    @Schema(description = "设备接入指引")
    private String guidance;

    @Schema(description = "媒体面由谁承载。说明码流实际经过哪一段，" +
            "是判断部署拓扑与带宽落点的依据")
    private String mediaPath;

    @Schema(description = "核心接入步骤，按先后顺序")
    private List<String> steps;

    /**
     * 一个监听端点。
     *
     * @param name    端点名称
     * @param address 对外可达地址，未配置对外地址时为空
     * @param port    监听端口
     * @param purpose 这个端点收什么
     */
    @Schema(description = "监听端点")
    public record Endpoint(String name, String address, Integer port, String purpose) {
    }

    /**
     * 协议能力位。
     *
     * @param realPlay  实时预览
     * @param playback  设备侧回放
     * @param ptz       云台
     * @param broadcast 语音对讲
     */
    @Schema(description = "协议能力")
    public record Capabilities(Boolean realPlay, Boolean playback, Boolean ptz, Boolean broadcast) {
    }
}
