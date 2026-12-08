package com.mqttsnet.thinglinks.system.vo.result.application;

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

/**
 * <p>
 * 租户已开通的应用，供当前成员查看
 * </p>
 * 白名单式裁剪：{@code appKey} 与 {@code appSecret} 是应用凭据，不在其中。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DefApplicationMcpResultVO", description = "已开通的应用")
public class DefApplicationMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "应用ID")
    private Long id;

    @Schema(description = "应用名称")
    private String name;

    @Schema(description = "版本")
    private String version;

    @Schema(description = "类型")
    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.System.APPLICATION_TYPE)
    private String type;

    @Schema(description = "简介")
    private String introduce;

    @Schema(description = "备注")
    private String remark;

    @Schema(description = "是否内置通用应用")
    private Boolean isGeneral;

    /**
     * 应用级到期时间，比租户到期更细，可能先于租户失效
     */
    @Schema(description = "应用到期时间，为空表示不过期")
    private LocalDateTime expirationTime;

    @Schema(description = "状态")
    private String state;

    @Schema(description = "回显数据")
    private java.util.Map<String, Object> echoMap;
}
