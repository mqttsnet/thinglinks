package com.mqttsnet.thinglinks.oauth.vo.result;

import com.mqttsnet.thinglinks.model.constant.EchoDictType;
import com.mqttsnet.thinglinks.model.constant.EchoApi;
import com.mqttsnet.basic.annotation.echo.Echo;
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
 * 权限持有者 MCP 出参
 * </p>
 * 回答「谁能做某件事」。
 *
 * <p>在本企业有效的资源授权范围内，分别列出管理员与显式获权的员工。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "PermissionHolderMcpResultVO", description = "权限持有者 MCP 出参")
public class PermissionHolderMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "查询的权限码")
    private String permissionCode;

    @Schema(description = "本企业当前有效的资源授权中是否包含该权限码")
    private Boolean permissionExists;

    @Schema(description = "被显式授予该权限的员工")
    private List<Holder> grantedEmployees;

    @Schema(description = "企业已开通该权限时拥有访问权的租户管理员")
    private List<Holder> adminEmployees;

    @Schema(description = "命中该权限的角色数")
    private Integer matchedRoleCount;

    /**
     * 一个持有者
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "PermissionHolderMcpResultVO.Holder", description = "权限持有者")
    public static class Holder implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "员工ID")
        private Long employeeId;

        @Schema(description = "实名")
        private String realName;

        @Schema(description = "职位状态编码，筛选与回传用；取值与含义随租户字典配置，以同结构里的 positionStatusDesc 为准，不要按编码自行推断")
        private String positionStatus;

        @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Base.POSITION_STATUS)
        @Schema(description = "职位状态，已回显为中文名称。判断「离职的人还留着权限」看这个，不要照编码猜")
        private String positionStatusDesc;
    }
}
