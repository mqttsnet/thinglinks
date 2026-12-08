package com.mqttsnet.thinglinks.base.vo.result.user;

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
import java.util.List;

/**
 * <p>
 * 员工在本企业的身份，供本人查看
 * </p>
 * 员工可以不属于任何组织，此时单位与部门为空，是常态而非异常。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "BaseEmployeeMcpResultVO", description = "员工自身信息")
public class BaseEmployeeMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "员工ID")
    private Long id;

    @Schema(description = "实名")
    private String realName;

    @Schema(description = "是否默认企业")
    private Boolean isDefault;

    @Schema(description = "是否启用")
    private Boolean state;

    @Schema(description = "在职状态")
    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Base.POSITION_STATUS)
    private String positionStatus;

    @Schema(description = "活动状态")
    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Global.ACTIVE_STATUS)
    private String activeStatus;

    @Schema(description = "岗位ID")
    private Long positionId;

    @Schema(description = "岗位名称")
    private String positionName;

    @Schema(description = "当前单位ID")
    private Long companyId;

    @Schema(description = "当前单位名称")
    private String companyName;

    @Schema(description = "当前部门ID")
    private Long deptId;

    @Schema(description = "当前部门名称")
    private String deptName;

    /**
     * 员工归属的全部组织。为空表示未挂任何组织，此时依赖组织隔离的数据权限会失效
     */
    @Schema(description = "归属的全部组织名称")
    private List<String> orgNames;

    @Schema(description = "回显数据")
    private java.util.Map<String, Object> echoMap;
}
