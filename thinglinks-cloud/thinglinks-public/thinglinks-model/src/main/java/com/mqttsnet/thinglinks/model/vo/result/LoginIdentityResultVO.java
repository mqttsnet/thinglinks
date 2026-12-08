package com.mqttsnet.thinglinks.model.vo.result;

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

/**
 * <p>
 * 登录身份
 * </p>
 * 用户在某个租户下的员工与组织归属，登录时写入会话，也用于凭证类入口还原请求上下文。
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString(callSuper = true)
@Accessors(chain = true)
@EqualsAndHashCode
@Builder
@Schema(title = "LoginIdentityResultVO", description = "登录身份")
public class LoginIdentityResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "用户ID")
    private Long userId;
    @Schema(description = "租户ID")
    private Long tenantId;
    @Schema(description = "员工ID")
    private Long employeeId;
    @Schema(description = "员工关系的会话版本")
    private String employeeVersion;
    @Schema(description = "当前所属单位")
    private Long currentCompanyId;
    @Schema(description = "当前所属顶级单位")
    private Long currentTopCompanyId;
    @Schema(description = "当前所属部门")
    private Long currentDeptId;
    /**
     * 用户状态，取值见 UserStatusEnum。非 NORMAL 时不应放行
     */
    @Schema(description = "用户状态")
    private String userStatus;

}
