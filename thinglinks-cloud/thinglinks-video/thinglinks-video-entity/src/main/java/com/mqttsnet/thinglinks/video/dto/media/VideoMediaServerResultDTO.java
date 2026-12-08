package com.mqttsnet.thinglinks.video.dto.media;

import cn.hutool.core.map.MapUtil;
import com.mqttsnet.basic.base.entity.Entity;
import com.mqttsnet.basic.interfaces.echo.EchoVO;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * <p>
 * 表单查询方法返回值VO
 * 流媒体服务器信息表
 * </p>
 *
 * @author mqttsnet
 * @date 2024-07-03 17:56:38
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString(callSuper = true)
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = true)
@Builder
@Schema(description = "流媒体服务器信息表")
public class VideoMediaServerResultDTO extends Entity<Long> implements Serializable, EchoVO {

    @Serial
    private static final long serialVersionUID = 1L;

    private Map<String, Object> echoMap = MapUtil.newHashMap();

    @Schema(description = "唯一标识符")
    private Long id;

    /**
     * 应用ID
     */
    @Schema(description = "应用ID")
    private String appId;

    /**
     * 媒体唯一标识
     */
    @Schema(description = "媒体唯一标识")
    private String mediaIdentification;

    /**
     * 服务器地址(IP/域名)
     */
    @Schema(description = "服务器地址(IP/域名)")
    private String host;
    /**
     * Hook回调地址(IP/域名)
     */
    @Schema(description = "Hook回调地址(IP/域名)")
    private String hookHost;
    /**
     * SDP地址(IP/域名)
     */
    @Schema(description = "SDP地址(IP/域名)")
    private String sdpHost;
    /**
     * 流播放地址(IP/域名)
     */
    @Schema(description = "流播放地址(IP/域名)")
    private String streamHost;
    /**
     * HTTP端口
     */
    @Schema(description = "HTTP端口")
    private Integer httpPort;
    /**
     * HTTPS端口
     */
    @Schema(description = "HTTPS端口")
    private Integer httpSslPort;
    /**
     * RTMP端口
     */
    @Schema(description = "RTMP端口")
    private Integer rtmpPort;
    /**
     * RTMP SSL端口
     */
    @Schema(description = "RTMP SSL端口")
    private Integer rtmpSslPort;
    /**
     * RTP代理端口（单端口模式）
     */
    @Schema(description = "RTP代理端口（单端口模式）")
    private Integer rtpProxyPort;
    /**
     * RTSP端口
     */
    @Schema(description = "RTSP端口")
    private Integer rtspPort;
    /**
     * RTSP SSL端口
     */
    @Schema(description = "RTSP SSL端口")
    private Integer rtspSslPort;
    /**
     * FLV端口
     */
    @Schema(description = "FLV端口")
    private Integer flvPort;
    /**
     * FLV SSL端口
     */
    @Schema(description = "FLV SSL端口")
    private Integer flvSslPort;
    /**
     * WebSocket FLV端口
     */
    @Schema(description = "WebSocket FLV端口")
    private Integer wsFlvPort;
    /**
     * WebSocket FLV SSL端口
     */
    @Schema(description = "WebSocket FLV SSL端口")
    private Integer wsFlvSslPort;
    /**
     * 是否开启自动配置ZLM
     */
    @Schema(description = "是否开启自动配置ZLM")
    private Boolean autoConfig;
    /**
     * ZLM鉴权参数
     */
    @Schema(description = "ZLM鉴权参数")
    private String secret;
    /**
     * 类型（zlm/abl）
     */
    @Schema(description = "类型（zlm/abl）")
    private String type;
    /**
     * 是否启用多端口模式
     */
    @Schema(description = "是否启用多端口模式")
    private Boolean rtpEnable;
    /**
     * 多端口RTP收流端口范围
     */
    @Schema(description = "多端口RTP收流端口范围")
    private String rtpPortRange;
    /**
     * RTP发流端口范围
     */
    @Schema(description = "RTP发流端口范围")
    private String sendRtpPortRange;
    /**
     * 录制辅助服务端口
     */
    @Schema(description = "录制辅助服务端口")
    private Integer recordAssistPort;
    /**
     * 是否是默认ZLM服务器
     */
    @Schema(description = "是否是默认ZLM服务器")
    private Boolean defaultServer;

    /**
     * 上次心跳时间
     */
    @Schema(description = "上次心跳时间")
    private LocalDateTime lastAliveTime;
    /**
     * keepalive hook触发间隔，单位秒
     */
    @Schema(description = "keepalive hook触发间隔，单位秒")
    private Integer hookAliveInterval;
    /**
     * 录像存储路径
     */
    @Schema(description = "录像存储路径")
    private String recordPath;
    /**
     * 录像存储时长（天）
     */
    @Schema(description = "录像存储时长（天）")
    private Integer recordDay;
    /**
     * 转码的前缀
     */
    @Schema(description = "转码的前缀")
    private String transcodeSuffix;
    /**
     * 备注
     */
    @Schema(description = "备注")
    private String remark;
    /**
     * 创建人组织
     */
    @Schema(description = "创建人组织")
    private Long createdOrgId;
    /**
     * 在线状态
     */
    @Schema(description = "在线状态")
    private Boolean onlineStatus;

    /**
     * 是否默认节点(1=是, 每租户仅一条)
     *
     * <p>设备注册时从默认节点里挑一台心跳最近的绑定，不再一律写占位值 auto。
     * 与 {@code video_sip_config.is_default} 同一套语义。
     */
    @Schema(description = "是否默认节点(1=是)")
    private Integer isDefault;
    /**
     * 扩展参数
     */
    @Schema(description = "扩展参数")
    private String extendParams;
    /**
     * 名称
     */
    @Schema(description = "多媒体名称")
    private String name;
    /**
     * 服务器版本号
     */
    @Schema(description = "服务器版本号")
    private String version;
    /**
     * 服务器能力集(JSON，标记支持哪些API)
     */
    @Schema(description = "服务器能力集(JSON，标记支持哪些API)")
    private String capabilities;
    /**
     * 最大承载流数量(用于负载均衡)
     */
    @Schema(description = "最大承载流数量(用于负载均衡)")
    private Integer maxStreams;
    /**
     * 当前流数量
     */
    @Schema(description = "当前流数量")
    private Integer currentStreams;
    /**
     * CPU使用率(心跳上报)
     */
    @Schema(description = "CPU使用率(心跳上报)")
    private BigDecimal cpuUsage;
    /**
     * 内存使用率(心跳上报)
     */
    @Schema(description = "内存使用率(心跳上报)")
    private BigDecimal memoryUsage;
    /**
     * 入网速率bytes/s(心跳上报)
     */
    @Schema(description = "入网速率bytes/s(心跳上报)")
    private Long networkInSpeed;
    /**
     * 出网速率bytes/s(心跳上报)
     */
    @Schema(description = "出网速率bytes/s(心跳上报)")
    private Long networkOutSpeed;

    /** {@code hookAliveInterval} 缺省值（秒），与 ZLM 默认下发的心跳间隔一致。 */
    private static final int DEFAULT_HOOK_ALIVE_INTERVAL_SECONDS = 10;
    private static final int MIN_ALIVE_GRACE_SECONDS = 30;
    private static final int MAX_ALIVE_GRACE_SECONDS = 120;

    /**
     * 认定节点真的没了之前，要等多久没有存活证据（秒）。
     *
     * <p>取 hook 间隔的 3 倍：掉一两个 hook 不能算节点死了。夹在 [30, 120] 之间，
     * 防止 {@code hookAliveInterval} 配得过小（窗口短到失去意义）或过大（节点死了还挂很久）。
     */
    public int aliveGraceSeconds() {
        int interval = (hookAliveInterval == null || hookAliveInterval <= 0)
                ? DEFAULT_HOOK_ALIVE_INTERVAL_SECONDS
                : hookAliveInterval;
        long grace = interval * 3L;
        return (int) Math.min(MAX_ALIVE_GRACE_SECONDS, Math.max(MIN_ALIVE_GRACE_SECONDS, grace));
    }

    /**
     * 节点是否真的不可用。
     *
     * <p>不要直接用 {@code onlineStatus} 判——它是异步刷新的快照，抖一下不代表节点没了：
     * 平台反向探测（平台 → ZLM）和 hook（ZLM → 平台）是两条独立链路，任何一条不通都会
     * 让状态短暂翻成离线，而节点其实好好的。多实例共用一张表时抖得更凶：谁网络不通谁就
     * 把别人正在用的节点写离线。
     *
     * <p>所以判据是「状态非在线，<b>且</b>宽限窗口内没有任何存活证据」。
     * {@code lastAliveTime} 由 hook 到达和探测成功共同刷新，两路都停了才算真离线。
     *
     * <p>这里用本地时钟比较，是给调用方做取舍用的近似判断；库里那条「不许写离线」的
     * 硬约束走的是数据库时钟，见 {@code VideoMediaServerServiceImpl#serverOffline}。
     */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isOffline() {
        if (Boolean.TRUE.equals(onlineStatus)) {
            return false;
        }
        return lastAliveTime == null
                || lastAliveTime.isBefore(LocalDateTime.now().minusSeconds(aliveGraceSeconds()));
    }

}
