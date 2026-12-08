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
 * 员工清单 MCP 出参
 * </p>
 * 一个员工一行。这是平台侧「拿到 employeeId」的入口，地位等同设备侧的 {@code list_devices}。
 *
 * <p><b>不含任何联系方式。</b>源 {@code BaseEmployeeResultVO} 里挂着整个
 * {@code SysUser}（username / nickName / email / mobile / idCard 全是加密列），
 * 转换器逐字段列举而不是整体 copy，让「漏掉个人信息」成为默认行为——
 * 用 copy 的话，源 VO 哪天多带一个身份证号就自动发给大模型了。
 *
 * <p>要联系某人请走控制台，本工具只回答「有哪些人、是谁、在哪个部门、在职与否」。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "BaseEmployeeListMcpResultVO", description = "员工清单 MCP 出参")
public class BaseEmployeeListMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "员工ID，可作为 get_employee_access 等工具的入参")
    private Long employeeId;

    @Schema(description = "实名。这是平台里唯一可用于搜索的人名字段——用户表的用户名与昵称是加密列，搜不了")
    private String realName;

    @Schema(description = "职位状态编码，筛选与回传用；取值与含义随租户字典配置，以同结构里的 positionStatusDesc 为准，不要按编码自行推断")
    private String positionStatus;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Base.POSITION_STATUS)
    @Schema(description = "职位状态，已回显为中文名称")
    private String positionStatusDesc;

    @Schema(description = "是否启用；停用的员工登录会被拒")
    private Boolean state;

    @Schema(description = "激活状态")
    private String activeStatus;

    @Schema(description = "所属组织ID清单；一个人可以挂在多个组织下")
    private List<Long> orgIdList;

    @Schema(description = "所属单位ID")
    private Long companyId;

    @Schema(description = "所属部门ID")
    private Long deptId;

    @Schema(description = "岗位ID")
    private Long positionId;
}
