package com.mqttsnet.thinglinks.system.vo.result.system;

import com.mqttsnet.basic.annotation.echo.Echo;
import com.mqttsnet.thinglinks.model.constant.EchoApi;
import com.mqttsnet.thinglinks.model.constant.EchoDictType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * <p>
 * 单条登录记录，供当前用户自查
 * </p>
 * 白名单式裁剪：不含原始 {@code ua}（浏览器与操作系统已单独成列），
 * 也不含 {@code nickName} / {@code username}（查的就是本人）。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DefLoginLogMcpResultVO", description = "登录记录")
public class DefLoginLogMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "登录日期，格式 yyyy-MM-dd")
    private String loginDate;

    /**
     * 时间窗过滤与倒序排序都用它，{@code login_date} 只到天排不出先后
     */
    @Schema(description = "记录创建时间")
    private LocalDateTime createdTime;

    @Schema(description = "登录来源IP")
    private String requestIp;

    @Schema(description = "归属地")
    private String location;

    @Schema(description = "浏览器")
    private String browser;

    @Schema(description = "浏览器版本")
    private String browserVersion;

    @Schema(description = "操作系统")
    private String operatingSystem;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Base.LoginStatusEnum)
    @Schema(description = "登录状态，已回显为中文名称")
    private String status;

    @Schema(description = "描述，登录失败时通常是失败原因")
    private String description;

    /**
     * 刻意不实现 {@code EchoVO}：{@code EchoServiceImpl} 对实现了该接口的对象会把回显结果
     * 写进 echoMap 而保留原字段值，不实现才做就地替换。本 VO 供 MCP 工具直读字段，
     * 与 {@code DefTenantMcpResultVO} 等同批 VO 保持一致。
     */
    @Schema(description = "回显结果集合(字典 / 用户 / 组织等翻译值)")
    private Map<String, Object> echoMap;
}
