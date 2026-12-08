package com.mqttsnet.thinglinks.ai.vo.result;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * <p>
 * 当前身份的角色与权限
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
@Schema(title = "MyPermissionsResultVO", description = "当前身份的角色与权限")
public class MyPermissionsResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "员工ID")
    private Long employeeId;

    @Schema(description = "租户ID")
    private Long tenantId;

    /**
     * 角色编码，如 SUPER_ADMIN
     */
    @Schema(description = "角色编码")
    private List<String> roleCodes;

    /**
     * 权限编码，如 iot:product:delete
     */
    @Schema(description = "权限编码")
    private List<String> permissionCodes;

    /**
     * 权限编码总数。清单被截断时，据此可判断看到的不是全部
     */
    @Schema(description = "权限编码总数")
    private Integer permissionCount;

    @Schema(description = "权限编码是否被截断")
    private Boolean permissionTruncated;
}
