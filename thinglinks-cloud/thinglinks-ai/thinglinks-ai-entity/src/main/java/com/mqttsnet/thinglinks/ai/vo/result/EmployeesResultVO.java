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
 * 员工清单
 * </p>
 * 平台侧「拿到 employeeId」的入口，地位等同设备侧的 {@code list_devices}。
 *
 * <p><b>不含任何联系方式</b>：手机、邮箱、身份证一律不返回，需要联系某人请走控制台。
 * 下游的白名单转换器逐字段列举而不是整体 copy，让「漏掉个人信息」成为默认行为。
 *
 * <p><b>范围是整个企业，不是调用者所在的部门。</b>平台按组织的数据权限靠
 * {@code DataScopeInnerInterceptor} 按前端页面路径查配置，而 MCP 请求的 path 是
 * {@code /ai/mcp}、applicationId 为空，查不到配置就不拼 where 条件。
 * 租户隔离仍然成立（由数据源切换保证），组织级过滤则没有发生——
 * 所以查不到某个人就是本企业员工表里没有他，不要含糊成「可能我看不到」。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "EmployeesResultVO", description = "员工清单")
public class EmployeesResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "本次筛选的实名关键字，未按姓名筛时为空")
    private String realName;

    @Schema(description = "本次筛选的组织ID，未按组织筛时为空")
    private Long orgId;

    @Schema(description = "本次筛选的职位状态，未按状态筛时为空")
    private String positionStatus;

    @Schema(description = "返回的员工数")
    private Integer total;

    @Schema(description = "是否还有更多员工未返回；为 true 时不能据此回答员工总数，也不能断定某人不存在")
    private Boolean truncated;

    @Schema(description = "员工清单")
    private List<Employee> employees;

    /**
     * 一个员工
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "EmployeesResultVO.Employee", description = "员工")
    public static class Employee implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "员工ID")
        private Long employeeId;

        @Schema(description = "实名")
        private String realName;

        @Schema(description = "职位状态名称：在职 / 离职")
        private String positionStatusDesc;

        @Schema(description = "是否启用；停用的员工登录会被拒")
        private Boolean state;

        @Schema(description = "所属组织ID清单；一个人可以挂在多个组织下")
        private List<Long> orgIdList;

        @Schema(description = "所属单位ID")
        private Long companyId;

        @Schema(description = "所属部门ID")
        private Long deptId;
    }
}
