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
 * 完整身份画像：账号 + 在本企业的员工身份 + 组织归属
 * </p>
 * 账号信息跨企业唯一，员工身份与组织归属则每个企业一份。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "MyProfileResultVO", description = "完整身份画像")
public class MyProfileResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "用户ID")
    private Long userId;

    @Schema(description = "登录名")
    private String username;

    @Schema(description = "昵称")
    private String nickName;

    @Schema(description = "实名")
    private String realName;

    @Schema(description = "员工ID")
    private Long employeeId;

    @Schema(description = "企业ID")
    private Long tenantId;

    @Schema(description = "企业名称")
    private String tenantName;

    @Schema(description = "岗位名称")
    private String positionName;

    @Schema(description = "所属单位名称")
    private String companyName;

    @Schema(description = "所属部门名称")
    private String deptName;

    @Schema(description = "归属的全部组织名称")
    private List<String> orgNames;

    @Schema(description = "在职状态，已回显为中文名称")
    private String positionStatus;

    @Schema(description = "活动状态，已回显为中文名称")
    private String activeStatus;

    @Schema(description = "员工是否启用")
    private Boolean employeeEnabled;

    /**
     * 未挂任何组织时为 true。此时依赖组织隔离的数据权限会静默失效，
     * 是常态而非异常——租户管理员通常如此。
     */
    @Schema(description = "是否未归属任何组织")
    private Boolean withoutOrg;
}
