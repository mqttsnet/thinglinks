package com.mqttsnet.thinglinks.ai.vo.result;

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
 * 当前凭证绑定的企业信息
 * </p>
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "MyTenantResultVO", description = "当前企业信息")
public class MyTenantResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "租户ID")
    private Long tenantId;

    @Schema(description = "租户编码")
    private String code;

    @Schema(description = "企业名称")
    private String name;

    @Schema(description = "企业简称")
    private String abbreviation;

    @Schema(description = "联系人")
    private String contactPerson;

    @Schema(description = "联系电话(脱敏)")
    private String contactPhone;

    @Schema(description = "联系邮箱(脱敏)")
    private String contactEmail;

    @Schema(description = "所在地")
    private String location;

    @Schema(description = "详细地址")
    private String address;

    @Schema(description = "注册方式，已回显为中文名称")
    private String registerType;

    @Schema(description = "接入类型，已回显为中文名称")
    private String connectType;

    @Schema(description = "是否启用")
    private Boolean enabled;

    @Schema(description = "状态，已回显为中文名称")
    private String status;

    /**
     * 过期后全体成员登录被拒
     */
    @Schema(description = "到期时间，为空表示不过期")
    private LocalDateTime expirationTime;

    /**
     * 由服务端按到期时间算好，避免模型自行比较日期出错
     */
    @Schema(description = "是否已过期")
    private Boolean expired;

    @Schema(description = "距离到期天数，已过期为负数，不过期为 null")
    private Long daysUntilExpiration;

    @Schema(description = "描述")
    private String describe;
}
